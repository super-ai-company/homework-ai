package com.homework.api.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** 批改：初批（整页）→ 程序重算 → 二次核对并讲解。只管判断，不碰数据库。 */
@Component
public class Grader {
    public static final Set<String> VERDICTS = Set.of("correct", "wrong", "blank", "unsure");
    private static final Set<String> SUBJECTS = Set.of("数学", "语文", "英语", "物理", "化学", "生物", "历史", "地理", "道法");
    private static final Set<String> ERROR_TYPES = Set.of("计算错误", "审题错误", "概念不清", "步骤遗漏", "书写格式", "没有作答");

    public record Item(int seq, String no, String stem, String student, String answer, String verdict, int[] box, String note, String kind) {}
    public record Head(String photo, String subject, String title, int rotate, boolean essay) {}
    public record EssayItem(int seq, boolean ok, String knowledge, String cause) {}
    public record Essay(List<EssayItem> items, List<Item> more, Map<String, Object> review) {}
    public record Explain(int seq, String student, String verdict, String answer, String errorType, String knowledge, String cause, String hint, List<String> steps) {}
    public record Practice(String stem, String answer, List<String> steps) {}
    /** agree=false：模型核对后仍觉得孩子没写错。结论还是听家长的，但要把话说明白，不编造错误 */
    public record Fixed(boolean agree, String no, String stem, int[] box, Explain say) {}

    private final AiClient ai;
    private final ObjectMapper mapper;

    public Grader(AiClient ai, ObjectMapper mapper) {
        this.ai = ai;
        this.mapper = mapper;
    }

    public boolean available() { return ai.available(); }
    public boolean twoPass() { return ai.twoPass(); }

    /** 一页分上下两半同时批，中间留一条重叠带防漏；重叠带里的重复由调用方去掉。 */
    public enum Half {
        TOP("本次只批改作答位置在照片上半部分的（按高度千分比，box 的中心 y 小于 530），其余的不要输出。题干在上半、作答在下半的也不要输出。\n"),
        BOTTOM("本次只批改作答位置在照片下半部分的（按高度千分比，box 的中心 y 大于 470），其余的不要输出。题干在上半、作答在下半的要输出。\n");
        final String rule;
        Half(String rule) { this.rule = rule; }
        public boolean owns(int[] box) { int y = (box[1] + box[3]) / 2; return this == TOP ? y < 545 : y > 455; }
    }

    /** 初批（careful = 细看的那一遍）。模型每写完一项就立刻回调，照片上的红笔可以一处一处落下。onHead 返回 false 表示不用往下批了。 */
    public void grade(byte[] jpeg, int grade, Half half, Long pageId, boolean careful, Predicate<Head> onHead, Consumer<Item> onItem) {
        ItemReader reader = new ItemReader(mapper, onHead, i -> { if (half.owns(i.box())) onItem.accept(i); });
        ai.stream(careful ? "recheck" : "grade", !careful, Prompts.VERSION, Prompts.render("grade", Map.of("grade", Prompts.grade(grade), "part", half.rule)), jpeg, pageId, 170, 16000, reader::read);
        if (!reader.complete()) throw new AiException(reader.started() ? "truncated" : "bad_json"); // 断在半截不能当批完
    }

    /** 从还没写完的 JSON 里取出已经完整的 items 元素。 */
    public static final class ItemReader {
        private final ObjectMapper mapper;
        private final Predicate<Head> onHead;
        private final Consumer<Item> onItem;
        private int pos = -1, start = -1, depth, seq;
        private boolean quoted, escaped, closed, stopped;

        public ItemReader(ObjectMapper mapper, Predicate<Head> onHead, Consumer<Item> onItem) {
            this.mapper = mapper;
            this.onHead = onHead;
            this.onItem = onItem;
        }

        public boolean started() { return pos >= 0; }
        /** 收到了完整的 items，或主动叫停 */
        public boolean complete() { return closed || stopped; }

