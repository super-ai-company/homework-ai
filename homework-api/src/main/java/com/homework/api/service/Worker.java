package com.homework.api.service;

import com.homework.api.ai.AiException;
import com.homework.api.ai.Grader;
import com.homework.api.common.Db;
import com.homework.api.config.AppProps;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/** 批改任务：状态存在 hw_page，靠条件更新抢任务；进程重启后超时的任务会被重新领取。 */
@Component
public class Worker {
    private static final Logger log = LoggerFactory.getLogger(Worker.class);
    private static final int STALE_MINUTES = 8;
    private static final int MAX_ATTEMPTS = 2;
    private static final int EXPLAIN_BATCH = 10;
    private static final int GIVE_UP_ATTEMPTS = 7;

    private final Db db;
    private final Images images;
    private final Grader grader;
    private final Homeworks homeworks;
    private final AppProps props;
    private final ExecutorService pool;
    private final ExecutorService halves;
    private final Semaphore slots;

    public Worker(Db db, Images images, Grader grader, Homeworks homeworks, AppProps props) {
        this.db = db;
        this.images = images;
        this.grader = grader;
        this.homeworks = homeworks;
        this.props = props;
        this.pool = Executors.newFixedThreadPool(props.workerThreads);
        this.halves = Executors.newFixedThreadPool(props.workerThreads);
        this.slots = new Semaphore(props.workerThreads);
    }

    @PreDestroy
    void stop() {
        pool.shutdownNow();
        halves.shutdownNow();
    }

    @Scheduled(fixedDelay = 700)
    void poll() {
        while (grader.available() && slots.tryAcquire()) {
            Map<String, Object> p = null;
            try {
                p = claim();
            } catch (RuntimeException e) {
                log.error("领取批改任务失败", e);
            }
            if (p == null) {
                slots.release();
                return;
            }
            final Map<String, Object> page = p;
            pool.submit(() -> {
                try {
                    MDC.put("traceId", "page-" + page.get("id"));
                    run(page);
                } finally {
                    MDC.clear();
                    slots.release();
                }
            });
        }
    }

    private Map<String, Object> claim() {
        LocalDateTime stale = LocalDateTime.now().minusMinutes(STALE_MINUTES);
        // 反复让服务崩掉的页不再重试，免得一张图拖垮全部
        // 先查编号再按主键改：按状态直接改会锁住整段索引，和批改线程互相等锁
        for (var p : db.list("SELECT id FROM hw_page WHERE status='grading' AND claimed_at<? AND attempts>=?", stale, GIVE_UP_ATTEMPTS))
            db.update("UPDATE hw_page SET status='failed',error_code='INTERNAL' WHERE id=? AND status='grading' AND claimed_at<?", p.get("id"), stale);
        for (var p : db.list("SELECT id FROM hw_page WHERE status='explaining' AND claimed_at<? AND attempts>=?", stale, GIVE_UP_ATTEMPTS)) settle(p.get("id"));
        for (var p : db.list("SELECT id,status,attempts FROM hw_page WHERE (status='pending' AND (claimed_at IS NULL OR claimed_at<NOW(3)-INTERVAL 4 SECOND)) OR (status IN ('grading','explaining') AND claimed_at<?) ORDER BY id LIMIT 5", stale)) {
            String st = Db.s(p.get("status"));
            // 初批已完成、只差讲解的，接着讲解，不重批
            if (db.update("UPDATE hw_page SET status=?,claimed_at=NOW(3),attempts=attempts+1 WHERE id=? AND status=? AND attempts=?",
                    st.equals("explaining") ? "explaining" : "grading", p.get("id"), st, p.get("attempts")) == 1)
                return db.one("SELECT p.*,h.grade FROM hw_page p JOIN hw_homework h ON h.id=p.homework_id WHERE p.id=?", p.get("id"));
        }
        return null;
    }

    private void run(Map<String, Object> page) {
        long id = Db.num(page.get("id"));
        long t0 = System.currentTimeMillis();
        try {
            byte[] img = images.read(Db.s(page.get("imageKey")));
            if (!"explaining".equals(page.get("status")) && !grade(page, img)) return;
            explain(page);
            log.info("批改完成 page={} ms={}", id, System.currentTimeMillis() - t0);
        } catch (AiException e) {
            log.warn("批改失败 page={} type={}", id, e.type);
            failOrRetry(page, "AI_" + e.type.toUpperCase());
        } catch (Exception e) {
            if (db.count("SELECT COUNT(*) FROM hw_page WHERE id=?", id) == 0) {
                log.info("作业中途被删，停止批改 page={}", id);
                return;
            }
            log.error("批改异常 page={}", id, e);
            failOrRetry(page, "INTERNAL");
        }
    }

