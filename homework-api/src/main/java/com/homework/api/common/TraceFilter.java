package com.homework.api.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 链路追踪 + 访问日志。
 * - 沿用客户端传来的 X-Trace-Id（仅接受 8-64 位字母数字/-/_，防日志注入），否则生成；写入 MDC 与响应头。
 * - 请求结束输出一行访问日志（不含请求体、查询串、作业内容）；慢请求(>2s)与 5xx 升级为 WARN/ERROR。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceFilter extends OncePerRequestFilter {
    private static final Logger access = LoggerFactory.getLogger("access");
    private static final Logger log = LoggerFactory.getLogger(TraceFilter.class);
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_-]{8,64}");
    private static final long SLOW_MS = 2000;
    private static final long AI_SLOW_MS = 30000;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        String p = req.getRequestURI();
        return p.startsWith("/assets/") || p.endsWith(".svg") || p.endsWith(".ico");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        String in = req.getHeader("X-Trace-Id");
        String id = in != null && VALID.matcher(in).matches() ? in : UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        MDC.put("traceId", id);
        MDC.put("ip", clientIp(req));
        res.setHeader("X-Trace-Id", id);
        long t0 = System.nanoTime();
        Throwable failure = null;
        try {
            chain.doFilter(req, res);
        } catch (IOException | ServletException | RuntimeException e) {
            failure = e;
            throw e;
        } finally {
            long ms = (System.nanoTime() - t0) / 1_000_000;
            int status = failure != null ? 500 : res.getStatus();
            String uri = req.getRequestURI();
            boolean health = uri.startsWith("/actuator/health");
            if (uri.startsWith("/api/files/")) uri = uri.substring(0, Math.min(12, uri.length())) + "/*"; // 图片地址不进日志
            String line = String.format("%s %s -> %d %dms ua=\"%s\"", req.getMethod(), uri, status, ms, ua(req));
            if (status >= 500) access.error(line);
            else if (ms >= (uri.endsWith("/practice") ? AI_SLOW_MS : SLOW_MS)) { // 出练习题要等模型
                access.warn("SLOW " + line);
                log.warn("慢请求 {} {} {}ms", req.getMethod(), uri, ms);
            } else if (!health) access.info(line);
            MDC.clear();
        }
    }

    private static String ua(HttpServletRequest r) {
        String u = r.getHeader("User-Agent");
        if (u == null) return "-";
        u = u.replaceAll("[\\r\\n\"]", " ");
        return u.length() > 80 ? u.substring(0, 80) : u;
    }

    /** 反代场景取 X-Forwarded-For 首项（仅用于日志展示，不用于鉴权/限流判断之外的安全决策）。 */
    public static String clientIp(HttpServletRequest r) {
        String xff = r.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            String ip = xff.split(",")[0].trim();
            if (ip.matches("[0-9a-fA-F:.]{3,45}")) return ip;
        }
        return r.getRemoteAddr();
    }
}
