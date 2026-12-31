package com.homework.api.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.homework.api.ai.AiException;
import com.homework.api.ai.Arithmetic;
import com.homework.api.ai.Grader;
import com.homework.api.common.ApiException;
import com.homework.api.common.Db;
import com.homework.api.config.AppProps;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 小程序业务。每个查询都带 user_id，查不到一律「不存在」，不暴露别人的数据是否存在。 */
@Service
public class Homeworks {
    private static final Logger log = LoggerFactory.getLogger(Homeworks.class);
    public static final int MAX_PAGES = 6;
    private static final int MAX_CHILDREN = 5;
    private static final int DAILY_EXTRAS = 60;
    /** 试用环境一天的总页数，按几个人的额度算 */
    private static final int TRIAL_USERS = 10;
    /** 家长说写错了，可照片上读不到孩子写的字：不给答案，请家长填上再讲 */
    private static final String NO_WORK = "照片上没看到孩子写的内容，先不给答案。确实写了的，点「批错了？改一下」把孩子写的填上，马上讲。";
    private static final int MAX_LIST = 200;
    private static final double PAPER_RATIO = 0.26;
    /** 第一遍批的序号在 700 以下；细看补的从 700 起，家长补的从 1000 起。一页最多补 40 处 */
    static final int LATE_SEQ = 700;
    private static final int OWN_SEQ = 1000, MAX_OWN = 40, MAX_TEXT = 200;
    /** 这处已经弄懂：错题划掉了，或没写的补好了。i 是 hw_item，k 是左连的 hw_mistake */
    static final String DONE = "((i.verdict='wrong' AND COALESCE(k.mastered,0)=1) OR (i.verdict='blank' AND i.settled=1))";
    private final Db db;
    private final Images images;
    private final Grader grader;
    private final AppProps props;
    private final ObjectMapper mapper;
    /** 正在后台写讲解的题 */
    private final Set<Long> writing = ConcurrentHashMap.newKeySet();
    private final ExecutorService writers = Executors.newFixedThreadPool(3);

    public Homeworks(Db db, Images images, Grader grader, AppProps props, ObjectMapper mapper) {
        this.db = db;
        this.images = images;
        this.grader = grader;
        this.props = props;
        this.mapper = mapper;
    }

    @PreDestroy
    void stop() { writers.shutdownNow(); }

    // ------------------------------------------------------------ 我和孩子

    public Map<String, Object> me(long uid) {
        var u = db.one("SELECT pages FROM hw_usage WHERE user_id=? AND day=?", uid, LocalDate.now().toString());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("children", db.list("SELECT c.id,c.name,c.grade,(SELECT COUNT(*) FROM hw_homework h WHERE h.child_id=c.id AND h.submitted=1) homeworks,"
                + "(SELECT COUNT(*) FROM hw_mistake k WHERE k.child_id=c.id AND k.mastered=0) mistakes,(SELECT COUNT(*) FROM hw_mistake k WHERE k.child_id=c.id AND k.mastered=1) mastered FROM hw_child c WHERE c.user_id=? ORDER BY c.id", uid));
        m.put("dailyPages", props.dailyPages);
        m.put("usedPages", u == null ? 0 : Db.i(u.get("pages")));
        return m;
    }

    /** 首页一次取齐：我、最近批改、一道还没弄懂的题。childId 失效时换成第一个孩子。 */
    public Map<String, Object> home(long uid, long childId, int limit, int skip) {
        var me = me(uid);
        List<Long> kids = ((List<?>) me.get("children")).stream().map(c -> Db.num(((Map<?, ?>) c).get("id"))).toList();
        long c = kids.contains(childId) || kids.isEmpty() ? (kids.isEmpty() ? 0 : childId) : kids.get(0);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("me", me);
        m.put("childId", c);
        m.put("homeworks", c == 0 ? List.of() : list(uid, c, 0, limit));
        m.put("pick", c == 0 ? Map.of("open", 0, "mastered", 0) : pick(uid, c, skip));
        return m;
    }

