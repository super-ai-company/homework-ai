package com.homework.api.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.homework.api.ai.AiException;
import com.homework.api.ai.Grader;
import com.homework.api.common.Db;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.function.BooleanSupplier;

/**
 * 再细看一遍：第一遍快批，家长很快能看到结果；这一遍让模型想清楚了重新批，不告诉它第一遍的结论。
 * 两遍一样就不动；不一样的再独立核对一次才改；漏的补上。家长动过的一律不碰。这一遍没做成，第一遍的结果照用。
 */
@Component
public class SecondLook {
    private static final Logger log = LoggerFactory.getLogger(SecondLook.class);
    private static final int PAGES = 2, STALE_MINUTES = 8, TRIES = 3, BATCH = 10;

    private final Db db;
    private final Images images;
    private final Grader grader;
    private final Homeworks homeworks;
    private final ObjectMapper mapper;
    private final ExecutorService pool = Executors.newFixedThreadPool(PAGES), halves = Executors.newFixedThreadPool(PAGES);
    private final Semaphore slots = new Semaphore(PAGES);

    public SecondLook(Db db, Images images, Grader grader, Homeworks homeworks, ObjectMapper mapper) {
        this.db = db;
        this.images = images;
        this.grader = grader;
        this.homeworks = homeworks;
        this.mapper = mapper;
    }

    @PreDestroy
    void stop() {
        pool.shutdownNow();
        halves.shutdownNow();
    }