        /** @return false 表示不用再收了 */
        public boolean read(CharSequence all) {
            if (pos < 0) {
                String s = all.toString();
                int k = s.indexOf("\"items\""), open = k < 0 ? -1 : s.indexOf('[', k);
                if (open < 0) return true;
                pos = open + 1;
                if (!onHead.test(head(s.substring(Math.max(0, s.indexOf('{')), k)))) { stopped = true; return false; }
            }
            for (; pos < all.length() && !closed; pos++) {
                char c = all.charAt(pos);
                if (quoted) {
                    if (escaped) escaped = false;
                    else if (c == '\\') escaped = true;
                    else if (c == '"') quoted = false;
                } else if (c == '"') quoted = true;
                else if (c == '{') { if (depth++ == 0) start = pos; }
                else if (c == '}') { if (--depth == 0) emit(all.subSequence(start, pos + 1).toString()); }
                else if (c == ']' && depth == 0) closed = true;
            }
            return true;
        }

        private void emit(String json) {
            try {
                Item i = item(mapper.readTree(json), seq + 1);
                if (i != null && seq < 200) { seq++; onItem.accept(i); }
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) { /* 坏的一项跳过，不影响其他题 */ }
        }

        private Head head(String s) {
            try {
                JsonNode r = mapper.readTree(s + "\"items\":[]}");
                String photo = r.path("photo").asText("ok"), subject = r.path("subject").asText("");
                return new Head(Set.of("blurry", "not_homework").contains(photo) ? photo : "ok", SUBJECTS.contains(subject) ? subject : "其他", text(r, "title", 40),
                        Set.of(90, 180, 270).contains(r.path("rotate").asInt(0)) ? r.path("rotate").asInt() : 0, r.path("essay").asBoolean(false));
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                return new Head("ok", "其他", "", 0, false);
            }
        }
    }

    static Item item(JsonNode n, int seq) {
        String verdict = n.path("verdict").asText("");
        int[] box = box(n.path("box"));
        if (!VERDICTS.contains(verdict) || box == null) return null;
        String stem = text(n, "stem", 1000), student = text(n, "student", 1000), answer = text(n, "answer", 1000);
        if (student.isEmpty() && (verdict.equals("correct") || verdict.equals("wrong"))) verdict = "unsure";
        boolean essay = "essay".equals(n.path("kind").asText(""));
        if (essay && (!verdict.equals("wrong") || student.equals(answer))) return null; // 作文只收确定的错处
        if (essay) box = loosen(box);
        Boolean exact = essay || student.isEmpty() ? null : Arithmetic.check(stem, student);
        if (exact != null) {
            verdict = exact ? "correct" : "wrong";
            answer = String.valueOf(Arithmetic.value(stem));
        } else if (!essay && verdict.equals("correct") && Arithmetic.slip(student)) verdict = "unsure"; // 过程里有等式算不通：可能是读错字，交给复核再看
        if (verdict.equals("correct") && answer.isEmpty()) answer = student;
        if (verdict.equals("blank")) answer = ""; // 没写的题，答案不往下传
        return new Item(seq, text(n, "no", 40), stem, student, answer, verdict, box, text(n, "note", 500), essay ? "essay" : "");
    }

    /** 模型偶尔漏答几道：漏的再单独问一次。还漏的不在返回里，由调用方当成没核实。一道只留第一个回答。 */
    public List<Explain> explain(byte[] jpeg, int grade, String subject, Collection<Item> items, Long pageId, int timeoutSeconds, boolean careful) {
        Map<Integer, Item> left = new LinkedHashMap<>();
        for (Item i : items) left.put(i.seq(), i);
        List<Explain> out = new ArrayList<>();
        for (int turn = 0; turn < 2 && !left.isEmpty(); turn++) for (Explain e : ask(jpeg, grade, subject, left.values(), pageId, timeoutSeconds, careful)) {
            Item i = left.remove(e.seq());
            if (i != null) out.add(recount(i, e));
        }
        return out;
    }

