package com.homework.api.service;

import com.homework.api.common.Db;
import com.homework.api.config.AppProps;
import org.springframework.stereotype.Component;

import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 服务端的红笔：导出批改图时用。笔形和摆放规则与小程序 components/marks 一致（shared/check.py 会核对笔形）。 */
@Component
public class Pen {
    static final Color RED = new Color(0xD9281E), INK = new Color(0x1E2B3A), INK2 = new Color(0x51606F), LINE = new Color(0xCFE3D8);
    private static final Color BLUE = new Color(0x2F66AD), AMBER = new Color(0xC77400), MARKER = new Color(0xFFE36E);
    /** 荧光笔正片叠底，底下的字迹不会被冲淡；和小程序的 mix-blend-mode: multiply 一致 */
    private static final Composite MULTIPLY = (sm, dm, hints) -> new CompositeContext() {
        public void dispose() { }
        public void compose(Raster src, Raster in, WritableRaster out) {
            for (int y = 0, h = Math.min(src.getHeight(), in.getHeight()); y < h; y++) for (int x = 0, w = Math.min(src.getWidth(), in.getWidth()); x < w; x++) {
                int a = sm.getRGB(src.getDataElements(src.getMinX() + x, src.getMinY() + y, null)), b = dm.getRGB(in.getDataElements(in.getMinX() + x, in.getMinY() + y, null)), c = 0xFF;
                for (int k = 16; k >= 0; k -= 8) c = c << 8 | (a >> k & 0xFF) * (b >> k & 0xFF) / 0xFF;
                out.setDataElements(out.getMinX() + x, out.getMinY() + y, dm.getDataElements(c, null));
            }
        }
    };
    private static final Shape[] TICKS = {path("M7 31C12 34 18 41 22 49C29 32 41 15 56 5C44 19 32 36 24 56C23 58 20 58 19 56C16 48 11 39 7 31Z"),
            path("M6 28C12 32 17 38 21 47C30 29 42 17 57 9C45 21 31 37 23 55C22 57 19 57 18 55C15 46 11 36 6 28Z")};
    private static final Shape[] RINGS = {path("M120 8C60 2 10 20 8 50C6 84 70 96 120 92C170 88 196 68 192 44C188 16 130 4 84 14"),
            path("M70 10C130 0 194 18 193 48C192 82 130 97 80 92C32 87 4 70 7 44C11 18 66 6 128 12")};
    private final Font base;

    public Pen(AppProps props) {
        Font f = null;
        try {
            if (new File(props.fontPath).isFile()) f = Font.createFont(Font.TRUETYPE_FONT, new File(props.fontPath));
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(Pen.class).warn("字体读取失败，改用系统字体 {}", e.toString());
        }
        base = f != null ? f : new Font("Songti SC", Font.PLAIN, 12);
    }

    public Font font(float size) { return base.deriveFont(size); }

    static Graphics2D smooth(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        return g;
    }

