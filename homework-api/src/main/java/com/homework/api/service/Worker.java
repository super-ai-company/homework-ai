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

    private final Db db;
    private final Images images;
    private final Grader grader;
    private final Homeworks homeworks;
    private final AppProps props;
    private final ExecutorService pool;
    private final Semaphore slots;

    public Worker(Db db, Images images, Grader grader, Homeworks homeworks, AppProps props) {
        this.db = db;
        this.images = images;
        this.grader = grader;
        this.homeworks = homeworks;
        this.props = props;
        this.pool = Executors.newFixedThreadPool(props.workerThreads);
        this.slots = new Semaphore(props.workerThreads);
    }

    @PreDestroy
    void stop() { pool.shutdownNow(); }

    @Scheduled(fixedDelay = 700)
    void poll() {
        while (slots.tryAcquire()) {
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
        for (var p : db.list("SELECT id,status,attempts FROM hw_page WHERE status='pending' OR (status IN ('grading','explaining') AND claimed_at<?) ORDER BY id LIMIT 5", stale)) {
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
            explain(page, img);
            log.info("批改完成 page={} ms={}", id, System.currentTimeMillis() - t0);
        } catch (AiException e) {
            log.warn("批改失败 page={} type={}", id, e.type);
            failOrRetry(page, "AI_" + e.type.toUpperCase());
        } catch (Exception e) {
            log.error("批改异常 page={}", id, e);
            failOrRetry(page, "INTERNAL");
        }
    }

    private void failOrRetry(Map<String, Object> page, String code) {
        boolean again = Db.i(page.get("attempts")) < MAX_ATTEMPTS;
        db.update("UPDATE hw_page SET status=?,error_code=? WHERE id=? AND status='grading'", again ? "pending" : "failed", code, page.get("id"));
        if (db.update("UPDATE hw_page SET status='done' WHERE id=? AND status='explaining'", page.get("id")) == 1) collectMistakes(page.get("id")); // 对错已出，讲解点开时再补
    }

    /** @return 是否要继续复核、写讲解 */
    private boolean grade(Map<String, Object> page, byte[] img) {
        long id = Db.num(page.get("id"));
        db.update("DELETE FROM hw_item WHERE page_id=?", id); // 重来时清掉上次批了一半的
        String[] photo = {"ok"};
        int[] n = {0, 0};
        grader.grade(img, Db.i(page.get("grade")), id, head -> {
            photo[0] = head.photo();
            if (!head.photo().equals("ok")) return;
            page.put("subject", head.subject());
            db.update("UPDATE hw_page SET subject=? WHERE id=?", head.subject(), id);
            db.update("UPDATE hw_homework SET title=IF(title='' OR ?=1,?,title) WHERE id=?", page.get("pageNo"), head.title(), page.get("homeworkId"));
        }, i -> {
            // 用户中途删了作业：页面行没了，插入 0 行，后面的更新也都落空
            n[0] += db.update("INSERT INTO hw_item(page_id,homework_id,user_id,seq,no,stem,student,answer,verdict,ai_verdict,x0,y0,x1,y1,note) SELECT id,homework_id,user_id,?,?,?,?,?,?,?,?,?,?,?,? FROM hw_page WHERE id=?",
                    i.seq(), i.no(), i.stem(), i.student(), i.answer(), i.verdict(), i.verdict(), i.box()[0], i.box()[1], i.box()[2], i.box()[3], i.note(), id);
            if (!i.verdict().equals("correct")) n[1]++;
        });
        if (!photo[0].equals("ok") || n[0] == 0) {
            db.update("DELETE FROM hw_item WHERE page_id=?", id);
            db.update("UPDATE hw_page SET status='failed',error_code=? WHERE id=?", photo[0].equals("blurry") ? "BLURRY" : "NOT_HOMEWORK", id);
            return false;
        }
        db.update("UPDATE hw_page SET status=?,explained=?,graded_at=NOW(),claimed_at=NOW(3) WHERE id=?", n[1] > 0 ? "explaining" : "done", n[1] == 0, id);
        return n[1] > 0;
    }

    private void explain(Map<String, Object> page, byte[] img) {
        long id = Db.num(page.get("id"));
        var rows = db.list("SELECT * FROM hw_item WHERE page_id=? AND verdict<>'correct' AND cause='' AND hint='' ORDER BY seq", id);
        for (int from = 0; from < rows.size(); from += EXPLAIN_BATCH) {
            Map<Integer, Map<String, Object>> batch = new HashMap<>();
            List<Grader.Item> in = new ArrayList<>();
            for (var r : rows.subList(from, Math.min(rows.size(), from + EXPLAIN_BATCH))) {
                batch.put(Db.i(r.get("seq")), r);
                in.add(Homeworks.toItem(r));
            }
            for (Grader.Explain e : grader.explain(img, Db.i(page.get("grade")), Db.s(page.get("subject")), in, id, 120)) {
                var r = batch.get(e.seq());
                if (r != null) homeworks.applyExplain(Db.num(r.get("id")), e, Grader.merge(Db.s(r.get("verdict")), e.verdict()));
            }
        }
        collectMistakes(id);
        db.update("UPDATE hw_page SET status='done',explained=1 WHERE id=? AND status='explaining'", id);
    }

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