    /** 纯算式再用程序核一遍复核的话：孩子写的、答案都以程序算的为准。答案说错了，照着它写的讲解也不能要。 */
    static Explain recount(Item i, Explain e) {
        var exact = i.kind().equals("essay") ? null : Arithmetic.value(i.stem());
        if (exact == null || e.verdict().equals("blank")) return e;
        Boolean right = Arithmetic.check(i.stem(), e.student());
        String v = Boolean.TRUE.equals(right) ? "correct" : Boolean.FALSE.equals(right) && e.verdict().equals("correct") ? "unsure" : e.verdict();
        boolean slip = Boolean.FALSE.equals(Arithmetic.check(i.stem(), e.answer())), flip = !v.equals(e.verdict());
        if (!slip && !flip) return e;
        return new Explain(e.seq(), e.student(), v, exact.toString(), e.errorType(), e.knowledge(), "", e.hint(), List.of());
    }

    private List<Explain> ask(byte[] jpeg, int grade, String subject, Collection<Item> items, Long pageId, int timeoutSeconds, boolean careful) {
        try {
            List<Map<String, Object>> in = new ArrayList<>();
            for (Item i : items) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("seq", i.seq());
                m.put("no", i.no());
                m.put("stem", i.stem());
                // 不告诉它初批读到了什么：带着答案去复核，只会跟着错
                m.put("box", i.box());
                in.add(m);
            }
            JsonNode r = ai.json("explain", !careful, Prompts.VERSION, Prompts.render("explain", Map.of("grade", Prompts.grade(grade),
                    "subject", subject, "items", mapper.writeValueAsString(in))), jpeg, pageId, timeoutSeconds, 12000);
            List<Explain> out = new ArrayList<>();
            for (JsonNode n : r.path("items")) {
                String v = n.path("verdict").asText("unsure");
                String et = n.path("errorType").asText("");
                out.add(new Explain(n.path("seq").asInt(-1), text(n, "student", 1000), VERDICTS.contains(v) ? v : "unsure", text(n, "answer", 1000),
                        ERROR_TYPES.contains(et) ? et : "", text(n, "knowledge", 30), text(n, "cause", 1000), text(n, "hint", 1000), list(n.path("steps"))));
            }
            return out;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new AiException("bad_input");
        }
    }

    /** 家长改过或补上的一处：结论听家长的，模型只负责读题和讲解。 */
    public Fixed fixed(byte[] jpeg, int grade, String subject, Item it, Long pageId, int timeoutSeconds) {
        try {
            boolean blank = it.verdict().equals("blank"), essay = it.kind().equals("essay");
            Map<String, Object> facts = new LinkedHashMap<>();
            facts.put("no", it.no());
            facts.put("stem", it.stem());
            facts.put("student", it.student());
            facts.put("answer", blank ? "" : it.answer());
            JsonNode r = ai.json("fixed", true, Prompts.VERSION, Prompts.render("fixed", Map.of("grade", Prompts.grade(grade), "subject", subject, "box", mapper.writeValueAsString(it.box()),
                    "verdict", blank ? "没写" : essay ? "写错了。这是作文里的一处错字或病句，student 只抄出错的那个词，answer 写改正后的，stem 写错误种类" : "写错了",
                    "facts", mapper.writeValueAsString(facts))), jpeg, pageId, timeoutSeconds, 8000);
            String et = r.path("errorType").asText("");
            return new Fixed(r.path("agree").asBoolean(true), text(r, "no", 40), text(r, "stem", 1000), box(r.path("box")),
                    new Explain(it.seq(), blank ? "" : text(r, "student", 1000), it.verdict(), blank ? "" : text(r, "answer", 1000), ERROR_TYPES.contains(et) ? et : "",
                            text(r, "knowledge", 30), blank ? "" : text(r, "cause", 1000), text(r, "hint", 1000), blank ? List.of() : list(r.path("steps"))));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new AiException("bad_input");
        }
    }

    /** 作文：核实每处错字病句，再写点评。没有错处也要点评。 */
    public Essay essay(byte[] jpeg, int grade, String subject, Collection<Item> items, Long pageId, boolean careful) {
        try {
            List<Map<String, Object>> in = new ArrayList<>();
            for (Item i : items) in.add(Map.of("seq", i.seq(), "kind", i.stem(), "student", i.student(), "answer", i.answer(), "box", i.box()));
            JsonNode r = ai.json("essay", !careful, Prompts.VERSION, Prompts.render("essay", Map.of("grade", Prompts.grade(grade), "subject", subject, "items", mapper.writeValueAsString(in))), jpeg, pageId, 120, 8000);
            List<EssayItem> out = new ArrayList<>();
            for (JsonNode n : r.path("items")) out.add(new EssayItem(n.path("seq").asInt(-1), n.path("ok").asBoolean(false), text(n, "knowledge", 30), text(n, "cause", 500)));
            List<Item> more = new ArrayList<>();
            for (JsonNode n : r.path("more")) {
                int[] b = box(n.path("box"));
                String wrong = text(n, "student", 200), right = text(n, "answer", 200);
                if (b != null && !wrong.isEmpty() && !right.isEmpty() && !wrong.equals(right) && more.size() < 20)
                    more.add(new Item(900 + more.size(), "作文", text(n, "kind", 20), wrong, right, "wrong", loosen(b), "", "essay"));
            }
            Map<String, Object> review = new LinkedHashMap<>();
            review.put("praise", list(r.path("praise")));
            review.put("improve", list(r.path("improve")));
            review.put("before", text(r, "before", 300));
            review.put("after", text(r, "after", 500));
            return new Essay(out, more, review);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new AiException("bad_input");
        }
    }

    /** 两次结论合并：一致就用；初批拿不准的听二次；互相矛盾一律「请看一眼」。 */
    public static String merge(String first, String second) {
        if (first.equals(second) || second.equals("unsure") && first.equals("blank")) return first;
        return first.equals("unsure") ? second : "unsure";
    }

    public Practice practice(int grade, String subject, String stem, String answer, String knowledge, List<String> used) {
        JsonNode r = ai.json("practice", true, Prompts.VERSION, Prompts.render("practice", Map.of("grade", Prompts.grade(grade), "subject", subject,
                "stem", stem, "answer", answer, "knowledge", knowledge, "used", used.isEmpty() ? "无" : String.join("；", used))), null, null, 60, 3000);
        String s = text(r, "stem", 1000), a = text(r, "answer", 1000);
        if (s.isEmpty() || a.isEmpty()) throw new AiException("bad_json");
        Boolean exact = Arithmetic.check(s, a);
        if (Boolean.FALSE.equals(exact)) {
            return new Practice(s, String.valueOf(Arithmetic.value(s)), List.of());
        }
        return new Practice(s, a, list(r.path("steps")));
    }

    /** 模型给单个字定位常差半格到一格：作文的圈左右放宽，别圈到隔壁那个对的字上 */
    private static int[] loosen(int[] b) {
        return new int[]{Math.max(0, b[0] - 18), b[1], Math.min(1000, b[2] + 18), b[3]};
    }

    private static int[] box(JsonNode n) {
        if (!n.isArray() || n.size() != 4) return null;
        int[] b = new int[4];
        for (int i = 0; i < 4; i++) {
            if (!n.get(i).isNumber()) return null;
            b[i] = Math.max(0, Math.min(1000, (int) Math.round(n.get(i).asDouble())));
        }
        return b[2] - b[0] >= 3 && b[3] - b[1] >= 3 ? b : null;
    }

    private static List<String> list(JsonNode n) {
        List<String> out = new ArrayList<>();
        for (JsonNode x : n) if (!x.asText("").isBlank() && out.size() < 8) out.add(clean(x.asText(), 400));
        return out;
    }

    private static String text(JsonNode n, String k, int max) { return clean(n.path(k).asText(""), max); }

    private static String clean(String s, int max) {
        String t = s.replace("null", "").replaceAll("[\\u0000-\\u0008\\u000b-\\u001f]", "").replace("**", "").replace("$", "").trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
