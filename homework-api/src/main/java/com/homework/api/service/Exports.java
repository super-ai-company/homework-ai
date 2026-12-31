package com.homework.api.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.homework.api.common.ApiException;
import com.homework.api.common.Db;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 导出：批改图（发给老师）和错题重练卷（A4 PDF，打印用）。都带「AI 生成」标注。 */
@Service
public class Exports {
    private static final int W = 1240, H = 1754, M = 96; // A4，150dpi
    private static final int MAX_MISTAKES = 40;
    private final Db db;
    private final Images images;
    private final Pen pen;
    private final ObjectMapper mapper;

    public Exports(Db db, Images images, Pen pen, ObjectMapper mapper) {
        this.db = db;
        this.images = images;
        this.pen = pen;
        this.mapper = mapper;
    }

    public byte[] marked(long pageId) { return images.heavy(() -> drawMarked(pageId)); }
    public byte[] sheet(long childId, String subject) { return images.heavy(() -> drawSheet(childId, subject)); }

    private byte[] drawMarked(long pageId) {
        var p = db.must("作业页", "SELECT image_key,status FROM hw_page WHERE id=?", pageId);
        if (!"done".equals(p.get("status"))) throw ApiException.bad("NOT_READY", "还没批完，请稍等");
        var items = db.list("SELECT i.verdict,i.x0,i.y0,i.x1,i.y1," + Homeworks.DONE + " done FROM hw_item i LEFT JOIN hw_mistake k ON k.item_id=i.id WHERE i.page_id=? AND i.verdict<>'skip' ORDER BY i.seq", pageId);
        try {
            BufferedImage src = ImageIO.read(new ByteArrayInputStream(images.read(Db.s(p.get("imageKey")))));
            if (src == null) throw ApiException.notFound("照片已过期或不存在");
            int w = src.getWidth(), h = src.getHeight(), foot = Math.max(64, w * 72 / 1000);
            BufferedImage out = new BufferedImage(w, h + foot, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = Pen.smooth(out.createGraphics());
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, w, h + foot);
            g.drawImage(src, 0, 0, null);
            pen.marks(g, items, w, h);
            pen.tick(g, w * .03, h + foot * .16, foot * .66);
            g.setFont(pen.font(foot * .4f));
            g.setColor(Pen.INK);
            float base = h + foot * .64f;
            g.drawString("红勾勾", w * .03f + foot * .8f, base);
            g.setColor(Pen.INK2);
            long fixed = db.count("SELECT COUNT(*) FROM hw_item WHERE page_id=? AND user_fixed=1", pageId);
            String right = tally(items) + (fixed == 0 ? "AI 生成，仅供参考" : "AI 生成，家长改过 " + fixed + " 处");
            float room = w * .97f - (w * .03f + foot * 2.7f); // 左边留给「红勾勾」
            if (g.getFontMetrics().stringWidth(right) > room) g.setFont(pen.font(Math.max(8, foot * .4f * room / g.getFontMetrics().stringWidth(right))));
            g.drawString(right, w * .97f - g.getFontMetrics().stringWidth(right), base);
            g.dispose();
            return Images.jpeg(out, .88);
        } catch (IOException e) {
            throw ApiException.notFound("照片已过期或不存在");
        }
    }

    private static String tally(List<Map<String, Object>> items) {
        StringBuilder b = new StringBuilder();
        for (String[] k : new String[][]{{"correct", "对 "}, {"wrong", "错 "}, {"blank", "没写 "}}) {
            long n = items.stream().filter(i -> k[0].equals(i.get("verdict"))).count();
            if (n > 0) b.append(k[1]).append(n).append("　");
        }
        long done = items.stream().filter(i -> Db.b(i.get("done"))).count();
        if (done > 0) b.append("已订正 ").append(done).append("　");
        return b.toString();
    }

    // ------------------------------------------------------------ 错题重练卷

