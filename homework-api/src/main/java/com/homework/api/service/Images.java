package com.homework.api.service;

import com.homework.api.common.ApiException;
import com.homework.api.config.AppProps;
import net.coobird.thumbnailator.Thumbnails;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 作业照片。入库前统一重新编码：转正、缩到长边 2000、去掉拍摄地点等附加信息。
 * 对外只发限时签名地址，拿到别人的编号也看不到图。
 */
@Component
public class Images {
    private static final Logger log = LoggerFactory.getLogger(Images.class);
    /** 和评测卷子一样大。改大改小都要用手机原图大小的卷子重新评测 */
    private static final int MAX_SIDE = 2000;
    private static final long MAX_PIXELS = 60_000_000L;
    public record Saved(String key, int width, int height) {}

    private final Path root;
    private final byte[] secret;

    public Images(AppProps props) throws IOException {
        root = Path.of(props.dataDir, "images").toAbsolutePath().normalize();
        Files.createDirectories(root);
        String s = props.fileSecret;
        if (s == null || s.length() < 32) {
            byte[] b = new byte[32];
            new SecureRandom().nextBytes(b);
            secret = b;
            log.warn("未配置 HOMEWORK_FILE_SECRET，本次启动用随机签名密钥");
        } else secret = s.getBytes(StandardCharsets.UTF_8);
    }

    /** 解码大图很吃内存：同时最多两件，其余排队，免得几张大图一起来把服务撑爆。 */
    private final Semaphore heavy = new Semaphore(2, true);

    <T> T heavy(java.util.function.Supplier<T> job) {
        try {
            if (!heavy.tryAcquire(40, TimeUnit.SECONDS)) throw new ApiException(503, "BUSY", "现在人有点多，请稍后再试");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(503, "BUSY", "现在人有点多，请稍后再试");
        }
        try {
            return job.get();
        } finally {
            heavy.release();
        }
    }

    public Saved save(byte[] raw) { return heavy(() -> decode(raw)); }

    private Saved decode(byte[] raw) {
        try {
            BufferedImage img = Thumbnails.of(new ByteArrayInputStream(raw)).scale(checkSize(raw))
                    .imageType(BufferedImage.TYPE_INT_RGB).asBufferedImage();
            if (Math.min(img.getWidth(), img.getHeight()) < 200) throw ApiException.bad("IMAGE_TOO_SMALL", "照片太小了，看不清字，请重新拍一张");
            return store(img);
        } catch (IOException e) {
            throw ApiException.bad("IMAGE_INVALID", "这张照片打不开，请换一张 JPG 或 PNG");
        }
    }

    private Saved store(BufferedImage img) throws IOException {
        String key = LocalDate.now().toString().replace("-", "") + "/" + UUID.randomUUID().toString().replace("-", "") + ".jpg";
        Path p = path(key);
        Files.createDirectories(p.getParent());
        Path tmp = Files.createTempFile(p.getParent(), "up", ".tmp");
        Files.write(tmp, jpeg(img, 0.86));
        Files.move(tmp, p, StandardCopyOption.ATOMIC_MOVE);
        return new Saved(key, img.getWidth(), img.getHeight());
    }

    /** 顺时针转 90/180/270 度，存成新文件。 */
    public Saved rotate(String key, int degrees) { return heavy(() -> turn(key, degrees)); }

    private Saved turn(String key, int degrees) {
        try {
            return store(Thumbnails.of(new ByteArrayInputStream(read(key))).scale(1).rotate(degrees).imageType(BufferedImage.TYPE_INT_RGB).asBufferedImage());
        } catch (IOException e) {
            throw ApiException.notFound("照片已过期或不存在");
        }
    }

    /** 先读尺寸：挡住超大图，并算出缩放比例（只缩不放）。 */
    private static double checkSize(byte[] raw) {
        try (var in = ImageIO.createImageInputStream(new ByteArrayInputStream(raw))) {
            var it = ImageIO.getImageReaders(in);
            if (!it.hasNext()) throw ApiException.bad("IMAGE_INVALID", "这张照片打不开，请换一张 JPG 或 PNG");
            ImageReader r = it.next();
            try {
                r.setInput(in, true, true);
                int w = r.getWidth(0), h = r.getHeight(0);
                if ((long) w * h > MAX_PIXELS) throw ApiException.bad("IMAGE_TOO_LARGE", "照片尺寸太大，请直接用微信拍照");
                return Math.min(1.0, (double) MAX_SIDE / Math.max(w, h));
            } finally {
                r.dispose();
            }
        } catch (IOException e) {
            throw ApiException.bad("IMAGE_INVALID", "这张照片打不开，请换一张 JPG 或 PNG");
        }
    }

    public byte[] read(String key) {
        try {
            return Files.readAllBytes(path(key));
        } catch (IOException e) {
            throw ApiException.notFound("照片已过期或不存在");
        }
    }