    private void failOrRetry(Map<String, Object> page, String code) {
        // 线路问题多等几次；模型答得不对路的，重试一次就够
        int n = Db.i(page.get("attempts")), wait = 4;
        boolean line = code.matches("AI_(HTTP_5\\d\\d|RATE_LIMITED|CONNECT|TIMEOUT|BUSY|BREAKER_OPEN|WRONG_MODEL|IO_.*)"), again = line ? n <= props.retrySeconds.length : n < MAX_ATTEMPTS;
        if (line && again) wait = props.retrySeconds[Math.max(0, n - 1)];
        // claimed_at 往后放，领取时要求早于 4 秒前
        if (db.update("UPDATE hw_page SET status=?,error_code=?,claimed_at=NOW(3)+INTERVAL ? SECOND WHERE id=? AND status='grading'", again ? "pending" : "failed", code, wait - 4, page.get("id")) == 1)
            db.update("DELETE FROM hw_item WHERE page_id=?", page.get("id")); // 批了一半的不给看
        // 复核、讲解没成：再排一次；还不成就先交对错。没复核过的「错」不能算数，标成「请看一眼」，点开时再补讲解
        if (Db.i(page.get("attempts")) <= MAX_ATTEMPTS && db.update("UPDATE hw_page SET claimed_at=NOW(3)-INTERVAL ? SECOND WHERE id=? AND status='explaining'", STALE_MINUTES * 60 - 4, page.get("id")) == 1) return;
        settle(page.get("id"));
    }

    /** 复核做不下去了：先交对错，没核实过的「错」改成「请看一眼」。 */
    private void settle(Object id) {
        if (db.update("UPDATE hw_page SET status='done' WHERE id=? AND status='explaining'", id) != 1) return;
        db.update("UPDATE hw_item SET verdict='unsure',ai_verdict='unsure' WHERE page_id=? AND verdict='wrong' AND cause='' AND user_fixed=0", id);
        collectMistakes(id);
    }

    /** 上下两半的结果汇到一起：重叠带去重，编号错开，任一半发现照片是歪的就都停下。 */
    private final class Sheet {
        final Map<String, Object> page;
        final long id;
        final List<Grader.Item> items = new ArrayList<>();
        final List<String> photos = new ArrayList<>();
        int rotate, trouble;
        boolean essay;

        Sheet(Map<String, Object> page) { this.page = page; this.id = Db.num(page.get("id")); }

        synchronized boolean head(Grader.Half half, Grader.Head h, boolean mayRotate) {
            if (h.rotate() != 0 && mayRotate) rotate = h.rotate();
            if (rotate != 0) return false;
            photos.add(h.photo());
            essay |= h.essay();
            if (!h.photo().equals("ok")) return false;
            if (half == Grader.Half.TOP || !page.containsKey("headed")) { // 标题在上半页，以上半页为准
                page.put("headed", true);
                page.put("subject", h.subject());
                db.update("UPDATE hw_page SET subject=? WHERE id=?", h.subject(), id);
                db.update("UPDATE hw_homework SET title=IF(title='' OR ?=1,?,title) WHERE id=?", page.get("pageNo"), h.title(), page.get("homeworkId"));
            }
            return true;
        }

        synchronized void add(Grader.Half half, Grader.Item i) {
            if (rotate != 0 || items.stream().anyMatch(o -> samePlace(o.box(), i.box()))) return;
            items.add(i);
            // 用户中途删了作业：页面行没了，插入 0 行，后面的更新也都落空
            db.update("INSERT INTO hw_item(page_id,homework_id,user_id,seq,no,stem,student,answer,verdict,ai_verdict,x0,y0,x1,y1,note,kind) SELECT id,homework_id,user_id,?,?,?,?,?,?,?,?,?,?,?,?,? FROM hw_page WHERE id=?",
                    i.seq() + (half == Grader.Half.TOP ? 0 : 500), i.no(), i.stem(), i.student(), i.answer(), i.verdict(), i.verdict(), i.box()[0], i.box()[1], i.box()[2], i.box()[3], i.note(), i.kind(), id);
            if (!i.verdict().equals("correct")) trouble++;
        }
    }

    /** 两个框指的是不是同一处：中心落在对方框里，或重叠过半。 */
    static boolean samePlace(int[] a, int[] b) {
        int w = Math.min(a[2], b[2]) - Math.max(a[0], b[0]), h = Math.min(a[3], b[3]) - Math.max(a[1], b[1]);
        if (w <= 0 || h <= 0) return false;
        int small = Math.min((a[2] - a[0]) * (a[3] - a[1]), (b[2] - b[0]) * (b[3] - b[1]));
        return w * h * 2 > small;
    }

