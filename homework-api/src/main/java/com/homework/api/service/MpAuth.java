package com.homework.api.service;

import com.homework.api.common.ApiException;
import com.homework.api.common.Db;
import com.homework.api.config.AppProps;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;

/** 小程序登录态：随机 token 只给客户端，库里存摘要，60 天有效。 */
@Component
public class MpAuth implements HandlerInterceptor {
    public static final String ATTR = "mpUserId";
    private static final int DAYS = 60;
    /** 试用账号的登录标识都以它开头 */
    static final String TRIAL = "dev:";
    private final Db db;
    private final AppProps props;
    private final WechatIdentity wechat;
    private final Images images;
    private final SecureRandom rnd = new SecureRandom();

    public MpAuth(Db db, AppProps props, WechatIdentity wechat, Images images) {
        this.db = db;
        this.props = props;
        this.wechat = wechat;
        this.images = images;
    }

    public Map<String, Object> login(String code, String devId) {
        final String openId;
        if (props.wechatConfigured()) openId = wechat.openId(code);
        else if (trial(devId)) openId = TRIAL + devId.substring(props.wechatTrialKey.length() + 1);
        else throw new ApiException(503, "WECHAT_UNAVAILABLE", "微信登录服务暂不可用");
        db.update("INSERT INTO hw_user(open_id) VALUES (?) ON DUPLICATE KEY UPDATE last_seen_at=NOW()", openId);
        long uid = Db.num(db.must("用户", "SELECT id FROM hw_user WHERE open_id=?", openId).get("id"));
        // 今天注销过又回来的，用量接着算
        db.tx(() -> {
            String who = images.digest(openId), day = LocalDate.now().toString();
            if (db.update("INSERT IGNORE INTO hw_usage(user_id,day,pages,extras,uploads) SELECT ?,day,pages,extras,uploads FROM hw_usage_left WHERE who=? AND day=?", uid, who, day) == 1)
                db.update("DELETE FROM hw_usage_left WHERE who=? AND day=?", who, day);
            return null;
        });
        byte[] b = new byte[32];
        rnd.nextBytes(b);
        String token = HexFormat.of().formatHex(b);
        db.update("INSERT INTO hw_session(token_hash,user_id,expires_at) VALUES (?,?,?)", hash(token), uid, LocalDateTime.now().plusDays(DAYS));
        return Map.of("token", token);
    }

    /** 试用：设备号形如「口令-随机串」，口令不对进不来。 */
    private boolean trial(String devId) {
        String k = props.wechatTrialKey;
        if (k == null || k.isBlank() || devId == null || !devId.startsWith(k + "-")) return false;
        return devId.substring(k.length() + 1).matches("[A-Za-z0-9-]{8,60}");
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        String token = req.getHeader("X-MP-Token");
        var s = token == null || token.length() != 64 ? null
                : db.one("SELECT s.user_id,u.open_id FROM hw_session s JOIN hw_user u ON u.id=s.user_id WHERE s.token_hash=? AND s.expires_at>?", hash(token), LocalDateTime.now());
        // 换成正式登录以后，试用时发的登录态一律作废
        if (s == null || props.wechatConfigured() && Db.s(s.get("openId")).startsWith(TRIAL)) throw ApiException.unauthorized("登录已失效，请重新进入小程序");
        long uid = Db.num(s.get("userId"));
        req.setAttribute(ATTR, uid);
        MDC.put("user", "mp:" + uid);
        return true;
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
