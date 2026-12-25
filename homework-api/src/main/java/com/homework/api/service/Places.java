package com.homework.api.service;

import com.homework.api.ai.Grader;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 两次读出来的，是不是照片上同一处。坐标都是千分比 [x0,y0,x1,y1]。 */
final class Places {
    private Places() {}

    /** 两个框指的是不是同一处：重叠过半。 */
    static boolean same(int[] a, int[] b) { return overlap(a, b) > .5; }

    /** 重叠的部分占小的那个框的几成 */
    static double overlap(int[] a, int[] b) {
        int w = Math.min(a[2], b[2]) - Math.max(a[0], b[0]), h = Math.min(a[3], b[3]) - Math.max(a[1], b[1]);
        return w <= 0 || h <= 0 ? 0 : (double) w * h / Math.min((a[2] - a[0]) * (a[3] - a[1]), (b[2] - b[0]) * (b[3] - b[1]));
    }

    /** 圈偏了：位置对不上；或者明明是同样的字，一个框比另一个大得多。一大一小、字也不同的是分法不同，不算偏 */
    static boolean off(Grader.Item a, Grader.Item b) {
        int[] p = a.box(), q = b.box();
        double o = overlap(p, q), s = (p[2] - p[0]) * (p[3] - p[1]), t = (q[2] - q[0]) * (q[3] - q[1]), both = o * Math.min(s, t);
        return o < .5 || both / (s + t - both) < .5 && same(a.student(), b.student());
    }

    static boolean close(int[] a, int[] b, int dx, int dy) {
        return Math.max(a[0], b[0]) - Math.min(a[2], b[2]) < dx && Math.max(a[1], b[1]) - Math.min(a[3], b[3]) < dy;
    }

    /** 上下两半合起来。中间重叠带里两半都读到的只留一份：其中一半的框可能是歪的，所以也看题目和字；一处对一处，相邻两格写得一样也不会并掉 */
    static List<Grader.Item> join(List<Grader.Item> up, List<Grader.Item> low) {
        List<Grader.Item> out = new ArrayList<>();
        for (var i : up) if (out.stream().noneMatch(o -> same(o.box(), i.box()))) out.add(i);
        var twice = pair(low, out);
        for (int k = 0; k < low.size(); k++) {
            var i = low.get(k);
            int y = (i.box()[1] + i.box()[3]) / 2;
            if (!(twice.containsKey(k) && y < 560) && out.stream().noneMatch(o -> same(o.box(), i.box()))) out.add(i);
        }
        return out;
    }

    /** 有多像：先看位置，圈偏了的再看题目和字。0 = 不是同一处 */
    private static double alike(Grader.Item a, Grader.Item b) {
        double o = overlap(a.box(), b.box());
        boolean stem = same(a.stem(), b.stem()), hand = same(a.student(), b.student());
        if (o > .5) return o + (stem ? .5 : 0) + (hand ? .3 : 0);
        return (stem || hand && same(a.no(), b.no())) && close(a.box(), b.box(), 60, 25) ? .3 + o / 2 + (hand ? .1 : 0) : 0;
    }
    private static boolean same(String a, String b) {
        String x = plain(a), y = plain(b);
        return !x.isEmpty() && x.equals(y);
    }
    private static String plain(String s) { return s.replaceAll("[\\s\\p{Punct}，。、；：？！（）＝＿“”‘’]", ""); }

    /** 两遍的结果怎么对上：一处只对一处，像的先配。返回 a 的下标 → b 的下标。 */
    static Map<Integer, Integer> pair(List<Grader.Item> a, List<Grader.Item> b) {
        record Hit(int i, int j, double like) {}
        List<Hit> hits = new ArrayList<>();
        for (int i = 0; i < a.size(); i++) for (int j = 0; j < b.size(); j++) {
            double like = alike(a.get(i), b.get(j));
            if (like > 0) hits.add(new Hit(i, j, like));
        }
        hits.sort((x, y) -> Double.compare(y.like(), x.like()));
        Map<Integer, Integer> out = new HashMap<>();
        for (Hit h : hits) if (!out.containsKey(h.i()) && !out.containsValue(h.j())) out.put(h.i(), h.j());
        return out;
    }

    /**
     * 模型偶尔会把整半页的坐标按错的比例报出来（实测见过横向整体缩成六成）。大多数都和第一遍对不上时，说明是整体歪了，
     * 按对得上题目的那几处把比例算出来，整半页一起校正。只有个别对不上的不动，那是第一遍圈偏了。
     */
    static List<Grader.Item> calibrate(List<Grader.Item> half, List<Grader.Item> first) {
        var pairs = pair(half, first);
        long off = pairs.entrySet().stream().filter(e -> overlap(half.get(e.getKey()).box(), first.get(e.getValue()).box()) < .5).count();
        if (pairs.size() < 2 || off * 2 < pairs.size()) return half;
        double[] x = fit(half, first, pairs, 0), y = fit(half, first, pairs, 1);
        if (x == null || y == null) return half;
        return half.stream().map(i -> {
            int[] b = {at(x, i.box()[0]), at(y, i.box()[1]), at(x, i.box()[2]), at(y, i.box()[3])};
            return b[2] - b[0] < 3 || b[3] - b[1] < 3 ? i : new Grader.Item(i.seq(), i.no(), i.stem(), i.student(), i.answer(), i.verdict(), b, i.note(), i.kind());
        }).toList();
    }
    private static int at(double[] line, int v) { return (int) Math.round(Math.max(0, Math.min(1000, line[0] * v + line[1]))); }
    /** 最小二乘：把 half 的坐标换算到 first；k = 0 横向，1 纵向 */
    private static double[] fit(List<Grader.Item> half, List<Grader.Item> first, Map<Integer, Integer> pairs, int k) {
        double n = 0, sx = 0, sy = 0, xx = 0, xy = 0;
        for (var e : pairs.entrySet()) for (int side : new int[]{k, k + 2}) {
            double u = half.get(e.getKey()).box()[side], v = first.get(e.getValue()).box()[side];
            n++; sx += u; sy += v; xx += u * u; xy += u * v;
        }
        double d = n * xx - sx * sx, a = d < 1 ? 0 : (n * xy - sx * sy) / d;
        return a < .3 || a > 3 ? null : new double[]{a, (sy - a * sx) / n};
    }
}