    /** @return 是否要继续复核、写讲解 */
    private boolean grade(Map<String, Object> page, byte[] img) {
        long id = Db.num(page.get("id"));
        Sheet s = gradeHalves(page, img, true);
        if (s.rotate != 0) { // 横着或倒着拍的：转正后重批一次，坐标和显示都用转正后的
            String old = Db.s(page.get("imageKey"));
            Images.Saved up = images.rotate(old, s.rotate);
            if (db.update("UPDATE hw_page SET image_key=?,width=?,height=? WHERE id=? AND image_key=?", up.key(), up.width(), up.height(), id, old) == 0) {
                images.delete(up.key()); // 作业中途被删
                return false;
            }
            images.delete(old);
            page.put("imageKey", up.key());
            s = gradeHalves(page, images.read(up.key()), false);
        }
        // 半页空白没关系，半页看不清不行：不能悄悄少批半页
        boolean blurry = s.photos.contains("blurry"), ok = s.photos.contains("ok") && !blurry;
        if (!ok || s.items.isEmpty() && !s.essay) {
            db.update("DELETE FROM hw_item WHERE page_id=?", id);
            db.update("UPDATE hw_page SET status='failed',error_code=? WHERE id=?", blurry ? "BLURRY" : "NOT_HOMEWORK", id);
            return false;
        }
        page.put("essay", s.essay || s.items.stream().anyMatch(i -> i.kind().equals("essay")));
        boolean more = s.trouble > 0 || Boolean.TRUE.equals(page.get("essay"));
        db.update("UPDATE hw_page SET status=?,explained=?,graded_at=NOW(),claimed_at=NOW(3),review=IF(?,JSON_OBJECT(),NULL) WHERE id=?", more ? "explaining" : "done", !more, page.get("essay"), id);
        return more;
    }

    private Sheet gradeHalves(Map<String, Object> page, byte[] img, boolean mayRotate) {
        Sheet s = new Sheet(page);
        db.update("DELETE FROM hw_item WHERE page_id=?", s.id); // 重来时清掉上次批了一半的
        page.remove("headed");
        int grade = Db.i(page.get("grade"));
        var bottom = halves.submit(() -> grader.grade(img, grade, Grader.Half.BOTTOM, s.id, h -> s.head(Grader.Half.BOTTOM, h, mayRotate), i -> s.add(Grader.Half.BOTTOM, i)));
        RuntimeException top = null;
        try {
            grader.grade(img, grade, Grader.Half.TOP, s.id, h -> s.head(Grader.Half.TOP, h, mayRotate), i -> s.add(Grader.Half.TOP, i));
        } catch (RuntimeException e) {
            top = e;
        }
        try {
            bottom.get();
        } catch (InterruptedException e) {
            bottom.cancel(true);
            Thread.currentThread().interrupt();
            throw new AiException("interrupted");
        } catch (java.util.concurrent.ExecutionException e) {
            if (top == null) top = e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        }
        if (top != null) throw top; // 半页失败就整页重来，不给只批了一半的结果
        return s;
    }

    private void explain(Map<String, Object> page) {
        long id = Db.num(page.get("id"));
        byte[] img = images.read(Db.s(page.get("imageKey")));
        int grade = Db.i(page.get("grade"));
        String subject = Db.s(page.get("subject"));
        if (Boolean.TRUE.equals(page.get("essay")) || page.get("review") != null) essay(id, img, grade, subject);
        var rows = db.list("SELECT * FROM hw_item WHERE page_id=? AND kind='' AND verdict<>'correct' AND cause='' AND hint='' ORDER BY seq", id);
        List<Grader.Item> disputed = new ArrayList<>();
        for (int from = 0; from < rows.size(); from += EXPLAIN_BATCH) {
            Map<Integer, Map<String, Object>> batch = new HashMap<>();
            List<Grader.Item> in = new ArrayList<>();
            for (var r : rows.subList(from, Math.min(rows.size(), from + EXPLAIN_BATCH))) {
                batch.put(Db.i(r.get("seq")), r);
                in.add(Homeworks.toItem(r));
            }
            for (Grader.Explain e : grader.explain(img, grade, subject, in, id, 120)) {
                var r = batch.get(e.seq());
                if (r == null) continue;
                String first = Db.s(r.get("verdict")), v = Grader.merge(first, e.verdict());
                homeworks.applyExplain(Db.num(r.get("id")), e, v);
                // 初批认为没写的，不管复核怎么说都不留答案
                if (first.equals("blank")) db.update("UPDATE hw_item SET answer='',steps='[]' WHERE id=?", r.get("id"));
                if (first.equals("wrong") && e.verdict().equals("correct")) disputed.add(Homeworks.toItem(r));
            }
        }
        // 初批说错、复核说对：再独立看第三次（没写的不参与，免得把漏填的说成对），两次都说对就算对；只会替孩子翻案，不会加判错
        for (int from = 0; from < disputed.size(); from += EXPLAIN_BATCH) for (Grader.Explain e : grader.explain(img, grade, subject, disputed.subList(from, Math.min(disputed.size(), from + EXPLAIN_BATCH)), id, 90))
            if (e.verdict().equals("correct")) db.update("UPDATE hw_item SET verdict='correct',ai_verdict='correct' WHERE page_id=? AND seq=? AND user_fixed=0 AND verdict='unsure'", id, e.seq());
        collectMistakes(id);
        db.update("UPDATE hw_page SET status='done',explained=1 WHERE id=? AND status='explaining'", id);
    }

