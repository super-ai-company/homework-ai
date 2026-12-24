package com.homework.api.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.homework.api.ai.AiException;
import com.homework.api.ai.Grader;
import com.homework.api.common.ApiException;
import com.homework.api.common.Db;
import com.homework.api.config.AppProps;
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

/** 小程序业务。每个查询都带 user_id，查不到一律「不存在」，不暴露别人的数据是否存在。 */
@Service
public class Homeworks {
    public static final int MAX_PAGES = 6;
    private static final int MAX_CHILDREN = 5;
    private static final int DAILY_EXTRAS = 60;
    private static final int MAX_LIST = 200;
    private static final double PAPER_RATIO = 0.26;
    /** 这处已经弄懂：错题划掉了，或没写的补好了。i 是 hw_item，k 是左连的 hw_mistake */
    static final String DONE = "((i.verdict='wrong' AND COALESCE(k.mastered,0)=1) OR (i.verdict='blank' AND i.settled=1))";
    private final Db db;
    private final Images images;
    private final Grader grader;
    private final AppProps props;
    private final ObjectMapper mapper;

    public Homeworks(Db db, Images images, Grader grader, AppProps props, ObjectMapper mapper) {
        this.db = db;
        this.images = images;
        this.grader = grader;
        this.props = props;
        this.mapper = mapper;
    }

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
        List<String> keys = keys("SELECT p.image_key FROM hw_page p JOIN hw_homework h ON h.id=p.homework_id WHERE h.child_id=?", id);
        db.update("DELETE FROM hw_child WHERE id=? AND user_id=?", id, uid);
        keys.forEach(images::delete);
    }

    /** 注销：用户名下所有记录随外键级联删除，照片一起删。 */
    public void deleteAccount(long uid) {
        List<String> keys = keys("SELECT image_key FROM hw_page WHERE user_id=?", uid);
        db.update("DELETE FROM hw_user WHERE id=?", uid);
        keys.forEach(images::delete);
    }

    private Map<String, Object> child(long uid, long id) { return db.must("孩子", "SELECT * FROM hw_child WHERE id=? AND user_id=?", id, uid); }
    private List<String> keys(String sql, Object... a) { return db.list(sql, a).stream().map(r -> Db.s(r.get("imageKey"))).toList(); }

    // ------------------------------------------------------------ 作业

    public Map<String, Object> create(long uid, long childId) {
        var c = child(uid, childId);
        if (usedPages(uid) >= props.dailyPages) throw quota();
        return Map.of("id", db.insert("INSERT INTO hw_homework(user_id,child_id,grade) VALUES (?,?,?)", uid, childId, Db.i(c.get("grade"))));
    }

    public Map<String, Object> addPage(long uid, long hid, int pageNo, byte[] raw) {
        var h = homework(uid, hid);
        if (Db.b(h.get("submitted"))) throw ApiException.bad("SUBMITTED", "这次作业已经提交了");
        if (pageNo < 1 || pageNo > MAX_PAGES) throw ApiException.bad("PAGE_INVALID", "一次最多 " + MAX_PAGES + " 页");
        // 没提交的草稿也占地方：一天最多传额度的两倍
        if (db.count("SELECT COUNT(*) FROM hw_page WHERE user_id=? AND created_at>=CURDATE()", uid) >= props.dailyPages * 2L) throw new ApiException(429, "QUOTA", "今天传的照片太多了，明天再来吧");
        var s = images.save(raw);
        var old = db.one("SELECT image_key FROM hw_page WHERE homework_id=? AND page_no=?", hid, pageNo);
        try { // 断网重传同一页时覆盖
            db.update("INSERT INTO hw_page(homework_id,user_id,page_no,image_key,width,height) VALUES (?,?,?,?,?,?) "
                    + "ON DUPLICATE KEY UPDATE image_key=VALUES(image_key),width=VALUES(width),height=VALUES(height)", hid, uid, pageNo, s.key(), s.width(), s.height());
        } catch (RuntimeException e) {
            images.delete(s.key());
            throw e;
        }
        if (old != null) images.delete(Db.s(old.get("imageKey")));
        return Map.of("pageNo", pageNo);
    }

    @Transactional
    public void submit(long uid, long hid) {
        var h = db.must("作业", "SELECT * FROM hw_homework WHERE id=? AND user_id=? FOR UPDATE", hid, uid);
        if (Db.b(h.get("submitted"))) return; // 重复点提交不重复扣额度
        int n = (int) db.count("SELECT COUNT(*) FROM hw_page WHERE homework_id=?", hid);
        if (n == 0) throw ApiException.bad("NO_PAGE", "还没有照片");
        String day = LocalDate.now().toString();
        db.update("INSERT INTO hw_usage(user_id,day) VALUES (?,?) ON DUPLICATE KEY UPDATE pages=pages", uid, day);
        if (db.update("UPDATE hw_usage SET pages=pages+? WHERE user_id=? AND day=? AND pages+?<=?", n, uid, day, n, props.dailyPages) == 0) throw quota();
        db.update("UPDATE hw_homework SET submitted=1 WHERE id=?", hid);
        db.update("UPDATE hw_page SET status='pending' WHERE homework_id=?", hid);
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
                + "SUM(p.status IN ('pending','grading')) waiting, SUM(p.status='failed') failed, SUM(p.review IS NOT NULL) essays, MIN(CASE WHEN p.page_no=1 THEN p.image_key END) image_key "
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
        for (var r : db.list("SELECT i.homework_id,i.verdict,COUNT(*) n,SUM(" + DONE + ") done FROM hw_item i LEFT JOIN hw_mistake k ON k.item_id=i.id WHERE i.homework_id IN ("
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
        var pages = db.list("SELECT id,page_no,image_key,width,height,status,explained,error_code,review FROM hw_page WHERE homework_id=? ORDER BY page_no", hid);
        var items = db.list("SELECT i.id,i.page_id,i.kind,i.seq,i.no,i.stem,i.student,i.answer,i.verdict,i.x0,i.y0,i.x1,i.y1,i.note,i.cause,i.hint,i.knowledge,i.user_fixed," + DONE + " done "
                + "FROM hw_item i LEFT JOIN hw_mistake k ON k.item_id=i.id WHERE i.homework_id=? ORDER BY i.page_id,i.seq", hid);
        items.forEach(i -> i.put("done", Db.b(i.get("done"))));
        for (var p : pages) {
            p.put("image", images.url(Db.s(p.remove("imageKey"))));
            p.put("review", review(p.get("review")));
            boolean settled = "done".equals(p.get("status"));
            p.put("items", items.stream().filter(i -> i.get("pageId").equals(p.get("id"))).map(Homeworks::hideBlankAnswer)
                    // 复核没做完之前，有疑问的只说「核对中」，不先冤枉孩子
                    .peek(i -> { if (!settled && !"correct".equals(i.get("verdict")) && !Db.b(i.get("userFixed"))) { i.put("verdict", "checking"); i.put("answer", ""); } }).toList());
        }
        m.put("pages", pages);
        return m;
    }

    /** 没写的题不给答案：我们批改作业，不代写作业。 */
    private static Map<String, Object> hideBlankAnswer(Map<String, Object> i) {
        if ("blank".equals(i.get("verdict"))) { i.put("answer", ""); i.put("note", ""); i.put("steps", List.of()); }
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
        List<String> keys = keys("SELECT image_key FROM hw_page WHERE homework_id=?", hid);
        db.update("DELETE FROM hw_homework WHERE id=? AND user_id=?", hid, uid);
        keys.forEach(images::delete);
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
        r.put("explaining", "explaining".equals(r.remove("pageStatus")));
        r.remove("pageExplained");
        r.remove("userId");
        var k = db.one("SELECT id,mastered FROM hw_mistake WHERE item_id=?", id);
        r.put("mistakeId", k == null ? null : k.get("id"));
        r.put("done", switch (Db.s(r.get("verdict"))) {
            case "wrong" -> k != null && Db.b(k.get("mastered"));
            case "blank" -> Db.b(r.get("settled"));
            default -> false;
        });
        r.remove("settled");
        r.put("practices", db.list("SELECT id,stem,answer,steps,result FROM hw_practice WHERE item_id=? ORDER BY id", id).stream().peek(p -> p.put("steps", steps(p.get("steps")))).toList());
        return hideBlankAnswer(r);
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

    /** 家长改判：立即生效，错题本同步，后台能看到。 */
    @Transactional
    public Map<String, Object> fix(long uid, long id, String verdict) {
        if (verdict == null || !Set.of("correct", "wrong").contains(verdict)) throw ApiException.bad("VERDICT_INVALID", "请选择对或错");
        var r = itemRow(uid, id);
        String now = Db.s(r.get("verdict"));
        if (!now.equals(verdict)) {
            db.update("UPDATE hw_item SET verdict=?,user_fixed=1 WHERE id=?", verdict, id);
            if (verdict.equals("wrong")) addMistake(r);
            else db.update("DELETE FROM hw_mistake WHERE item_id=?", id);
            if (!Db.s(r.get("aiVerdict")).equals(verdict)) {
                db.update("DELETE FROM hw_feedback WHERE item_id=? AND kind='verdict'", id);
                db.update("INSERT INTO hw_feedback(user_id,item_id,kind,ai_verdict,user_verdict) VALUES (?,?,'verdict',?,?)", uid, id, r.get("aiVerdict"), verdict);
            } else db.update("DELETE FROM hw_feedback WHERE item_id=? AND kind='verdict' AND handled=0", id);
        }
        return item(uid, id);
    }

    private void addMistake(Map<String, Object> r) {
        db.update("INSERT IGNORE INTO hw_mistake(user_id,child_id,item_id,subject,knowledge) VALUES (?,?,?,?,?)",
                r.get("userId"), r.get("childId"), r.get("id"), r.get("subject"), r.get("knowledge"));
    }

    /** 讲解没生成（模型当时失败，或家长把「对」改成「错」）时补一次。 */
    public Map<String, Object> explain(long uid, long id) {
        var r = itemRow(uid, id);
        if (!Db.s(r.get("cause")).isEmpty() || "explaining".equals(r.get("pageStatus"))) return item(uid, id);
        useExtra(uid);
        Grader.Item it = toItem(r);
        try {
            var out = grader.explain(images.read(Db.s(r.get("imageKey"))), Db.i(r.get("grade")), Db.s(r.get("subject")), List.of(it), Db.num(r.get("pageId")), 70);
            if (out.isEmpty()) throw new AiException("empty");
            Grader.Explain e = out.get(0);
            String now = Db.s(r.get("verdict")); // 当时没复核成的先标了「请看一眼」，补讲解时一起定下来；家长改过的不动
            applyExplain(id, e, now.equals("unsure") && !Db.b(r.get("userFixed")) ? e.verdict() : now);
            if (now.equals("unsure") && !Db.b(r.get("userFixed")) && e.verdict().equals("wrong")) { r.put("knowledge", e.knowledge()); addMistake(r); }
        } catch (AiException e) {
            throw busy();
        }
        return item(uid, id);
    }

    static Grader.Item toItem(Map<String, Object> r) {
        return new Grader.Item(Db.i(r.get("seq")), Db.s(r.get("no")), Db.s(r.get("stem")), Db.s(r.get("student")), Db.s(r.get("answer")), Db.s(r.get("verdict")),
                new int[]{Db.i(r.get("x0")), Db.i(r.get("y0")), Db.i(r.get("x1")), Db.i(r.get("y1"))}, Db.s(r.get("note")), Db.s(r.get("kind")));
    }

    void applyExplain(long itemId, Grader.Explain e, String verdict) {
        String student = verdict.equals("blank") ? "" : e.student();
        try {
            db.update("UPDATE hw_item SET verdict=IF(user_fixed=1,verdict,?),ai_verdict=IF(user_fixed=1,ai_verdict,?),student=IF(?='',student,?),answer=IF(?='',answer,?),error_type=?,knowledge=?,cause=?,hint=?,steps=? WHERE id=?",
                    verdict, verdict, student, student, e.answer(), e.answer(), e.errorType(), e.knowledge(), e.cause(), e.hint(), mapper.writeValueAsString(e.steps()), itemId);
            db.update("UPDATE hw_mistake SET knowledge=? WHERE item_id=?", e.knowledge(), itemId);
        } catch (com.fasterxml.jackson.core.JsonProcessingException x) {
            throw new IllegalStateException(x);
        }
    }

    public Map<String, Object> practice(long uid, long id) {
        var r = itemRow(uid, id);
        if (!Db.s(r.get("kind")).isEmpty()) throw ApiException.bad("ESSAY", "作文里的错处不出练习题");
        if (!"wrong".equals(r.get("verdict"))) throw ApiException.bad("NOT_WRONG", "这道题不在错题里");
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
        String day = LocalDate.now().toString();
        db.update("INSERT INTO hw_usage(user_id,day) VALUES (?,?) ON DUPLICATE KEY UPDATE extras=extras", uid, day);
        if (db.update("UPDATE hw_usage SET extras=extras+1 WHERE user_id=? AND day=? AND extras<?", uid, day, DAILY_EXTRAS) == 0)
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