    /** 首页那张纸：一道还没弄懂的题。每天从不同的一道开始，点「换一道」往后挪；queue 是接着往下看的顺序。 */
    public Map<String, Object> pick(long uid, long childId, int skip) {
        child(uid, childId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("open", db.count("SELECT COUNT(*) FROM hw_mistake WHERE child_id=? AND mastered=0", childId));
        m.put("mastered", db.count("SELECT COUNT(*) FROM hw_mistake WHERE child_id=? AND mastered=1", childId));
        List<Object> ids = new ArrayList<>(db.list("SELECT item_id FROM hw_mistake WHERE child_id=? AND mastered=0 ORDER BY id LIMIT 500", childId).stream().map(r -> r.get("itemId")).toList());
        if (ids.isEmpty()) return m;
        Collections.rotate(ids, -Math.floorMod(LocalDate.now().toEpochDay() + skip, ids.size()));
        var r = db.one("SELECT i.id,k.subject,k.knowledge,k.created_at,i.kind,i.stem,i.student,i.answer,i.x0,i.y0,i.x1,i.y1,p.image_key,p.width,p.height "
                + "FROM hw_item i JOIN hw_mistake k ON k.item_id=i.id JOIN hw_page p ON p.id=i.page_id WHERE i.id=?", ids.get(0));
        if (r == null) return m;
        images.putStrip(r, PAPER_RATIO);
        m.put("item", r);
        m.put("queue", ids.subList(0, Math.min(50, ids.size())));
        return m;
    }

    public Map<String, Object> saveChild(long uid, Long id, String name, int grade) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty() || n.length() > 10) throw ApiException.bad("NAME_INVALID", "称呼请填 1 到 10 个字");
        if (grade < 1 || grade > 9) throw ApiException.bad("GRADE_INVALID", "请选择年级");
        if (id == null) {
            if (db.count("SELECT COUNT(*) FROM hw_child WHERE user_id=?", uid) >= MAX_CHILDREN) throw ApiException.bad("TOO_MANY", "最多添加 " + MAX_CHILDREN + " 个孩子");
            id = db.insert("INSERT INTO hw_child(user_id,name,grade) VALUES (?,?,?)", uid, n, grade);
        } else {
            child(uid, id);
            db.update("UPDATE hw_child SET name=?,grade=? WHERE id=?", n, grade, id);
        }
        return db.must("孩子", "SELECT id,name,grade FROM hw_child WHERE id=?", id);
    }

    public void deleteChild(long uid, long id) {
        child(uid, id);
        remove(() -> db.update("DELETE FROM hw_child WHERE id=? AND user_id=?", id, uid), "SELECT p.image_key FROM hw_page p JOIN hw_homework h ON h.id=p.homework_id WHERE h.child_id=? FOR UPDATE", id);
    }

    /** 注销：用户名下所有记录随外键级联删除，照片一起删。 */
    public void deleteAccount(long uid) {
        remove(() -> {
            var u = db.one("SELECT open_id FROM hw_user WHERE id=? FOR UPDATE", uid);
            if (u == null) return;
            // 今天用掉的额度留一份只有摘要的，免得注销再来就能重新用；第二天清掉
            db.update("INSERT INTO hw_usage_left(who,day,pages,extras,uploads) SELECT ?,day,pages,extras,uploads FROM hw_usage WHERE user_id=? AND day=? ON DUPLICATE KEY UPDATE pages=VALUES(pages),extras=VALUES(extras),uploads=VALUES(uploads)",
                    images.digest(Db.s(u.get("openId"))), uid, LocalDate.now().toString());
            db.update("DELETE FROM hw_user WHERE id=?", uid);
        }, "SELECT image_key FROM hw_page WHERE user_id=? FOR UPDATE", uid);
    }

    /** 删记录和「这些照片要删」一起记下，再去删文件：文件没删成，定时清理会接着删。 */
    private void remove(Runnable rows, String photos, Object... args) {
        List<String> keys = db.tx(() -> {
            List<String> k = db.list(photos, args).stream().map(r -> Db.s(r.get("imageKey"))).toList();
            for (String key : k) db.update("INSERT IGNORE INTO hw_trash(image_key) VALUES (?)", key);
            rows.run();
            return k;
        });
        keys.forEach(this::purge);
    }

    /** 不再用的一张照片（重传、转正后的旧图，没用上的新图） */
    void discard(String key) {
        db.update("INSERT IGNORE INTO hw_trash(image_key) VALUES (?)", key);
        purge(key);
    }

    private void purge(String key) { if (images.delete(key)) db.update("DELETE FROM hw_trash WHERE image_key=?", key); }

    /** 定时清理：上次没删成的再删；没有任何作业在用的照片（存到一半断电、删作业时刚好传上来的）也删掉。 */
    void sweepPhotos() {
        for (var r : db.list("SELECT image_key FROM hw_trash ORDER BY created_at LIMIT 2000")) purge(Db.s(r.get("imageKey")));
        List<String> orphans = new ArrayList<>();
        long[] seen = {0};
        images.eachOld(keys -> {
            seen[0] += keys.size();
            for (int i = 0; i < keys.size(); i += 500) {
                List<String> part = keys.subList(i, Math.min(keys.size(), i + 500));
                Set<String> used = new java.util.HashSet<>(db.list("SELECT image_key FROM hw_page WHERE image_key IN (" + String.join(",", Collections.nCopies(part.size(), "?")) + ")", part.toArray()).stream().map(r -> Db.s(r.get("imageKey"))).toList());
                part.stream().filter(k -> !used.contains(k)).forEach(orphans::add);
            }
        });
        if (orphans.isEmpty()) return;
        if (orphans.size() > 50 && orphans.size() * 2L > seen[0]) { // 多半是连错库或刚恢复了旧备份，不能照着删
            log.error("没人用的照片太多，先不删，请人看一下 {}/{}", orphans.size(), seen[0]);
            return;
        }
        orphans.forEach(this::discard);
        log.info("清掉没人用的照片 {} 张", orphans.size());
    }

    private Map<String, Object> child(long uid, long id) { return db.must("孩子", "SELECT * FROM hw_child WHERE id=? AND user_id=?", id, uid); }

    // ------------------------------------------------------------ 作业

    public Map<String, Object> create(long uid, long childId) {
        var c = child(uid, childId);
        if (usedPages(uid) >= props.dailyPages) throw quota();
        return Map.of("id", db.insert("INSERT INTO hw_homework(user_id,child_id,grade) VALUES (?,?,?)", uid, childId, Db.i(c.get("grade"))));
    }

    public Map<String, Object> addPage(long uid, long hid, int pageNo, org.springframework.core.io.InputStreamSource raw) {
        var h = homework(uid, hid);
        if (Db.b(h.get("submitted"))) throw ApiException.bad("SUBMITTED", "这次作业已经提交了");
        if (pageNo < 1 || pageNo > MAX_PAGES) throw ApiException.bad("PAGE_INVALID", "一次最多 " + MAX_PAGES + " 页");
        // 传了就算，重传、删草稿都不退：解码和存盘已经花掉了。留到额度的三倍，断网重传、换几张够用
        if (!spend(uid, "uploads", 1, props.dailyPages * 3)) throw new ApiException(429, "QUOTA", "今天传的照片太多了，明天再来吧");
        var s = images.save(raw);
        var old = db.one("SELECT image_key FROM hw_page WHERE homework_id=? AND page_no=?", hid, pageNo);
        try { // 断网重传同一页时覆盖
            db.update("INSERT INTO hw_page(homework_id,user_id,page_no,image_key,width,height) VALUES (?,?,?,?,?,?) "
                    + "ON DUPLICATE KEY UPDATE image_key=VALUES(image_key),width=VALUES(width),height=VALUES(height)", hid, uid, pageNo, s.key(), s.width(), s.height());
        } catch (RuntimeException e) {
            discard(s.key());
            throw e;
        }
        if (old != null) discard(Db.s(old.get("imageKey")));
        return Map.of("pageNo", pageNo);
    }

    @Transactional
    public void submit(long uid, long hid) {
        var h = db.must("作业", "SELECT * FROM hw_homework WHERE id=? AND user_id=? FOR UPDATE", hid, uid);
        if (Db.b(h.get("submitted"))) return; // 重复点提交不重复扣额度
        int n = (int) db.count("SELECT COUNT(*) FROM hw_page WHERE homework_id=?", hid);
        if (n == 0) throw ApiException.bad("NO_PAGE", "还没有照片");
        if (!props.wechatConfigured() && trialPages() + n > props.dailyPages * TRIAL_USERS) throw new ApiException(429, "QUOTA", "今天试用的人太多了，明天再来吧");
        if (!spend(uid, "pages", n, props.dailyPages)) throw quota();
        db.update("UPDATE hw_homework SET submitted=1 WHERE id=?", hid);
        db.update("UPDATE hw_page SET status='pending' WHERE homework_id=?", hid);
    }

    /** 试用账号换个设备号就是新的，管不住单个人，所以另设一个合计上限 */
    private long trialPages() {
        String day = LocalDate.now().toString();
        return db.count("SELECT (SELECT COALESCE(SUM(pages),0) FROM hw_usage WHERE day=?)+(SELECT COALESCE(SUM(pages),0) FROM hw_usage_left WHERE day=?)", day, day);
    }

    /** 当天用量加 n，超过上限就不加。what 只传固定的列名。 */
    private boolean spend(long uid, String what, int n, int max) {
        String day = LocalDate.now().toString();
        db.update("INSERT INTO hw_usage(user_id,day) VALUES (?,?) ON DUPLICATE KEY UPDATE day=day", uid, day);
        return db.update("UPDATE hw_usage SET " + what + "=" + what + "+? WHERE user_id=? AND day=? AND " + what + "+?<=?", n, uid, day, n, max) == 1;
    }

    private int usedPages(long uid) {
        var u = db.one("SELECT pages FROM hw_usage WHERE user_id=? AND day=?", uid, LocalDate.now().toString());
        return u == null ? 0 : Db.i(u.get("pages"));
    }
    private ApiException quota() { return new ApiException(429, "QUOTA", "今天已经批改 " + props.dailyPages + " 页，明天再来吧"); }

    public List<Map<String, Object>> list(long uid, long childId, long before, int limit) {
        var rows = db.list("SELECT h.id,h.title,h.created_at,"
                + "GROUP_CONCAT(DISTINCT NULLIF(NULLIF(p.subject,'其他'),'') ORDER BY p.page_no SEPARATOR '、') subject,"
                + "COUNT(DISTINCT p.id) pages,"
                + "SUM(p.status IN ('pending','grading')) waiting, SUM(p.recheck IN (1,2)) looking, SUM(p.recheck=4) unlooked, SUM(p.status='failed') failed, SUM(p.review IS NOT NULL) essays, MIN(CASE WHEN p.page_no=1 THEN p.image_key END) image_key "
                + "FROM hw_homework h JOIN hw_page p ON p.homework_id=h.id WHERE h.user_id=? AND h.child_id=? AND h.submitted=1 AND h.id<? GROUP BY h.id ORDER BY h.id DESC LIMIT ?",
                uid, childId, before <= 0 ? Long.MAX_VALUE : before, rows(limit));
        var counts = counts(rows.stream().map(r -> r.get("id")).toList());
        for (var r : rows) {
            r.put("counts", counts.get(Db.num(r.get("id"))));
            r.put("image", images.thumbUrl(Db.s(r.remove("imageKey"))));
        }
        return rows;
    }

    private static int rows(int limit) { return Math.max(1, Math.min(MAX_LIST, limit)); }

    /** 每次作业各判定有几处；done 是其中已经弄懂或补好的。 */
    private Map<Long, Map<String, Object>> counts(List<Object> ids) {
        Map<Long, Map<String, Object>> all = new HashMap<>();
        for (Object id : ids) all.put(Db.num(id), new LinkedHashMap<>(Map.of("correct", 0L, "wrong", 0L, "blank", 0L, "unsure", 0L, "done", 0L)));
        if (ids.isEmpty()) return all;
        for (var r : db.list("SELECT i.homework_id,i.verdict,COUNT(*) n,SUM(" + DONE + ") done FROM hw_item i LEFT JOIN hw_mistake k ON k.item_id=i.id WHERE i.verdict<>'skip' AND i.homework_id IN ("
                + String.join(",", Collections.nCopies(ids.size(), "?")) + ") GROUP BY i.homework_id,i.verdict", ids.toArray())) {
            var m = all.get(Db.num(r.get("homeworkId")));
            m.put(Db.s(r.get("verdict")), r.get("n"));
            m.put("done", Db.num(m.get("done")) + Db.num(r.get("done")));
        }
        return all;
    }

    public Map<String, Object> get(long uid, long hid) {
        var h = homework(uid, hid);
        Map<String, Object> m = new LinkedHashMap<>();
        for (String k : List.of("id", "childId", "grade", "title", "createdAt")) m.put(k, h.get(k));
        m.put("counts", counts(List.of(hid)).get(hid));
        var pages = db.list("SELECT id,page_no,image_key,width,height,status,explained,error_code,review,recheck,found FROM hw_page WHERE homework_id=? ORDER BY page_no", hid);
        var items = db.list("SELECT i.id,i.page_id,i.kind,i.seq,i.no,i.stem,i.student,i.answer,i.verdict,i.x0,i.y0,i.x1,i.y1,i.note,i.cause,i.hint,i.knowledge,i.user_fixed,i.seen_blank,i.ai_verdict='none' own," + DONE + " done "
                + "FROM hw_item i LEFT JOIN hw_mistake k ON k.item_id=i.id WHERE i.homework_id=? ORDER BY i.page_id,i.seq", hid);
        for (var i : items) {
            i.put("done", Db.b(i.get("done")));
            i.put("own", Db.b(i.get("own")));
            i.put("writing", writing.contains(Db.num(i.get("id"))));
        }
        for (var p : pages) {
            p.put("image", images.url(Db.s(p.remove("imageKey"))));
            p.put("review", review(p.get("review")));
            int look = Db.i(p.remove("recheck"));
            p.put("look", look == 0 ? "" : look < 3 ? "doing" : look == 3 ? "done" : "failed"); // 先快批，再细看一遍
            boolean settled = "done".equals(p.get("status"));
            p.put("items", inOrder(items.stream().filter(i -> i.get("pageId").equals(p.get("id"))).toList()).stream().map(i -> guard(i, settled)).toList());
        }
        m.put("pages", pages);
        return m;
    }

    /** 后来补的（细看补的、家长补的）按位置插回去，一处一处看的时候不用跳来跳去。 */
    private static List<Map<String, Object>> inOrder(List<Map<String, Object>> items) {
        List<Map<String, Object>> out = new ArrayList<>(items.stream().filter(i -> Db.i(i.get("seq")) < LATE_SEQ).toList());
        for (var o : items) if (Db.i(o.get("seq")) >= LATE_SEQ) {
            int at = 0;
            while (at < out.size() && Db.i(out.get(at).get("y0")) < Db.i(o.get("y1"))) at++;
            out.add(at, o);
        }
        return out;
    }

    /**
     * 题目交给家长之前都过这一道，整页和单题一个规矩：
     * 复核没做完之前，有疑问的只说「核对中」，不先冤枉孩子；没写的、有一遍看到是没写的，都不给答案——我们批改作业，不代写作业。
     */
    private static Map<String, Object> guard(Map<String, Object> i, boolean settled) {
        boolean mine = Db.b(i.get("userFixed")), checking = !settled && !mine && !"correct".equals(i.get("verdict"));
        boolean seenBlank = Db.b(i.remove("seenBlank")) && "unsure".equals(i.get("verdict"));
        if (checking) {
            i.put("verdict", "checking");
            i.put("hint", "");
        }
        if (checking || seenBlank || "blank".equals(i.get("verdict"))) {
            i.put("answer", "");
            i.put("note", "");
            i.put("cause", "");
            i.put("steps", List.of());
            if (mine) i.put("student", ""); // 机器读到过字，家长说没写
        }
        i.put("closed", seenBlank); // 拿不准写没写，不给答案，也不能再要讲解
        return i;
    }

    public void retry(long uid, long pageId) {
        var p = db.must("作业页", "SELECT id,status FROM hw_page WHERE id=? AND user_id=?", pageId, uid);
        if (!"failed".equals(p.get("status"))) return;
        useExtra(uid); // 重批不扣页数，但也不能无限点
        db.update("UPDATE hw_page SET status='pending',attempts=0,error_code='',claimed_at=NULL WHERE id=? AND status='failed'", pageId);
    }

    public void delete(long uid, long hid) {
        homework(uid, hid);
        remove(() -> db.update("DELETE FROM hw_homework WHERE id=? AND user_id=?", hid, uid), "SELECT image_key FROM hw_page WHERE homework_id=? FOR UPDATE", hid);
    }

    private Map<String, Object> homework(long uid, long id) { return db.must("作业", "SELECT * FROM hw_homework WHERE id=? AND user_id=?", id, uid); }

    // ------------------------------------------------------------ 单题

    private Map<String, Object> itemRow(long uid, long id) {
        return db.must("题目", "SELECT i.*,h.child_id,h.grade,p.subject,p.image_key,p.width,p.height,p.explained page_explained,p.status page_status FROM hw_item i JOIN hw_homework h ON h.id=i.homework_id "
                + "JOIN hw_page p ON p.id=i.page_id WHERE i.id=? AND i.user_id=?", id, uid);
    }

    public Map<String, Object> item(long uid, long id) {
        var r = itemRow(uid, id);
        r.put("steps", steps(r.get("steps")));
        images.putStrip(r);
        String page = Db.s(r.remove("pageStatus"));
        boolean settled = !Set.of("pending", "grading", "explaining").contains(page);
        r.put("explaining", !settled || writing.contains(id));
        r.put("own", "none".equals(r.get("aiVerdict")));
        for (String k : List.of("pageExplained", "userId", "aiStudent", "aiAnswer")) r.remove(k);
        var k = db.one("SELECT id,mastered FROM hw_mistake WHERE item_id=?", id);
        r.put("mistakeId", k == null ? null : k.get("id"));
        r.put("done", switch (Db.s(r.get("verdict"))) {
            case "wrong" -> k != null && Db.b(k.get("mastered"));
            case "blank" -> Db.b(r.get("settled"));
            default -> false;
        });
        r.remove("settled");
        r.put("practices", db.list("SELECT id,stem,answer,steps,result FROM hw_practice WHERE item_id=? ORDER BY id", id).stream().peek(p -> p.put("steps", steps(p.get("steps")))).toList());
        return guard(r, settled);
    }

    /** 点评没写完之前库里是空对象，对外当作没有 */
    private Map<?, ?> review(Object json) {
        try {
            Map<?, ?> m = json == null ? Map.of() : mapper.readValue(json.toString(), Map.class);
            return m.isEmpty() ? null : m;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return null;
        }
    }

    void saveReview(long pageId, Map<String, Object> review) {
        try {
            db.update("UPDATE hw_page SET review=? WHERE id=?", mapper.writeValueAsString(review), pageId);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public Map<String, Object> exportPage(long uid, long pageId) {
        var p = db.must("作业页", "SELECT id,status FROM hw_page WHERE id=? AND user_id=?", pageId, uid);
        if (!"done".equals(p.get("status"))) throw ApiException.bad("NOT_READY", "还没批完，请稍等");
        return Map.of("url", images.exportUrl("m/" + pageId + ".jpg"));
    }

    private static final List<String> PRINT_SUBJECTS = List.of("", "数学", "语文", "英语", "物理", "化学", "生物", "历史", "地理", "道法", "其他");
    public static String printSubject(int i) { return i >= 0 && i < PRINT_SUBJECTS.size() ? PRINT_SUBJECTS.get(i) : ""; }

    public Map<String, Object> exportSheet(long uid, long childId, String subject) {
        child(uid, childId);
        String s = subject == null ? "" : subject.trim();
        if (!PRINT_SUBJECTS.contains(s)) throw ApiException.bad("SUBJECT_INVALID", "没有这个学科");
        long n = printable(childId, s);
        if (n == 0) throw ApiException.bad("EMPTY", "没有要打印的错题");
        return Map.of("url", images.exportUrl("w/" + childId + "-" + PRINT_SUBJECTS.indexOf(s) + ".pdf"), "count", Math.min(40, n));
    }

    /** 作文里的错字没法单独出成一道题，不进重练卷 */
    private long printable(long childId, String subject) {
        return db.count("SELECT COUNT(*) FROM hw_mistake k JOIN hw_item i ON i.id=k.item_id WHERE k.child_id=? AND k.mastered=0 AND i.kind='' AND (?='' OR k.subject=?)", childId, subject, subject);
    }

    private List<?> steps(Object json) {
        try {
            return json == null ? List.of() : mapper.readValue(json.toString(), List.class);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return List.of();
        }
    }

    /**
     * 家长改批改：判定、孩子写的、正确答案都能改，去掉记号也行。立即生效，以家长说的为准；机器原来怎么说的留着，后台能看到。
     * student、answer 传空值表示没改。
     * @return false 表示这处已经不在了（家长把自己补的去掉）
     */
    @Transactional
    public boolean fix(long uid, long id, String verdict, String student, String answer) {
        if (verdict == null || !Set.of("correct", "wrong", "blank", "skip").contains(verdict)) throw ApiException.bad("VERDICT_INVALID", "请选择对、错或没写");
        db.must("题目", "SELECT id FROM hw_item WHERE id=? AND user_id=? FOR UPDATE", id, uid); // 和后台写讲解的排个先后
        var r = itemRow(uid, id);
        String now = Db.s(r.get("verdict")), ai = Db.s(r.get("aiVerdict")), s0 = Db.s(r.get("student")), a0 = Db.s(r.get("answer"));
        if (verdict.equals("skip") && ai.equals("none")) {
            db.update("DELETE FROM hw_item WHERE id=?", id);
            return false;
        }
        boolean says = verdict.equals("wrong") || verdict.equals("correct");
        String s = says ? typed(student, s0) : s0, a = says ? typed(answer, a0) : a0;
        if (verdict.equals("wrong") && !a.isEmpty() && a.equals(s)) {
            if (answer != null) throw ApiException.bad("SAME_TEXT", "孩子写的和正确答案一样，那就是写对了");
            a = a0 = ""; // 机器判对的，答案是照抄孩子写的；现在说错了，得重新算
        }
        boolean words = !s.equals(s0) || !a.equals(a0);
        if (now.equals(verdict) && !words) return true;
        // 讲解是照着原来的结论写的：改了字，或者机器从没说过它错，就得重写
        if (words || verdict.equals("wrong") && !now.equals("wrong") && !ai.equals("wrong")) db.update("UPDATE hw_item SET cause='',hint='',steps=NULL,error_type='' WHERE id=?", id);
        String s1 = before(r.get("aiStudent"), s0, s), a1 = before(r.get("aiAnswer"), a0, a);
        boolean changed = !ai.equals(verdict) || s1 != null || a1 != null; // 改来改去又和机器一样，就当没改过
        db.update("UPDATE hw_item SET verdict=?,user_fixed=?,settled=IF(?,0,settled),student=?,answer=?,ai_student=?,ai_answer=? WHERE id=?", verdict, changed, !now.equals(verdict), s, a, s1, a1, id);
        if (verdict.equals("wrong")) addMistake(r);
        else db.update("DELETE FROM hw_mistake WHERE item_id=?", id);
        db.update("DELETE FROM hw_feedback WHERE item_id=? AND kind='verdict' AND handled=0", id);
        if (changed) tell(uid, id, ai, verdict, ((s1 == null ? "" : "写的是：" + shown(s1) + " → " + shown(s) + "　") + (a1 == null ? "" : "正确答案：" + shown(a1) + " → " + shown(a))).strip());
        return true;
    }

    /** AI 漏批的地方，家长在照片上点一下补上。x、y 是千分比位置。没批成的页也能这样自己批。 */
    @Transactional
    public long add(long uid, long pageId, int x, int y, String verdict, String student, String answer) {
        if (verdict == null || !Set.of("correct", "wrong", "blank").contains(verdict)) throw ApiException.bad("VERDICT_INVALID", "请选择对、错或没写");
        if (x < 0 || x > 1000 || y < 0 || y > 1000) throw ApiException.bad("PLACE_INVALID", "请点在照片上");
        var p = db.must("作业页", "SELECT p.*,h.child_id FROM hw_page p JOIN hw_homework h ON h.id=p.homework_id WHERE p.id=? AND p.user_id=? FOR UPDATE", pageId, uid);
        if (!Set.of("done", "failed").contains(Db.s(p.get("status")))) throw ApiException.bad("NOT_READY", "还没批完，请稍等");
        if (db.count("SELECT COUNT(*) FROM hw_item WHERE page_id=? AND ai_verdict='none'", pageId) >= MAX_OWN) throw ApiException.bad("TOO_MANY", "这一页最多补 " + MAX_OWN + " 处");
        boolean blank = verdict.equals("blank"), essay = p.get("review") != null && verdict.equals("wrong");
        int w = 110, h = Math.max(16, Math.min(80, 46 * Db.i(p.get("width")) / Math.max(1, Db.i(p.get("height"))))), x0 = Math.max(0, Math.min(1000 - w, x - w / 2)), y0 = Math.max(0, Math.min(1000 - h, y - h / 2));
        long id = db.insert("INSERT INTO hw_item(page_id,homework_id,user_id,seq,student,answer,verdict,ai_verdict,x0,y0,x1,y1,kind,user_fixed) VALUES (?,?,?,?,?,?,?,'none',?,?,?,?,?,1)", pageId, p.get("homeworkId"), uid,
                Math.max(OWN_SEQ, db.count("SELECT COALESCE(MAX(seq),0)+1 FROM hw_item WHERE page_id=?", pageId)), blank ? "" : typed(student, ""), blank ? "" : typed(answer, ""), verdict, x0, y0, x0 + w, y0 + h, essay ? "essay" : "");
        db.update("UPDATE hw_page SET status='done',explained=1,error_code='' WHERE id=? AND status='failed'", pageId);
        if (verdict.equals("wrong")) addMistake(itemRow(uid, id));
        tell(uid, id, "none", verdict, "");
        return id;
    }

    private static String typed(String text, String old) {
        if (text == null) return old;
        String t = text.replaceAll("\\p{Cntrl}", " ").strip();
        if (t.length() > MAX_TEXT) throw ApiException.bad("TEXT_TOO_LONG", "最多写 " + MAX_TEXT + " 个字");
        return t;
    }
    /** 机器原来的那份只记第一次；改回原样就当没改过。 */
    private static String before(Object kept, String old, String now) {
        String k = kept != null ? kept.toString() : old.equals(now) ? null : old;
        return now.equals(k) ? null : k;
    }
    private static String shown(String s) { return s.isEmpty() ? "（空）" : s.length() > 60 ? s.substring(0, 60) + "…" : s; }

    private void tell(long uid, long id, String ai, String user, String diff) {
        db.update("INSERT INTO hw_feedback(user_id,item_id,kind,ai_verdict,user_verdict,content) VALUES (?,?,'verdict',?,?,?)", uid, id, ai, user, diff);
    }

    /** 二次核对后仍是错的才进错题本。 */
    void collectMistakes(Object pageId) {
        db.update("INSERT IGNORE INTO hw_mistake(user_id,child_id,item_id,subject,knowledge) SELECT i.user_id,h.child_id,i.id,p.subject,i.knowledge "
                + "FROM hw_item i JOIN hw_homework h ON h.id=i.homework_id JOIN hw_page p ON p.id=i.page_id WHERE i.page_id=? AND i.verdict='wrong'", pageId);
    }

    private void addMistake(Map<String, Object> r) {
        db.update("INSERT IGNORE INTO hw_mistake(user_id,child_id,item_id,subject,knowledge) VALUES (?,?,?,?,?)",
                r.get("userId"), r.get("childId"), r.get("id"), Db.s(r.get("subject")).isEmpty() ? "其他" : r.get("subject"), r.get("knowledge"));
    }

    /** 改完马上返回，讲解放到后台写，家长可以接着改下一处。要在改动提交之后调用。 */
    public Map<String, Object> written(long uid, long id) {
        if (unwritten(itemRow(uid, id)) && writing.add(id)) try {
            writers.execute(() -> {
                try {
                    for (int k = 0; k < 3 && !write(uid, id); k++) log.info("写讲解时家长又改了，照最新的重写 item={}", id);
                } catch (AiException | ApiException e) {
                    log.warn("改过的题讲解没写成 item={} {}", id, e.getMessage()); // 单题页有「讲讲这道题」可以再要一次
                } catch (RuntimeException e) {
                    log.error("改过的题讲解出错 item={}", id, e);
                } finally {
                    writing.remove(id);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) { // 正在停机
            writing.remove(id);
        }
        return item(uid, id);
    }

    /** 结论定了、还没有对应讲解的（批完以后只有家长改过才会这样） */
    private static boolean unwritten(Map<String, Object> r) {
        return !"explaining".equals(r.get("pageStatus"))
                && ("wrong".equals(r.get("verdict")) && Db.s(r.get("cause")).isEmpty() || "blank".equals(r.get("verdict")) && Db.s(r.get("hint")).isEmpty());
    }

    /** 按家长的结论读题、写讲解。
     * @return false 表示写的这会儿家长又改了，这一版没用上 */
    private boolean write(long uid, long id) {
        var r = itemRow(uid, id);
        if (!unwritten(r)) return true;
        useExtra(uid);
        Grader.Item it = toItem(r);
        var f = grader.fixed(images.read(Db.s(r.get("imageKey"))), Db.i(r.get("grade")), Db.s(r.get("subject")), it, Db.num(r.get("pageId")), 85);
        var e = f.say();
        boolean blank = it.verdict().equals("blank"), noWork = !blank && it.student().isEmpty() && e.student().isEmpty();
        if (noWork) e = new Grader.Explain(e.seq(), "", e.verdict(), "", "没有作答", e.knowledge(), NO_WORK, e.hint(), List.of());
        if (blank ? e.hint().isEmpty() : e.cause().isEmpty()) throw new AiException("empty");
        String stem = or(it.stem(), f.stem());
        var exact = blank || noWork || !it.answer().isEmpty() ? null : Arithmetic.value(stem); // 纯算式的答案以程序算的为准
        int[] b = "none".equals(r.get("aiVerdict")) && near(it.box(), f.box()) ? f.box() : it.box(); // 手指点得粗，圈要贴着字
        try {
            boolean used = db.update("UPDATE hw_item SET no=?,stem=?,student=?,answer=?,x0=?,y0=?,x1=?,y1=?,error_type=?,knowledge=?,cause=?,hint=?,steps=? WHERE id=? AND verdict=? AND student=? AND answer=?",
                    or(it.no(), f.no()), stem, or(it.student(), e.student()), or(it.answer(), exact != null ? exact.toString() : e.answer()), b[0], b[1], b[2], b[3], f.agree() || noWork ? e.errorType() : "请再核对",
                    e.knowledge(), e.cause(), e.hint(), mapper.writeValueAsString(e.steps()), id, it.verdict(), it.student(), it.answer()) == 1;
            if (used) db.update("UPDATE hw_mistake SET knowledge=? WHERE item_id=?", e.knowledge(), id);
            return used;
        } catch (com.fasterxml.jackson.core.JsonProcessingException x) {
            throw new IllegalStateException(x);
        }
    }

    private static String or(String a, String b) { return a.isEmpty() ? b : a; }
    /** 模型找到的作答要包着家长点的位置，也不能大得离谱 */
    static boolean near(int[] tap, int[] box) {
        if (box == null || box[3] - box[1] > 250) return false;
        int x = (tap[0] + tap[2]) / 2, y = (tap[1] + tap[3]) / 2;
        return x > box[0] - 45 && x < box[2] + 45 && y > box[1] - 30 && y < box[3] + 30;
    }

    /** 讲解没生成时补一次：模型当时失败的，或家长改过、后台没写成的。 */
    public Map<String, Object> explain(long uid, long id) {
        var r = itemRow(uid, id);
        if ("explaining".equals(r.get("pageStatus"))) return item(uid, id);
        if (!"unsure".equals(r.get("verdict"))) {
            if (unwritten(r) && writing.add(id)) try {
                write(uid, id);
            } catch (AiException e) {
                throw busy();
            } finally {
                writing.remove(id);
            }
            return item(uid, id); // 后台正在写的，页面会接着等
        }
        boolean seenBlank = Db.b(r.get("seenBlank"));
        if (!Db.s(r.get("cause")).isEmpty() || seenBlank && !Db.s(r.get("hint")).isEmpty()) return item(uid, id);
        useExtra(uid);
        try {
            var out = grader.explain(images.read(Db.s(r.get("imageKey"))), Db.i(r.get("grade")), Db.s(r.get("subject")), List.of(toItem(r)), Db.num(r.get("pageId")), 70, false);
            if (out.isEmpty()) throw new AiException("empty");
            Grader.Explain e = out.get(0);
            // 当时没复核成的先标了「请看一眼」，补讲解时一起定下来
            String v = seenBlank ? Grader.merge("blank", e.verdict()) : e.verdict();
            r.put("knowledge", e.knowledge());
            db.tx(() -> { // 等讲解的这会儿家长自己定了，就听家长的，这一版不要
                if (applyExplain(id, e, "unsure", v) && v.equals("wrong")) addMistake(r);
                return null;
            });
        } catch (AiException e) {
            throw busy();
        }
        return item(uid, id);
    }

    static Grader.Item toItem(Map<String, Object> r) {
        return new Grader.Item(Db.i(r.get("seq")), Db.s(r.get("no")), Db.s(r.get("stem")), Db.s(r.get("student")), Db.s(r.get("answer")), Db.s(r.get("verdict")),
                new int[]{Db.i(r.get("x0")), Db.i(r.get("y0")), Db.i(r.get("x1")), Db.i(r.get("y1"))}, Db.s(r.get("note")), Db.s(r.get("kind")));
    }

    /** 只在这处还是 now、家长也没动过时才写。
     * @return 写上了没有 */
    boolean applyExplain(long itemId, Grader.Explain e, String now, String verdict) {
        String student = verdict.equals("blank") ? "" : e.student();
        try {
            if (db.update("UPDATE hw_item SET verdict=?,ai_verdict=?,student=IF(?='',student,?),answer=IF(?='',answer,?),error_type=?,knowledge=?,cause=?,hint=?,steps=? WHERE id=? AND verdict=? AND user_fixed=0",
                    verdict, verdict, student, student, e.answer(), e.answer(), e.errorType(), e.knowledge(), e.cause(), e.hint(), mapper.writeValueAsString(e.steps()), itemId, now) == 0) return false;
            // 没写的、有一遍看到是没写的：库里也不留答案
            db.update("UPDATE hw_item SET answer='',cause='',steps='[]' WHERE id=? AND (verdict='blank' OR verdict='unsure' AND seen_blank=1)", itemId);
            return true;
        } catch (com.fasterxml.jackson.core.JsonProcessingException x) {
            throw new IllegalStateException(x);
        }
    }

    public Map<String, Object> practice(long uid, long id) {
        var r = itemRow(uid, id);
        if (!Db.s(r.get("kind")).isEmpty()) throw ApiException.bad("ESSAY", "作文里的错处不出练习题");
        if (!"wrong".equals(r.get("verdict"))) throw ApiException.bad("NOT_WRONG", "这道题不在错题里");
        if (Db.s(r.get("stem")).isEmpty()) throw ApiException.bad("NOT_READY", "题目还没读出来，先点「讲讲这道题」");
        var used = db.list("SELECT stem FROM hw_practice WHERE item_id=? ORDER BY id", id).stream().map(x -> Db.s(x.get("stem"))).toList();
        if (used.size() >= 5) throw ApiException.bad("PRACTICE_MAX", "这道题已经练了 5 次，换一道吧");
        useExtra(uid);
        try {
            var p = grader.practice(Db.i(r.get("grade")), Db.s(r.get("subject")), Db.s(r.get("stem")), Db.s(r.get("answer")), Db.s(r.get("knowledge")), used);
            long pid = db.insert("INSERT INTO hw_practice(item_id,user_id,stem,answer,steps) VALUES (?,?,?,?,?)", id, uid, p.stem(), p.answer(), mapper.writeValueAsString(p.steps()));
            return Map.of("id", pid, "stem", p.stem(), "answer", p.answer(), "steps", p.steps());
        } catch (AiException | com.fasterxml.jackson.core.JsonProcessingException e) {
            throw busy();
        }
    }

    /** 练完自己说：做对了就把原题划掉，没做对就留在错题本里。 */
    @Transactional
    public Map<String, Object> practiced(long uid, long pid, boolean right) {
        var p = db.must("练习题", "SELECT item_id FROM hw_practice WHERE id=? AND user_id=?", pid, uid);
        db.update("UPDATE hw_practice SET result=? WHERE id=?", right ? 1 : 0, pid);
        db.update("UPDATE hw_mistake SET mastered=?,mastered_at=IF(?,NOW(),NULL) WHERE item_id=? AND user_id=?", right, right, p.get("itemId"), uid);
        return Map.of("done", right);
    }

    /** 没写的题，孩子在纸上补好了、没有重拍。 */
    public void settle(long uid, long id, boolean done) {
        if (db.update("UPDATE hw_item SET settled=? WHERE id=? AND user_id=? AND verdict='blank'", done, id, uid) == 0) throw ApiException.notFound("题目不存在");
    }

    private void useExtra(long uid) {
        if (!spend(uid, "extras", 1, DAILY_EXTRAS))
            throw new ApiException(429, "QUOTA", "今天用得够多了，明天继续");
    }
    private static ApiException busy() { return new ApiException(503, "AI_BUSY", "老师正忙，请过一会儿再试"); }

    // ------------------------------------------------------------ 错题本

    public Map<String, Object> mistakes(long uid, long childId, String subject, String knowledge, boolean mastered, long before, int limit) {
        child(uid, childId);
        List<Object> a = new ArrayList<>(List.of(uid, childId, mastered, before <= 0 ? Long.MAX_VALUE : before));
        String where = "";
        if (subject != null && !subject.isBlank()) { where += " AND k.subject=?"; a.add(subject); }
        if (knowledge != null && !knowledge.isBlank()) { where += " AND k.knowledge=?"; a.add(knowledge); }
        a.add(rows(limit));
        var rows = db.list("SELECT k.id,k.item_id,k.subject,k.knowledge,k.mastered,k.created_at,i.kind,i.stem,i.student,i.answer,i.error_type,i.x0,i.y0,i.x1,i.y1,p.image_key,p.width,p.height "
                + "FROM hw_mistake k JOIN hw_item i ON i.id=k.item_id JOIN hw_page p ON p.id=i.page_id WHERE k.user_id=? AND k.child_id=? AND k.mastered=? AND k.id<?" + where + " ORDER BY k.id DESC LIMIT ?", a.toArray());
        rows.forEach(images::putStrip);
        String sub = subject == null ? "" : subject.trim();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("list", rows);
        m.put("subjects", db.list("SELECT subject,COUNT(*) n FROM hw_mistake WHERE child_id=? AND mastered=0 GROUP BY subject ORDER BY n DESC", childId));
        m.put("weak", db.list("SELECT knowledge,subject,COUNT(*) n FROM hw_mistake WHERE child_id=? AND mastered=0 AND knowledge<>'' AND (?='' OR subject=?) GROUP BY knowledge,subject ORDER BY n DESC,knowledge LIMIT 6", childId, sub, sub));
        m.put("printable", printable(childId, sub));
        m.put("open", db.count("SELECT COUNT(*) FROM hw_mistake WHERE child_id=? AND mastered=0", childId));
        m.put("week", db.one("SELECT COUNT(DISTINCT p.id) pages,COALESCE(SUM(i.verdict='wrong'),0) wrong,COUNT(i.id) items FROM hw_page p JOIN hw_homework h ON h.id=p.homework_id LEFT JOIN hw_item i ON i.page_id=p.id "
                + "WHERE h.child_id=? AND p.status='done' AND p.created_at>=CURDATE()-INTERVAL WEEKDAY(CURDATE()) DAY", childId));
        m.put("mastered", db.count("SELECT COUNT(*) FROM hw_mistake WHERE child_id=? AND mastered=1", childId));
        return m;
    }

    public void master(long uid, long id, boolean mastered) {
        if (db.update("UPDATE hw_mistake SET mastered=?,mastered_at=IF(?,NOW(),NULL) WHERE id=? AND user_id=?", mastered, mastered, id, uid) == 0) throw ApiException.notFound("错题不存在");
    }

    public void feedback(long uid, String content) {
        String c = content == null ? "" : content.trim();
        if (c.length() < 2 || c.length() > 500) throw ApiException.bad("CONTENT_INVALID", "请写 2 到 500 个字");
        if (db.count("SELECT COUNT(*) FROM hw_feedback WHERE user_id=? AND kind='suggest' AND created_at>NOW()-INTERVAL 1 DAY", uid) >= 10) throw new ApiException(429, "TOO_MANY", "今天已经提了很多条，我们会尽快看");
        db.update("INSERT INTO hw_feedback(user_id,kind,content) VALUES (?,'suggest',?)", uid, c);
    }
}