    /** 作文：每一处错都要有两次独立的意见才圈；核实不了的直接去掉。点评存在页面上。 */
    private void essay(long id, byte[] img, int grade, String subject) {
        var rows = db.list("SELECT * FROM hw_item WHERE page_id=? AND kind='essay' AND cause='' ORDER BY seq", id);
        Grader.Essay e = grader.essay(img, grade, subject, rows.stream().map(Homeworks::toItem).toList(), id);
        for (var r : rows) {
            var hit = find(e, Db.i(r.get("seq")));
            if (hit == null || !hit.ok()) db.update("DELETE FROM hw_item WHERE id=? AND user_fixed=0", r.get("id"));
            else db.update("UPDATE hw_item SET cause=?,knowledge=?,error_type='书写格式' WHERE id=? AND user_fixed=0", hit.cause(), hit.knowledge(), r.get("id"));
        }
        homeworks.saveReview(id, e.review());
        // 复核时新发现的错字，也要再核实一次
        var kept = db.list("SELECT x0,y0,x1,y1,student FROM hw_item WHERE page_id=? AND kind='essay'", id);
        var more = e.more().stream().filter(m -> kept.stream().noneMatch(k -> Db.s(k.get("student")).contains(m.student()) || m.student().contains(Db.s(k.get("student")))
                || samePlace(m.box(), new int[]{Db.i(k.get("x0")), Db.i(k.get("y0")), Db.i(k.get("x1")), Db.i(k.get("y1"))}))).toList();
        if (more.isEmpty()) return;
        Grader.Essay check;
        try {
            check = grader.essay(img, grade, subject, more, id);
        } catch (AiException x) {
            return; // 补充项核实不了就不加，已有结果照常给
        }
        for (Grader.Item m : more) {
            var hit = find(check, m.seq());
            if (hit != null && hit.ok()) db.update("INSERT IGNORE INTO hw_item(page_id,homework_id,user_id,seq,no,stem,student,answer,verdict,ai_verdict,x0,y0,x1,y1,kind,cause,knowledge,error_type) "
                            + "SELECT id,homework_id,user_id,?,?,?,?,?,'wrong','wrong',?,?,?,?,'essay',?,?,'书写格式' FROM hw_page WHERE id=?",
                    m.seq(), m.no(), m.stem(), m.student(), m.answer(), m.box()[0], m.box()[1], m.box()[2], m.box()[3], hit.cause(), hit.knowledge(), id);
        }
    }

    private static Grader.EssayItem find(Grader.Essay e, int seq) { return e.items().stream().filter(x -> x.seq() == seq).findFirst().orElse(null); }

    /** 二次核对后仍是错的才进错题本。 */
    private void collectMistakes(Object id) {
        db.update("INSERT IGNORE INTO hw_mistake(user_id,child_id,item_id,subject,knowledge) SELECT i.user_id,h.child_id,i.id,p.subject,i.knowledge "
                + "FROM hw_item i JOIN hw_homework h ON h.id=i.homework_id JOIN hw_page p ON p.id=i.page_id WHERE i.page_id=? AND i.verdict='wrong'", id);
    }

    /** 每天清理：过期登录态、一天没提交的草稿、超过保存期的作业。 */
    @Scheduled(cron = "0 20 4 * * *")
    void clean() {
        db.update("DELETE FROM hw_session WHERE expires_at<NOW()");
        db.update("DELETE FROM hw_ai_call WHERE created_at<NOW()-INTERVAL 180 DAY");
        var old = db.list("SELECT id,user_id FROM hw_homework WHERE (submitted=0 AND created_at<NOW()-INTERVAL 1 DAY) OR created_at<NOW()-INTERVAL ? DAY LIMIT 2000", props.imageKeepDays);
        for (var h : old) homeworks.delete(Db.num(h.get("userId")), Db.num(h.get("id")));
        log.info("每日清理 作业={}", old.size());
    }
}