    /** 错题截图的范围（千分比）。短算式只截左边题目加答案，字更大；长题截整行，把题干带上。 */
    public record Strip(int x0, int y0, int x1, int y1) {
        public static Strip of(String stem, int x0, int y0, int x1, int y1) {
            int top = Math.max(0, y0 - 48), bottom = Math.min(1000, y1 + 40);
            if (stem.length() > 24 || x1 - x0 > 300) return new Strip(0, top, 1000, bottom);
            int right = Math.min(1000, Math.max(620, x1 + 90));
            return new Strip(right - 620, top, right, bottom);
        }
        /** 截成固定宽高比：不够高就多带上面的题干，太高就以作答处为主。给首页那张纸用，版面不跳。 */
        public static Strip fit(String stem, int x0, int y0, int x1, int y1, int pageW, int pageH, double ratio) {
            Strip s = of(stem, x0, y0, x1, y1);
            int left = s.x0, w = s.x1 - s.x0, h = (int) Math.round(ratio * w * pageW / pageH);
            if (y1 - y0 + 20 > h) { left = 0; w = 1000; h = (int) Math.round(ratio * 1000 * pageW / pageH); }
            h = Math.max(20, Math.min(1000, h));
            int top = (y0 + y1) / 2 - h * 6 / 10; // 上面多留一点给题干
            if (top + h < y1 + 10) top = Math.min(y1 + 10 - h, y0 - 10); // 作答很高时先保证作答处露全
            top = Math.max(0, Math.min(1000 - h, top));
            return new Strip(left, top, left + w, top + h);
        }
        /** 作答位置在截图里的千分比坐标 */
        public List<Integer> locate(int ax0, int ay0, int ax1, int ay1) {
            int w = x1 - x0, h = y1 - y0;
            return List.of((ax0 - x0) * 1000 / w, (ay0 - y0) * 1000 / h, (ax1 - x0) * 1000 / w, (ay1 - y0) * 1000 / h);
        }
        public double ratio(int pageW, int pageH) { return (double) (y1 - y0) * pageH / ((double) (x1 - x0) * pageW); }
    }

    public byte[] strip(String key, Strip r) {
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(read(key)));
            if (img == null) throw ApiException.notFound("照片已过期或不存在");
            int w = img.getWidth(), h = img.getHeight(), x = r.x0 * w / 1000, y = r.y0 * h / 1000;
            BufferedImage cut = img.getSubimage(x, y, Math.max(1, r.x1 * w / 1000 - x), Math.max(1, r.y1 * h / 1000 - y));
            return jpeg(cut.getWidth() > 1080 ? Thumbnails.of(cut).width(1080).asBufferedImage() : cut, 0.82);
        } catch (IOException e) {
            throw ApiException.notFound("照片已过期或不存在");
        }
    }

    /** 列表用的小图。 */
    public byte[] thumb(String key) {
        try {
            return jpeg(Thumbnails.of(new ByteArrayInputStream(read(key))).width(240).asBufferedImage(), 0.8);
        } catch (IOException e) {
            throw ApiException.notFound("照片已过期或不存在");
        }
    }

    public void delete(String key) {
        try {
            Files.deleteIfExists(path(key));
        } catch (IOException e) {
            log.warn("删除照片失败 {}", e.toString());
        }
    }

    /** 有效期对齐到整天，同一天内地址不变，小程序能用上图片缓存。 */
    public String url(String key) { return signed("p/" + key); }
    public String thumbUrl(String key) { return signed("t/" + key); }
    public String exportUrl(String name) { return signed(name); }
    public String stripUrl(String key, Strip r) { return signed("s/" + r.x0 + "-" + r.y0 + "-" + r.x1 + "-" + r.y1 + "/" + key); }

    /** 给一行题目数据补上截图地址、比例和作答位置；需要 stem、x0..y1、imageKey、width、height。 */
    public void putStrip(Map<String, Object> r) { putStrip(r, 0); }

    /** ratio 大于 0 时截成固定宽高比。 */
    public void putStrip(Map<String, Object> r, double ratio) {
        int x0 = n(r, "x0"), y0 = n(r, "y0"), x1 = n(r, "x1"), y1 = n(r, "y1");
        String stem = String.valueOf(r.get("stem"));
        Strip s = ratio > 0 ? Strip.fit(stem, x0, y0, x1, y1, n(r, "width"), n(r, "height"), ratio) : Strip.of(stem, x0, y0, x1, y1);
        r.put("strip", stripUrl(String.valueOf(r.remove("imageKey")), s));
        r.put("stripRatio", s.ratio(n(r, "width"), n(r, "height")));
        r.put("stripBox", s.locate(x0, y0, x1, y1));
        for (String k : List.of("width", "height", "x0", "y0", "x1", "y1")) r.remove(k);
    }
    private static int n(Map<String, Object> r, String k) { return ((Number) r.get(k)).intValue(); }

    private String signed(String name) {
        long exp = (System.currentTimeMillis() / 86_400_000L + 2) * 86_400L;
        return "/api/files/" + name + "?e=" + exp + "&s=" + sign(name, exp);
    }

    public void verify(String name, long exp, String sig) {
        if (exp * 1000 < System.currentTimeMillis() || sig == null
                || !MessageDigest.isEqual(sign(name, exp).getBytes(StandardCharsets.US_ASCII), sig.getBytes(StandardCharsets.US_ASCII)))
            throw ApiException.forbidden("图片地址已失效");
    }

    private String sign(String name, long exp) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(secret, "HmacSHA256"));
            return HexFormat.of().formatHex(m.doFinal((name + "|" + exp).getBytes(StandardCharsets.UTF_8)), 0, 16);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private Path path(String key) {
        if (!key.matches("\\d{8}/[0-9a-f]{32}\\.jpg")) throw ApiException.notFound("照片不存在");
        return root.resolve(key);
    }

    static byte[] jpeg(BufferedImage img, double q) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thumbnails.of(img).scale(1).outputFormat("jpg").outputQuality(q).toOutputStream(out);
        return out.toByteArray();
    }
}