    private byte[] drawSheet(long childId, String subject) {
        var kid = db.must("孩子", "SELECT name FROM hw_child WHERE id=?", childId);
        var rows = db.list("SELECT k.subject,i.stem,i.student,i.answer,i.steps,i.knowledge,i.x0,i.y0,i.x1,i.y1,i.page_id,p.image_key FROM hw_mistake k JOIN hw_item i ON i.id=k.item_id JOIN hw_page p ON p.id=i.page_id "
                + "WHERE k.child_id=? AND k.mastered=0 AND i.kind='' AND (?='' OR k.subject=?) ORDER BY k.subject,k.id DESC LIMIT " + MAX_MISTAKES, childId, subject, subject);
        if (rows.isEmpty()) throw ApiException.bad("EMPTY", "没有要打印的错题");
        Paper paper = new Paper(Db.s(kid.get("name")) + "的错题重练", "共 " + rows.size() + " 题　" + LocalDate.now().getMonthValue() + "月" + LocalDate.now().getDayOfMonth() + "日　用时 ____ 分钟");
        int n = 0;
        for (var r : rows) question(paper, ++n, r);
        paper.next("答案", "先做完再对答案");
        n = 0;
        for (var r : rows) {
            String a = ++n + ". " + (Db.s(r.get("answer")).isEmpty() ? "先自己做，做完拍一张来批" : Db.s(r.get("answer"))), last = lastStep(r.get("steps"));
            paper.text(a, 30, Pen.INK, 0);
            if (!last.isEmpty() && !last.contains(Db.s(r.get("answer")))) paper.text(last, 25, Pen.INK2, 44);
            paper.y += 12;
        }
        return pdf(paper.done());
    }

    /** 这一页上孩子写过字的地方，印题目时都盖住，连带盖住截进来的别的题 */
    private List<int[]> written(Object page) {
        return db.list("SELECT x0,y0,x1,y1 FROM hw_item WHERE page_id=?", page).stream().map(i -> new int[]{Db.i(i.get("x0")), Db.i(i.get("y0")), Db.i(i.get("x1")), Db.i(i.get("y1"))}).toList();
    }

    private void question(Paper p, int no, Map<String, Object> r) {
        String stem = Db.s(r.get("stem"));
        // 要看图、看表格的题，文字说不清：附原题截图
        BufferedImage cut = null;
        // 连线、圈画的作答和题目叠在一起，盖不干净，印出来就露了答案：请孩子看原题
        boolean drawn = stem.matches("(?s).*(连一连|连线|圈一圈|圈出|画一画|画出|涂一涂|涂色).*");
        if (!drawn && (stem.isEmpty() || stem.matches("(?s).*(图|表格|下面|如下|填一填|圈|涂|画).*"))) try {
            Images.Strip s = new Images.Strip(0, Math.max(0, Db.i(r.get("y0")) - 70), 1000, Math.min(1000, Db.i(r.get("y1")) + 20));
            cut = ImageIO.read(new ByteArrayInputStream(images.cut(Db.s(r.get("imageKey")), s, written(r.get("pageId")))));
        } catch (IOException | ApiException e) { /* 照片过期就只印文字 */ }
        int pic = cut == null ? 0 : Math.min(420, cut.getHeight() * (W - 2 * M) / cut.getWidth());
        if (drawn) stem += "（这道要看图，请翻到原来的作业做）";
        int room = stem.length() <= 16 ? 90 : stem.length() <= 40 ? 170 : 260;
        p.need(p.height(no + ". " + stem, 34, 0) + 40 + pic + room);
        p.text(no + ". " + stem, 34, Pen.INK, 0);
        if (cut != null) {
            int w = cut.getWidth() * pic / cut.getHeight();
            p.g.drawImage(cut, M, p.y + 8, w, pic, null);
            p.y += pic + 20;
        }
        p.y += room;
        p.g.setColor(Pen.LINE);
        p.g.fillRect(M, p.y, W - 2 * M, 2);
        p.y += 36;
    }

    private String lastStep(Object steps) {
        try {
            List<?> l = steps == null ? List.of() : mapper.readValue(steps.toString(), List.class);
            return l.isEmpty() ? "" : String.valueOf(l.get(l.size() - 1));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return "";
        }
    }

    /** 一张张 A4 往下写，写满换页。 */
    private final class Paper {
        final List<byte[]> pages = new ArrayList<>(); // 写满一页就压成 JPEG，不把整叠位图留在内存里
        private BufferedImage now;
        Graphics2D g;
        int y;

        Paper(String title, String sub) { next(title, sub); }

