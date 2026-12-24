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
import java.util.UUID;

/**
 * 作业照片。入库前统一重新编码：转正、缩到长边 2200、去掉拍摄地点等附加信息。
 * 对外只发限时签名地址，拿到别人的编号也看不到图。
 */
@Component
public class Images {
    private static final Logger log = LoggerFactory.getLogger(Images.class);
    private static final int MAX_SIDE = 2200;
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

    public Saved save(byte[] raw) {
        try {
            BufferedImage img = Thumbnails.of(new ByteArrayInputStream(raw)).scale(checkSize(raw))
                    .imageType(BufferedImage.TYPE_INT_RGB).asBufferedImage();
            if (Math.min(img.getWidth(), img.getHeight()) < 200) throw ApiException.bad("IMAGE_TOO_SMALL", "照片太小了，看不清字，请重新拍一张");
            String key = LocalDate.now().toString().replace("-", "") + "/" + UUID.randomUUID().toString().replace("-", "") + ".jpg";
            Path p = path(key);
            Files.createDirectories(p.getParent());
            Path tmp = Files.createTempFile(p.getParent(), "up", ".tmp");
            Files.write(tmp, jpeg(img, 0.86));
            Files.move(tmp, p, StandardCopyOption.ATOMIC_MOVE);
            return new Saved(key, img.getWidth(), img.getHeight());
        } catch (IOException e) {
            throw ApiException.bad("IMAGE_INVALID", "这张照片打不开，请换一张 JPG 或 PNG");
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

    /** 错题截图：整行宽度，上下多留一点，把题干一起带上。坐标是千分比。 */
    public byte[] strip(String key, int y0, int y1) {
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(read(key)));
            int h = img.getHeight();
            int top = Math.max(0, stripTop(y0) * h / 1000), bottom = Math.min(h, stripBottom(y1) * h / 1000);
            BufferedImage cut = img.getSubimage(0, top, img.getWidth(), Math.max(1, bottom - top));
            return jpeg(cut.getWidth() > 1080 ? Thumbnails.of(cut).width(1080).asBufferedImage() : cut, 0.8);
        } catch (IOException e) {
            throw ApiException.notFound("照片已过期或不存在");
        }
    }
    public static int stripTop(int y0) { return Math.max(0, y0 - 55); }
    public static int stripBottom(int y1) { return Math.min(1000, y1 + 30); }

    public void delete(String key) {
        try {
            Files.deleteIfExists(path(key));
        } catch (IOException e) {
            log.warn("删除照片失败 {}", e.toString());
        }
    }

    /** 有效期对齐到整天，同一天内地址不变，小程序能用上图片缓存。 */
    public String url(String key) { return signed("p/" + key); }
    public String stripUrl(String key, int y0, int y1) { return signed("s/" + y0 + "-" + y1 + "/" + key); }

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

    private static byte[] jpeg(BufferedImage img, double q) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thumbnails.of(img).scale(1).outputFormat("jpg").outputQuality(q).toOutputStream(out);
        return out.toByteArray();
    }
}
