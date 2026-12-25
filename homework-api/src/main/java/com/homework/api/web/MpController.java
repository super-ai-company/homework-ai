package com.homework.api.web;

import com.homework.api.common.ApiException;
import com.homework.api.common.ApiResponse;
import com.homework.api.common.RateLimiter;
import com.homework.api.common.TraceFilter;
import com.homework.api.config.AppProps;
import com.homework.api.service.Exports;
import com.homework.api.service.Homeworks;
import com.homework.api.service.Images;
import com.homework.api.service.MpAuth;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class MpController {
    record Login(String code, String devId) {}
    record Child(String name, int grade) {}
    record Create(long childId) {}
    record Fix(String verdict, String student, String answer) {}
    record Extra(int x, int y, String verdict, String student, String answer) {}
    record Master(boolean mastered) {}
    record Done(boolean done) {}
    record Right(boolean right) {}
    record Feedback(String content) {}

    private final MpAuth auth;
    private final Homeworks hw;
    private final Images images;
    private final Exports exports;
    private final AppProps props;
    private final RateLimiter limiter;

    public MpController(MpAuth auth, Homeworks hw, Images images, Exports exports, AppProps props, RateLimiter limiter) {
        this.auth = auth;
        this.hw = hw;
        this.images = images;
        this.exports = exports;
        this.props = props;
        this.limiter = limiter;
    }

    private static ApiResponse<Map<String, Object>> done() { return ApiResponse.ok(Map.of()); }

    @PostMapping("/mp/auth/login")
    ApiResponse<?> login(@RequestBody Login b, HttpServletRequest req) {
        String key = "mplogin:" + TraceFilter.clientIp(req);
        if (limiter.blocked(key, 60, Duration.ofMinutes(1))) throw new ApiException(429, "TOO_MANY", "操作太快了，请稍等一下");
        limiter.fail(key, Duration.ofMinutes(1));
        return ApiResponse.ok(auth.login(b.code(), b.devId()));
    }

    @GetMapping("/mp/config")
    ApiResponse<?> config() { return ApiResponse.ok(Map.of("maxPages", Homeworks.MAX_PAGES, "keepDays", props.imageKeepDays, "provider", props.providerName)); }

    @GetMapping("/mp/me") ApiResponse<?> me(@RequestAttribute(MpAuth.ATTR) long uid) { return ApiResponse.ok(hw.me(uid)); }
    @GetMapping("/mp/home")
    ApiResponse<?> home(@RequestAttribute(MpAuth.ATTR) long uid, @RequestParam(defaultValue = "0") long childId, @RequestParam(defaultValue = "20") int limit, @RequestParam(defaultValue = "0") int skip) {
        return ApiResponse.ok(hw.home(uid, childId, limit, skip));
    }
    @GetMapping("/mp/mistakes/pick") ApiResponse<?> pick(@RequestAttribute(MpAuth.ATTR) long uid, @RequestParam long childId, @RequestParam(defaultValue = "0") int skip) { return ApiResponse.ok(hw.pick(uid, childId, skip)); }
    @DeleteMapping("/mp/me") ApiResponse<?> deleteMe(@RequestAttribute(MpAuth.ATTR) long uid) { hw.deleteAccount(uid); return done(); }

    @PostMapping("/mp/children") ApiResponse<?> addChild(@RequestAttribute(MpAuth.ATTR) long uid, @RequestBody Child b) { return ApiResponse.ok(hw.saveChild(uid, null, b.name(), b.grade())); }
    @PutMapping("/mp/children/{id}") ApiResponse<?> editChild(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id, @RequestBody Child b) { return ApiResponse.ok(hw.saveChild(uid, id, b.name(), b.grade())); }
    @DeleteMapping("/mp/children/{id}") ApiResponse<?> delChild(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id) { hw.deleteChild(uid, id); return done(); }

    @PostMapping("/mp/homeworks") ApiResponse<?> create(@RequestAttribute(MpAuth.ATTR) long uid, @RequestBody Create b) { return ApiResponse.ok(hw.create(uid, b.childId())); }
    @GetMapping("/mp/homeworks") ApiResponse<?> list(@RequestAttribute(MpAuth.ATTR) long uid, @RequestParam long childId, @RequestParam(defaultValue = "0") long before, @RequestParam(defaultValue = "20") int limit) { return ApiResponse.ok(hw.list(uid, childId, before, limit)); }
    @GetMapping("/mp/homeworks/{id}") ApiResponse<?> get(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id) { return ApiResponse.ok(hw.get(uid, id)); }
    @DeleteMapping("/mp/homeworks/{id}") ApiResponse<?> delete(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id) { hw.delete(uid, id); return done(); }

    @PostMapping("/mp/homeworks/{id}/pages")
    ApiResponse<?> page(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id, @RequestParam int pageNo, @RequestParam MultipartFile file) throws java.io.IOException {
        return ApiResponse.ok(hw.addPage(uid, id, pageNo, file.getBytes()));
    }
    @PostMapping("/mp/homeworks/{id}/submit") ApiResponse<?> submit(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id) { hw.submit(uid, id); return done(); }
    @PostMapping("/mp/pages/{id}/retry") ApiResponse<?> retry(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id) { hw.retry(uid, id); return done(); }

    @PostMapping("/mp/pages/{id}/items") ApiResponse<?> add(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id, @RequestBody Extra b) { return ApiResponse.ok(hw.written(uid, hw.add(uid, id, b.x(), b.y(), b.verdict(), b.student(), b.answer()))); }
    @GetMapping("/mp/pages/{id}/export") ApiResponse<?> exportPage(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id) { return ApiResponse.ok(hw.exportPage(uid, id)); }
    @GetMapping("/mp/mistakes/export") ApiResponse<?> exportSheet(@RequestAttribute(MpAuth.ATTR) long uid, @RequestParam long childId, @RequestParam(defaultValue = "") String subject) { return ApiResponse.ok(hw.exportSheet(uid, childId, subject)); }

    @GetMapping("/mp/items/{id}") ApiResponse<?> item(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id) { return ApiResponse.ok(hw.item(uid, id)); }
    @PutMapping("/mp/items/{id}/verdict") ApiResponse<?> fix(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id, @RequestBody Fix b) { return ApiResponse.ok(hw.fix(uid, id, b.verdict(), b.student(), b.answer()) ? hw.written(uid, id) : Map.of("id", id, "verdict", "skip")); }
    @PostMapping("/mp/items/{id}/explain") ApiResponse<?> explain(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id) { return ApiResponse.ok(hw.explain(uid, id)); }
    @PostMapping("/mp/items/{id}/practice") ApiResponse<?> practice(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id) { return ApiResponse.ok(hw.practice(uid, id)); }

    @PutMapping("/mp/items/{id}/done") ApiResponse<?> settle(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id, @RequestBody Done b) { hw.settle(uid, id, b.done()); return done(); }
    @PutMapping("/mp/practices/{id}") ApiResponse<?> practiced(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id, @RequestBody Right b) { return ApiResponse.ok(hw.practiced(uid, id, b.right())); }

    @GetMapping("/mp/mistakes")
    ApiResponse<?> mistakes(@RequestAttribute(MpAuth.ATTR) long uid, @RequestParam long childId, @RequestParam(required = false) String subject,
                            @RequestParam(required = false) String knowledge, @RequestParam(defaultValue = "false") boolean mastered, @RequestParam(defaultValue = "0") long before, @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(hw.mistakes(uid, childId, subject, knowledge, mastered, before, limit));
    }
    @PutMapping("/mp/mistakes/{id}") ApiResponse<?> master(@RequestAttribute(MpAuth.ATTR) long uid, @PathVariable long id, @RequestBody Master b) { hw.master(uid, id, b.mastered()); return done(); }
    @PostMapping("/mp/feedback") ApiResponse<?> feedback(@RequestAttribute(MpAuth.ATTR) long uid, @RequestBody Feedback b) { hw.feedback(uid, b.content()); return done(); }

    // 图片：不带登录头（小程序 image 组件发不了），靠限时签名
    @GetMapping("/files/p/{day}/{name}")
    ResponseEntity<byte[]> photo(@PathVariable String day, @PathVariable String name, @RequestParam long e, @RequestParam String s) {
        String key = day + "/" + name;
        images.verify("p/" + key, e, s);
        return jpeg(images.read(key));
    }
    @GetMapping("/files/t/{day}/{name}")
    ResponseEntity<byte[]> thumb(@PathVariable String day, @PathVariable String name, @RequestParam long e, @RequestParam String s) {
        images.verify("t/" + day + "/" + name, e, s);
        return jpeg(images.thumb(day + "/" + name));
    }
    // 导出的内容会随改判变化，不缓存
    @GetMapping("/files/m/{page:\\d+}.jpg")
    ResponseEntity<byte[]> marked(@PathVariable long page, @RequestParam long e, @RequestParam String s) {
        images.verify("m/" + page + ".jpg", e, s);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore()).body(exports.marked(page));
    }
    @GetMapping("/files/w/{child:\\d+}-{subject:\\d+}.pdf")
    ResponseEntity<byte[]> sheet(@PathVariable long child, @PathVariable int subject, @RequestParam long e, @RequestParam String s) {
        images.verify("w/" + child + "-" + subject + ".pdf", e, s);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore()).body(exports.sheet(child, Homeworks.printSubject(subject)));
    }
    @GetMapping("/files/s/{area:\\d+-\\d+-\\d+-\\d+}/{day}/{name}")
    ResponseEntity<byte[]> strip(@PathVariable String area, @PathVariable String day, @PathVariable String name, @RequestParam long e, @RequestParam String s) {
        String key = day + "/" + name;
        images.verify("s/" + area + "/" + key, e, s);
        String[] a = area.split("-");
        return jpeg(images.strip(key, new Images.Strip(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]))));
    }
    private static ResponseEntity<byte[]> jpeg(byte[] b) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePrivate()).body(b);
    }
}
