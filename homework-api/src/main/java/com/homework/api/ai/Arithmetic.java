package com.homework.api.ai;

import java.math.BigInteger;
import java.util.regex.Pattern;

/** 纯算式用程序重算（精确分数运算）。只认得准的才给结论，认不准返回 null 交给模型。 */
public final class Arithmetic {
    private static final Pattern NUMBERING = Pattern.compile("^\\s*(?:[(（]\\d{1,2}[)）]|[①-⑳]|\\d{1,2}[、)）]|\\d{1,2}[.．]\\s+)\\s*");
    private static final Pattern EXPR = Pattern.compile("[\\d.+\\-*/() ]+");
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?(?:/\\d+)?");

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