    /** 把一页的判定画到照片上。W、H 是照片像素；items 需要 verdict、x0..y1（千分比），done 表示已订正：圈变淡、补一个勾。 */
    public void marks(Graphics2D g, List<Map<String, Object>> items, double W, double H) {
        double u = W / 750; // 与小程序同一套 rpx 尺寸
        double[][] b = items.stream().map(i -> new double[]{n(i, "x0") * W / 1000, n(i, "y0") * H / 1000, n(i, "x1") * W / 1000, n(i, "y1") * H / 1000}).toArray(double[][]::new);
        for (int k = 0; k < items.size(); k++) {
            String v = String.valueOf(items.get(k).get("verdict"));
            double x = b[k][0], y = b[k][1], w = b[k][2] - x, h = b[k][3] - y;
            if (v.equals("correct")) {
                double s = clamp(h * 1.25, 30 * u, 58 * u), l = clamp(x + w - s * .2, 0, W - s), t = clamp(y + h * .55 - s * .62, 0, H - s);
                if (hits(b, k, l, t, s)) { s = clamp(h * .7, 20 * u, 40 * u); l = x + w - s * .8; t = y + h - s * .8; }
                g.setColor(RED);
                g.fill(fit(TICKS[k % 2], l, t, s / 60, s / 60));
                continue;
            }
            boolean blank = v.equals("blank");
            double side = blank ? 2 * u : 10 * u + w * .05, pad = (blank ? 2 : 9) * u, rw = Math.max(w + side * 2, 46 * u), rh = Math.max(h + pad * 2, 38 * u);
            double l = x + w / 2 - rw / 2, t = y + h / 2 - rh / 2;
            boolean done = Db.b(items.get(k).get("done"));
            if (done) {
                double s = clamp(h * 1.1, 34 * u, 56 * u);
                tick(g, clamp(l + rw - s * .55, 0, W - s), clamp(t + rh - s * .62, 0, H - s), s);
                g.setComposite(AlphaComposite.SrcOver.derive(.4f));
            }
            if (blank) {
                g.setColor(BLUE);
                g.setStroke(new BasicStroke((float) (3 * u), BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 4, new float[]{(float) (10 * u), (float) (7 * u)}, 0));
                g.draw(new java.awt.geom.RoundRectangle2D.Double(l, t, rw, rh, 12 * u, 12 * u));
                g.setComposite(AlphaComposite.SrcOver);
                continue;
            }
            if (v.equals("wrong")) {
                Composite pen = g.getComposite();
                g.setComposite(MULTIPLY);
                g.setColor(thin(MARKER, done ? .22 : .55));
                g.fill(new java.awt.geom.RoundRectangle2D.Double(l + rw * .04, t + rh * .12, rw * .92, rh * .76, 40 * u, 40 * u));
                g.setComposite(pen);
            }
            g.setColor(v.equals("wrong") ? RED : AMBER);
            g.setStroke(new BasicStroke((float) (4 * u), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(fit(RINGS[k % 2], l, t, rw / 200, rh / 100));
            g.setComposite(AlphaComposite.SrcOver);
            if (v.equals("unsure")) {
                g.setFont(font((float) (30 * u)));
                g.drawString("?", (float) (l + rw + 2 * u), (float) (t + 22 * u));
            }
        }
    }

    public void tick(Graphics2D g, double x, double y, double size) {
        g.setColor(RED);
        g.fill(fit(TICKS[0], x, y, size / 60, size / 60));
    }

    private static boolean hits(double[][] all, int self, double l, double t, double s) {
        for (int j = 0; j < all.length; j++) if (j != self && l + s * .15 < all[j][2] && l + s > all[j][0] && t < all[j][3] && t + s > all[j][1]) return true;
        return false;
    }
    private static Shape fit(Shape s, double x, double y, double sx, double sy) {
        AffineTransform a = AffineTransform.getTranslateInstance(x, y);
        a.scale(sx, sy);
        return a.createTransformedShape(s);
    }
    /** 颜色兑白，a 是浓度 */
    private static Color thin(Color c, double a) { return new Color((int) (255 - (255 - c.getRed()) * a), (int) (255 - (255 - c.getGreen()) * a), (int) (255 - (255 - c.getBlue()) * a)); }
    private static double clamp(double v, double a, double b) { return Math.max(a, Math.min(b, v)); }
    private static double n(Map<String, Object> m, String k) { return ((Number) m.get(k)).doubleValue(); }

    /** 只认 M、C、Z 和绝对坐标，够用。 */
    static Shape path(String d) {
        Path2D p = new Path2D.Double();
        Matcher m = Pattern.compile("([MCZ])([^MCZ]*)").matcher(d);
        while (m.find()) {
            double[] v = m.group(2).isBlank() ? new double[0] : Pattern.compile("[ ,]+").splitAsStream(m.group(2).trim()).mapToDouble(Double::parseDouble).toArray();
            switch (m.group(1)) {
                case "M" -> p.moveTo(v[0], v[1]);
                case "C" -> { for (int i = 0; i < v.length; i += 6) p.curveTo(v[i], v[i + 1], v[i + 2], v[i + 3], v[i + 4], v[i + 5]); }
                default -> p.closePath();
            }
        }
        return p;
    }
}
