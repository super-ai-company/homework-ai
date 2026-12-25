package com.homework.api.ai;

import java.math.BigInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 纯算式用程序重算（精确分数运算）。只认得准的才给结论，认不准返回 null 交给模型。 */
public final class Arithmetic {
    private static final Pattern NUMBERING = Pattern.compile("^\\s*(?:[(（]\\d{1,2}[)）]|[①-⑳]|\\d{1,2}[、)）]|\\d{1,2}[.．]\\s+)\\s*");
    private static final Pattern EXPR = Pattern.compile("[\\d.+\\-*/() ]+");
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?(?:/\\d+)?");
    private static final String TERM = "\\(*\\s*\\d+(?:\\.\\d+)?\\s*\\)*", MORE = "(?:\\s*[+\\-*/]\\s*" + TERM + ")";
    // 等号左边最后一个完整算式；前面紧挨着字母、运算符、次方、根号的，说明没截全，不算
    private static final Pattern LEFT = Pattern.compile("(?:^|[^\\w.%²³√|+\\-*/()])\\s*(-?" + TERM + MORE + "+)\\s*$");
    // 等号右边第一个数或算式；后面紧跟单位以外的东西（余数、百分号、字母、带分数）的不算
    private static final Pattern RIGHT = Pattern.compile("^\\s*(-?" + TERM + MORE + "*)(?!\\s*(?:[…余+\\-*/]|\\d+/\\d))(?![\\w.%‰°²³])");

    private Arithmetic() {}

    /** @return TRUE 学生写对；FALSE 写错；null 不是能重算的算式 */
    public static Boolean check(String stem, String student) {
        Frac want = value(stem);
        if (want == null || student == null) return null;
        String s = normalize(student);
        if (s.startsWith("=")) s = s.substring(1).trim();
        if (!NUMBER.matcher(s).matches()) return null;
        Frac got = new Parser(s).parse();
        return got == null ? null : got.same(want);
    }

    public static Frac value(String stem) {
        if (stem == null) return null;
        String s = normalize(NUMBERING.matcher(stem).replaceFirst(""));
        s = s.replaceAll("=\\s*(?:\\(\\s*\\)|_+|\\?)?\\s*$", "").trim();
        if (!EXPR.matcher(s).matches() || !s.matches(".*\\d\\s*\\)*\\s*[+\\-*/].*\\d.*") || s.matches(".*\\d\\s+[\\d.].*")) return null;
        return new Parser(s).parse();
    }

    /** 解答过程里有没有算错的等式，如 "5×12=60 60-18=32"。字可能读错，所以只用来提醒复核，不直接判错。 */
    public static boolean slip(String work) {
        if (work == null) return false;
        String[] part = normalize(work).replaceAll("\\s+", " ").split("=", -1);
        for (int i = 0; i + 1 < part.length; i++) {
            Matcher l = LEFT.matcher(part[i]), r = RIGHT.matcher(part[i + 1]);
            if (!l.find() || !r.find()) continue;
            Frac a = new Parser(l.group(1)).parse(), b = new Parser(r.group(1)).parse();
            if (a != null && b != null && !a.same(b)) return true;
        }
        return false;
    }

    private static String normalize(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.trim().toCharArray()) {
            if (c >= '０' && c <= '９') c = (char) (c - '０' + '0');
            b.append(switch (c) {
                case '×', '✕', '＊', '·' -> '*';
                case '÷', '／' -> '/';
                case '－', '−', '–', '—' -> '-';
                case '＋' -> '+';
                case '＝' -> '=';
                case '（' -> '(';
                case '）' -> ')';
                case '．' -> '.';
                default -> c;
            });
        }
        return b.toString();
    }

    public record Frac(BigInteger n, BigInteger d) {
        static Frac of(BigInteger n, BigInteger d) {
            if (d.signum() == 0) throw new ArithmeticException("zero");
            BigInteger g = n.gcd(d);
            if (g.signum() == 0) g = BigInteger.ONE;
            if (d.signum() < 0) g = g.negate();
            return new Frac(n.divide(g), d.divide(g));
        }
        boolean same(Frac o) { return n.equals(o.n) && d.equals(o.d); }
        @Override public String toString() { return d.equals(BigInteger.ONE) ? n.toString() : n + "/" + d; }
    }

    private static final class Parser {
        private final String s;
        private int i;
        Parser(String s) { this.s = s.replace(" ", ""); }

        Frac parse() {
            try {
                Frac v = sum();
                return i == s.length() ? v : null;
            } catch (RuntimeException e) {
                return null;
            }
        }
        private Frac sum() {
            Frac a = product();
            while (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
                int sign = s.charAt(i++) == '+' ? 1 : -1;
                Frac b = product();
                a = Frac.of(a.n.multiply(b.d).add(b.n.multiply(a.d).multiply(BigInteger.valueOf(sign))), a.d.multiply(b.d));
            }
            return a;
        }
        private Frac product() {
            Frac a = atom();
            while (i < s.length() && (s.charAt(i) == '*' || s.charAt(i) == '/')) {
                boolean mul = s.charAt(i++) == '*';
                Frac b = atom();
                a = mul ? Frac.of(a.n.multiply(b.n), a.d.multiply(b.d)) : Frac.of(a.n.multiply(b.d), a.d.multiply(b.n));
            }
            return a;
        }
        private Frac atom() {
            if (s.charAt(i) == '-') { i++; Frac v = atom(); return Frac.of(v.n.negate(), v.d); }
            if (s.charAt(i) == '(') {
                i++;
                Frac v = sum();
                if (s.charAt(i++) != ')') throw new IllegalStateException();
                return v;
            }
            int st = i;
            while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) i++;
            var dec = new java.math.BigDecimal(s.substring(st, i));
            return dec.scale() <= 0 ? Frac.of(dec.toBigInteger(), BigInteger.ONE)
                    : Frac.of(dec.unscaledValue(), BigInteger.TEN.pow(dec.scale()));
        }
    }
}
