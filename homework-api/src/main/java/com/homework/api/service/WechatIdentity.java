package com.homework.api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.homework.api.common.ApiException;
import com.homework.api.config.AppProps;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** 用 wx.login 的 code 向微信换 openid；不要手机号，不记录凭证。 */
@Component
public class WechatIdentity {
    private static final String API = "https://api.weixin.qq.com";
    private final AppProps props;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public WechatIdentity(AppProps props, ObjectMapper mapper) {
        this.props = props;
        this.mapper = mapper;
    }

    public String openId(String code) {
        checkCode(code);
        if (!props.wechatConfigured()) throw unavailable();
        JsonNode res = send(API + "/sns/jscode2session?appid=" + enc(props.wechatAppId)
                + "&secret=" + enc(props.wechatAppSecret) + "&js_code=" + enc(code) + "&grant_type=authorization_code");
        String openId = res.path("openid").asText("");
        if (!openId.matches("[A-Za-z0-9_-]{1,100}")) throw ApiException.bad("WECHAT_LOGIN_FAILED", "微信登录失败，请重试");
        return openId;
    }

    private JsonNode send(String url) {
        try {
            var b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(7));
            var res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 == 2) {
                JsonNode result = mapper.readTree(res.body());
                if (result != null && result.isObject()) return result;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | IllegalArgumentException ignored) { }
        throw unavailable();
    }

    private static void checkCode(String code) {
        if (code == null || code.isBlank() || code.length() > 256) throw ApiException.bad("CODE_REQUIRED", "授权凭证无效，请重试");
    }
    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
    private static ApiException unavailable() { return new ApiException(502, "WECHAT_UNAVAILABLE", "微信登录服务暂不可用"); }
}