    @Scheduled(fixedDelay = 900)
    void poll() {
        while (grader.available() && slots.tryAcquire()) {
            Map<String, Object> p = null;
            try {
                p = claim();
            } catch (RuntimeException e) {
                log.error("领取细看任务失败", e);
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
        for (var p : db.list("SELECT id,recheck,looks FROM hw_page WHERE status IN ('explaining','done') AND ((recheck=1 AND recheck_at<=NOW(3)) OR (recheck=2 AND recheck_at<NOW(3)-INTERVAL " + STALE_MINUTES + " MINUTE)) ORDER BY recheck_at LIMIT 5")) {
            boolean over = Db.i(p.get("looks")) >= TRIES; // 试够了；反复让服务崩掉的也停在这里
            if (db.update("UPDATE hw_page SET recheck=?,recheck_at=NOW(3),looks=looks+1 WHERE id=? AND recheck=? AND looks=?", over ? 4 : 2, p.get("id"), p.get("recheck"), p.get("looks")) == 1 && !over)
                return db.one("SELECT p.*,h.grade FROM hw_page p JOIN hw_homework h ON h.id=p.homework_id WHERE p.id=?", p.get("id"));
        }
        return null;
    }

    private void run(Map<String, Object> page) {
        long id = Db.num(page.get("id")), t0 = System.currentTimeMillis();
        try {
            byte[] img = images.read(Db.s(page.get("imageKey")));
            var seen = grade(img, Db.i(page.get("grade")), id);
            for (int i = 0; i < 200 && "explaining".equals(status(id)); i++) Thread.sleep(700); // 等第一遍的讲解写完，免得两边同时改一处
            if (!"done".equals(status(id))) throw new AiException("not_ready");
            var changes = merge(page, img, seen); // 先把要问模型的都问完，中途失败就什么都没动过
            int n = db.tx(() -> {
                int k = 0;
                for (BooleanSupplier c : changes) if (c.getAsBoolean()) k++;
                homeworks.collectMistakes(id);
                db.update("UPDATE hw_page SET recheck=3,found=? WHERE id=?", k, id);
                return k;
            });
            log.info("细看完成 page={} 补上或改了={} ms={}", id, n, System.currentTimeMillis() - t0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // 停机：留着，重启后再看
        } catch (RuntimeException e) {
            if (db.count("SELECT COUNT(*) FROM hw_page WHERE id=?", id) == 0) return; // 作业中途被删
            boolean again = e instanceof AiException && Db.i(page.get("looks")) < TRIES;
            if (e instanceof AiException) log.warn("细看没成 page={} {} 再试={}", id, e.getMessage(), again);
            else log.error("细看异常 page={}", id, e);
            db.update("UPDATE hw_page SET recheck=?,recheck_at=NOW(3)+INTERVAL 12 SECOND WHERE id=? AND recheck=2", again ? 1 : 4, id);
        }
    }

    private String status(long id) {
        var p = db.one("SELECT status FROM hw_page WHERE id=?", id);
        return p == null ? "" : Db.s(p.get("status"));
    }

    /** 和第一遍一样分上下两半，但先不入库；[0] 上半，[1] 下半。 */
    private List<List<Grader.Item>> grade(byte[] img, int grade, long id) throws InterruptedException {
        List<Grader.Item> up = new ArrayList<>(), low = Collections.synchronizedList(new ArrayList<>());
        var bottom = halves.submit(() -> grader.grade(img, grade, Grader.Half.BOTTOM, id, true, h -> h.photo().equals("ok"), low::add));
        try {
            grader.grade(img, grade, Grader.Half.TOP, id, true, h -> h.photo().equals("ok"), up::add);
            bottom.get();
        } catch (ExecutionException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        } finally {
            bottom.cancel(true);
        }
        return List.of(up, low);
    }

    private record Doubt(Grader.Item seen, Map<String, Object> row) {
        String now() { return row == null ? "" : Db.s(row.get("verdict")); }
        /** 核对哪一个：第一遍说对或没看到的，按细看读到的题；否则按第一遍的 */
        Grader.Item ask(int seq) {
            Grader.Item i = row == null || now().equals("correct") ? seen : Homeworks.toItem(row);
            return new Grader.Item(seq, i.no(), i.stem(), i.student(), i.answer(), i.verdict(), i.box(), i.note(), i.kind());
        }
    }

    /** @return 要做的改动，这里只问不改；每条做完返回算不算补上或改了一处（只多打几个勾的不算） */
    private List<BooleanSupplier> merge(Map<String, Object> page, byte[] img, List<List<Grader.Item>> halves) {
        long id = Db.num(page.get("id"));
        int grade = Db.i(page.get("grade"));
        List<BooleanSupplier> todo = new ArrayList<>();
        String subject = Db.s(page.get("subject"));
        var rows = rows(id);
        var first = rows.stream().map(Homeworks::toItem).toList();
        var seen = Places.join(Places.calibrate(halves.get(0), first), Places.calibrate(halves.get(1), first));
        var pairs = Places.pair(seen, first);
        List<Doubt> doubts = new ArrayList<>();
        List<Grader.Item> words = new ArrayList<>();
        for (int k = 0; k < seen.size(); k++) {
            Grader.Item s = seen.get(k);
            var row = pairs.containsKey(k) ? rows.get(pairs.get(k)) : null;
            boolean essay = s.kind().equals("essay");
            if (row == null) {
                if (essay) words.add(s);
                else if (!s.verdict().equals("correct")) doubts.add(new Doubt(s, null));
                else if (rows.stream().noneMatch(r -> Places.same(s.box(), Homeworks.toItem(r).box()))) todo.add(() -> { insert(id, s, "correct", null); return false; });
                continue;
            }
            String now = Db.s(row.get("verdict"));
            if (Db.b(row.get("touched")) || essay || !Db.s(row.get("kind")).isEmpty()) continue;
            if (now.equals(s.verdict())) { // 结论一样；第一遍圈偏了的，挪到细看的位置
                if (Places.off(s, Homeworks.toItem(row))) todo.add(() -> {
                    db.update("UPDATE hw_item SET x0=?,y0=?,x1=?,y1=? WHERE id=? AND user_fixed=0", s.box()[0], s.box()[1], s.box()[2], s.box()[3], row.get("id"));
                    return false;
                });
            } else if (!s.verdict().equals("unsure") || now.equals("correct")) doubts.add(new Doubt(s, row));
        }
        for (int from = 0; from < doubts.size(); from += BATCH) todo.addAll(settle(id, img, grade, subject, doubts.subList(from, Math.min(doubts.size(), from + BATCH))));
        if (!words.isEmpty() && page.get("review") != null) todo.addAll(essay(id, img, grade, subject, words));
        return todo;
    }

    /** touched：家长改过、去掉过、自己补的，或者已经在练、弄懂了的 */
    private List<Map<String, Object>> rows(long id) {
        return db.list("SELECT i.*,(i.user_fixed=1 OR i.settled=1 OR i.verdict='skip' OR COALESCE(k.mastered,0)=1 OR EXISTS(SELECT 1 FROM hw_practice x WHERE x.item_id=i.id)) touched "
                + "FROM hw_item i LEFT JOIN hw_mistake k ON k.item_id=i.id WHERE i.page_id=? ORDER BY i.seq", id);
    }

    private List<BooleanSupplier> settle(long id, byte[] img, int grade, String subject, List<Doubt> doubts) {
        List<Grader.Item> ask = new ArrayList<>();
        for (int k = 0; k < doubts.size(); k++) ask.add(doubts.get(k).ask(k + 1));
        Map<Integer, Grader.Explain> said = new HashMap<>(), again = new HashMap<>();
        for (var e : grader.explain(img, grade, subject, ask, id, 150, true)) said.putIfAbsent(e.seq(), e);
        // 第一遍没看到、细看说错、核对又说对的：独立看第三次
        var third = ask.stream().filter(i -> doubts.get(i.seq() - 1).row() == null && i.verdict().equals("wrong") && said.containsKey(i.seq()) && said.get(i.seq()).verdict().equals("correct")).toList();
        if (!third.isEmpty()) for (var e : grader.explain(img, grade, subject, third, id, 120, true)) again.putIfAbsent(e.seq(), e);
        List<BooleanSupplier> todo = new ArrayList<>();
        for (int k = 0; k < doubts.size(); k++) {
            var d = doubts.get(k);
            var e = said.get(k + 1);
            if (e == null) continue;
            String now = d.now();
            boolean two = again.containsKey(k + 1) && again.get(k + 1).verdict().equals("correct");
            String v = two ? "correct" : decide(now, d.seen().verdict(), e.verdict());
            if (v.equals(now)) continue;
            todo.add(() -> (d.row() == null ? insert(id, d.seen(), v, e) : change(d, v, e)) && (!v.equals("correct") || !now.isEmpty()));
        }
        return todo;
    }

    /** 两遍不一样时怎么定。now 空着表示第一遍没看到这处；c 是细看的结论，v 是再独立核对一次的结论。宁可请家长看一眼，也不冤枉。 */
    static String decide(String now, String c, String v) {
        if (now.isEmpty()) return Grader.merge(c, v);
        if (v.equals(now)) return now;
        if (v.equals(c)) return c.equals("correct") && !now.equals("unsure") ? "unsure" : c; // 第一遍也是核对过才说错的，两票对两票
        if (c.equals("blank") && v.equals("unsure") && !now.equals("correct")) return "blank";
        return "unsure";
    }

    /** 没写的，和有一遍看到是没写、现在拿不准的，答案都不留 */
    private static boolean hide(String verdict, boolean seenBlank) { return verdict.equals("blank") || seenBlank && verdict.equals("unsure"); }

    private boolean insert(long id, Grader.Item s, String verdict, Grader.Explain e) {
        // 核对的这会儿，家长可能已经自己补了
        if (rows(id).stream().anyMatch(r -> "none".equals(r.get("aiVerdict")) && Places.close(s.box(), Homeworks.toItem(r).box(), 0, 0))) return false;
        boolean seenBlank = s.verdict().equals("blank") || verdict.equals("blank"), blank = hide(verdict, seenBlank);
        String student = verdict.equals("blank") ? "" : e == null || e.student().isEmpty() ? s.student() : e.student(), answer = e == null || e.answer().isEmpty() ? s.answer() : e.answer();
        long seq = Math.max(Homeworks.LATE_SEQ, db.count("SELECT COALESCE(MAX(seq),0)+1 FROM hw_item WHERE page_id=? AND seq<900", id));
        if (seq >= 900) return false;
        return db.update("INSERT IGNORE INTO hw_item(page_id,homework_id,user_id,seq,no,stem,student,answer,verdict,ai_verdict,x0,y0,x1,y1,note,kind,seen_blank,error_type,knowledge,cause,hint,steps) SELECT id,homework_id,user_id,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,? FROM hw_page WHERE id=?",
                seq, s.no(), s.stem(), student, blank ? "" : answer, verdict, verdict, s.box()[0], s.box()[1], s.box()[2], s.box()[3], s.note(), s.kind(), seenBlank,
                e == null ? "" : e.errorType(), e == null ? "" : e.knowledge(), blank || e == null ? "" : e.cause(), e == null ? "" : e.hint(), blank || e == null ? "[]" : json(e.steps()), id) == 1;
    }

    private boolean change(Doubt d, String verdict, Grader.Explain e) {
        var row = d.row();
        Grader.Item old = Homeworks.toItem(row), s = d.seen(), use = d.now().equals("correct") ? s : old; // 原来打勾的，换成细看读到的内容和位置
        int[] b = use == s || Places.off(old, s) ? s.box() : old.box();
        boolean seenBlank = Db.b(row.get("seenBlank")) || s.verdict().equals("blank") || verdict.equals("blank"), blank = hide(verdict, seenBlank);
        String student = verdict.equals("blank") ? "" : e.student().isEmpty() ? use.student() : e.student(), answer = blank ? "" : e.answer().isEmpty() ? use.answer() : e.answer();
        if (db.update("UPDATE hw_item SET verdict=?,ai_verdict=?,stem=?,student=?,answer=?,x0=?,y0=?,x1=?,y1=?,note=?,seen_blank=?,error_type=?,knowledge=?,cause=?,hint=?,steps=? WHERE id=? AND user_fixed=0 AND settled=0 AND verdict=? AND NOT EXISTS(SELECT 1 FROM hw_mistake k WHERE k.item_id=hw_item.id AND k.mastered=1)",
                verdict, verdict, use.stem().isEmpty() ? old.stem() : use.stem(), student, answer, b[0], b[1], b[2], b[3], use.note(), seenBlank, e.errorType(), e.knowledge(), blank ? "" : e.cause(), e.hint(), blank ? "[]" : json(e.steps()), row.get("id"), d.now()) == 0) return false;
        if (!verdict.equals("wrong")) db.update("DELETE FROM hw_mistake WHERE item_id=? AND mastered=0", row.get("id"));
        return true;
    }

    /** 作文里新看出来的错字病句：再核实一次才圈 */
    private List<BooleanSupplier> essay(long id, byte[] img, int grade, String subject, List<Grader.Item> words) {
        var kept = rows(id).stream().map(Homeworks::toItem).toList();
        List<Grader.Item> more = new ArrayList<>();
        for (var w : words) if (more.size() < 20 && kept.stream().noneMatch(k -> Places.same(k.box(), w.box()) || k.student().contains(w.student()) || !k.student().isEmpty() && w.student().contains(k.student())))
            more.add(new Grader.Item(more.size() + 1, "作文", w.stem(), w.student(), w.answer(), "wrong", w.box(), "", "essay"));
        if (more.isEmpty()) return List.of();
        List<BooleanSupplier> todo = new ArrayList<>();
        var check = grader.essay(img, grade, subject, more, id, true);
        for (var x : check.items()) if (x.ok() && x.seq() >= 1 && x.seq() <= more.size())
            todo.add(() -> insert(id, more.get(x.seq() - 1), "wrong", new Grader.Explain(x.seq(), "", "wrong", "", "书写格式", x.knowledge(), x.cause(), "", List.of())));
        return todo;
    }

    private String json(List<String> steps) {
        try {
            return mapper.writeValueAsString(steps);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
