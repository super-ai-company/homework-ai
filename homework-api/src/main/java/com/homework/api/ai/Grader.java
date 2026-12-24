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

/** 批改：初批（整页）→ 程序重算 → 二次核对并讲解。只管判断，不碰数据库。 */
@Component
public class Grader {
    public static final Set<String> VERDICTS = Set.of("correct", "wrong", "blank", "unsure");
    private static final Set<String> SUBJECTS = Set.of("数学", "语文", "英语", "物理", "化学", "生物", "历史", "地理", "道法");
    private static final Set<String> ERROR_TYPES = Set.of("计算错误", "审题错误", "概念不清", "步骤遗漏", "书写格式", "没有作答");

    public record Item(int seq, String no, String stem, String student, String answer, String verdict, int[] box, String note) {}
    public record Head(String photo, String subject, String title) {}
    public record Explain(int seq, String student, String verdict, String answer, String errorType, String knowledge, String cause, String hint, List<String> steps) {}
    public record Practice(String stem, String answer, List<String> steps) {}

    private final AiClient ai;
    private final ObjectMapper mapper;

    public Grader(AiClient ai, ObjectMapper mapper) {
        this.ai = ai;
        this.mapper = mapper;
    }

    /** 整页初批。模型每写完一项就立刻回调，照片上的红笔可以一处一处落下。 */
    public void grade(byte[] jpeg, int grade, Long pageId, Consumer<Head> onHead, Consumer<Item> onItem) {
        ItemReader reader = new ItemReader(mapper, onHead, onItem);
        ai.stream("grade", Prompts.VERSION, Prompts.render("grade", Map.of("grade", Prompts.grade(grade))), jpeg, pageId, 170, 16000, reader::read);
        if (!reader.started()) throw new AiException("bad_json");
    }

    /** 从还没写完的 JSON 里取出已经完整的 items 元素。 */
    public static final class ItemReader {
        private final ObjectMapper mapper;
        private final Consumer<Head> onHead;
        private final Consumer<Item> onItem;
        private int pos = -1, start = -1, depth, seq;
        private boolean quoted, escaped, closed;

        public ItemReader(ObjectMapper mapper, Consumer<Head> onHead, Consumer<Item> onItem) {
            this.mapper = mapper;
            this.onHead = onHead;
            this.onItem = onItem;
        }

        public boolean started() { return pos >= 0; }

        public void read(CharSequence all) {
            if (pos < 0) {
                String s = all.toString();
                int k = s.indexOf("\"items\""), open = k < 0 ? -1 : s.indexOf('[', k);
                if (open < 0) return;
                pos = open + 1;
                onHead.accept(head(s.substring(Math.max(0, s.indexOf('{')), k)));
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
                return new Head(Set.of("blurry", "not_homework").contains(photo) ? photo : "ok", SUBJECTS.contains(subject) ? subject : "其他", text(r, "title", 40));
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                return new Head("ok", "其他", "");
            }
        }
    }

    static Item item(JsonNode n, int seq) {
        String verdict = n.path("verdict").asText("");
        int[] box = box(n.path("box"));
        if (!VERDICTS.contains(verdict) || box == null) return null;
        String stem = text(n, "stem", 1000), student = text(n, "student", 1000), answer = text(n, "answer", 1000);
        if (student.isEmpty() && (verdict.equals("correct") || verdict.equals("wrong"))) verdict = "unsure";
        Boolean exact = student.isEmpty() ? null : Arithmetic.check(stem, student);
        if (exact != null) {
            verdict = exact ? "correct" : "wrong";
            answer = String.valueOf(Arithmetic.value(stem));
        }
        if (verdict.equals("correct") && answer.isEmpty()) answer = student;
        return new Item(seq, text(n, "no", 40), stem, student, answer, verdict, box, text(n, "note", 500));
    }

    public List<Explain> explain(byte[] jpeg, int grade, String subject, Collection<Item> items, Long pageId, int timeoutSeconds) {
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
            JsonNode r = ai.json("explain", Prompts.VERSION, Prompts.render("explain", Map.of("grade", Prompts.grade(grade),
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

    /** 两次结论合并：一致就用；初批拿不准的听二次；互相矛盾一律「请看一眼」。 */
    public static String merge(String first, String second) {
        if (first.equals(second) || second.equals("unsure") && first.equals("blank")) return first;
        return first.equals("unsure") ? second : "unsure";
    }

    public Practice practice(int grade, String subject, String stem, String answer, String knowledge, List<String> used) {
        JsonNode r = ai.json("practice", Prompts.VERSION, Prompts.render("practice", Map.of("grade", Prompts.grade(grade), "subject", subject,
                "stem", stem, "answer", answer, "knowledge", knowledge, "used", used.isEmpty() ? "无" : String.join("；", used))), null, null, 60, 3000);
        String s = text(r, "stem", 1000), a = text(r, "answer", 1000);
        if (s.isEmpty() || a.isEmpty()) throw new AiException("bad_json");
        Boolean exact = Arithmetic.check(s, a);
        if (Boolean.FALSE.equals(exact)) {
            return new Practice(s, String.valueOf(Arithmetic.value(s)), List.of());
        }
        return new Practice(s, a, list(r.path("steps")));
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
