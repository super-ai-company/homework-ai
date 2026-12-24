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
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;

/** 小程序登录态：随机 token 只给客户端，库里存摘要，60 天有效。 */
@Component
public class MpAuth implements HandlerInterceptor {
    public static final String ATTR = "mpUserId";
    private static final int DAYS = 60;
    private final Db db;
    private final AppProps props;
    private final WechatIdentity wechat;
    private final SecureRandom rnd = new SecureRandom();

    public MpAuth(Db db, AppProps props, WechatIdentity wechat) {
        this.db = db;
        this.props = props;
        this.wechat = wechat;
    }

    public Map<String, Object> login(String code, String devId) {
        String openId;
        if (props.wechatConfigured()) openId = wechat.openId(code);
        else if (trial(devId)) openId = "dev:" + devId.substring(props.wechatTrialKey.length() + 1);
        else throw new ApiException(503, "WECHAT_UNAVAILABLE", "微信登录服务暂不可用");
        db.update("INSERT INTO hw_user(open_id) VALUES (?) ON DUPLICATE KEY UPDATE last_seen_at=NOW()", openId);
        long uid = Db.num(db.must("用户", "SELECT id FROM hw_user WHERE open_id=?", openId).get("id"));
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
                : db.one("SELECT user_id FROM hw_session WHERE token_hash=? AND expires_at>?", hash(token), LocalDateTime.now());
        if (s == null) throw ApiException.unauthorized("登录已失效，请重新进入小程序");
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