        void next(String title, String sub) {
            if (g != null) finish();
            now = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
            g = Pen.smooth(now.createGraphics());
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, W, H);
            g.setColor(Pen.INK2);
            g.setFont(pen.font(22));
            g.drawString("红勾勾　题目和答案由 AI 整理，请家长核对", M, H - 50);
            g.drawString(String.valueOf(pages.size() + 1), W - M - 20, H - 50);
            y = M;
            if (title == null) return;
            g.setColor(Pen.INK);
            g.setFont(pen.font(50));
            g.drawString(title, M, y + 46);
            g.setColor(Pen.INK2);
            g.setFont(pen.font(26));
            g.drawString(sub, W - M - g.getFontMetrics().stringWidth(sub), y + 44);
            g.setColor(Pen.RED);
            g.fillRect(M, y + 72, W - 2 * M, 4);
            y += 116;
        }

        void need(int h) { if (y + h > H - 90) next(null, null); }

        int height(String s, int size, int indent) { return wrap(s, size, indent).size() * size * 8 / 5; }

        void text(String s, int size, Color c, int indent) {
            for (String line : wrap(s, size, indent)) {
                need(size * 8 / 5);
                g.setFont(pen.font(size));
                g.setColor(c);
                g.drawString(line, M + indent, y + size);
                y += size * 8 / 5;
            }
        }

        private List<String> wrap(String s, int size, int indent) {
            FontMetrics f = g.getFontMetrics(pen.font(size));
            List<String> out = new ArrayList<>();
            for (String para : s.split("\n")) {
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < para.length(); i++) {
                    char c = para.charAt(i);
                    // 标点不顶行首
                    if (f.stringWidth(b.toString() + c) > W - 2 * M - indent && "，。！？；：、）”》,.!?;:)".indexOf(c) < 0) {
                        int sp = c < 128 && c != ' ' ? b.lastIndexOf(" ") : -1; // 英文按词换行
                        String rest = sp > b.length() / 2 ? b.substring(sp + 1) : "";
                        out.add(rest.isEmpty() ? b.toString() : b.substring(0, sp));
                        b = new StringBuilder(rest);
                    }
                    b.append(c);
                }
                out.add(b.toString());
            }
            return out;
        }

        private void finish() {
            g.dispose();
            try {
                pages.add(Images.jpeg(now, .9));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        List<byte[]> done() { finish(); return pages; }
    }

    /** 每页一张 JPEG 拼成 PDF，不引第三方库。 */
    static byte[] pdf(List<byte[]> pages) {
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            List<Integer> at = new ArrayList<>();
            o.write("%PDF-1.4\n%\u00e2\u00e3\n".getBytes(StandardCharsets.ISO_8859_1));
            StringBuilder kids = new StringBuilder();
            for (int i = 0; i < pages.size(); i++) kids.append(3 + i * 3).append(" 0 R ");
            obj(o, at, "<</Type/Catalog/Pages 2 0 R>>", null);
            obj(o, at, "<</Type/Pages/Count " + pages.size() + "/Kids[" + kids + "]>>", null);
            for (int i = 0; i < pages.size(); i++) {
                int k = 3 + i * 3;
                obj(o, at, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Resources<</XObject<</I " + (k + 1) + " 0 R>>>>/Contents " + (k + 2) + " 0 R>>", null);
                byte[] jpg = pages.get(i);
                obj(o, at, "<</Type/XObject/Subtype/Image/Width " + W + "/Height " + H + "/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/DCTDecode/Length " + jpg.length + ">>", jpg);
                byte[] draw = "q 595 0 0 842 0 0 cm /I Do Q".getBytes(StandardCharsets.US_ASCII);
                obj(o, at, "<</Length " + draw.length + ">>", draw);
            }
            int xref = o.size();
            StringBuilder x = new StringBuilder("xref\n0 " + (at.size() + 1) + "\n0000000000 65535 f \n");
            for (int a : at) x.append(String.format("%010d 00000 n \n", a));
            o.write((x + "trailer<</Size " + (at.size() + 1) + "/Root 1 0 R>>\nstartxref\n" + xref + "\n%%EOF\n").getBytes(StandardCharsets.US_ASCII));
            return o.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void obj(ByteArrayOutputStream o, List<Integer> at, String dict, byte[] stream) throws IOException {
        at.add(o.size());
        o.write((at.size() + " 0 obj\n" + dict + "\n").getBytes(StandardCharsets.US_ASCII));
        if (stream != null) {
            o.write("stream\n".getBytes(StandardCharsets.US_ASCII));
            o.write(stream);
            o.write("\nendstream\n".getBytes(StandardCharsets.US_ASCII));
        }
        o.write("endobj\n".getBytes(StandardCharsets.US_ASCII));
    }
}
