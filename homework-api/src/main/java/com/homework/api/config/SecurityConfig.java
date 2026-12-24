package com.homework.api.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.homework.api.common.ApiResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;

import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import com.homework.api.common.RateLimiter;
import com.homework.api.common.TraceFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Configuration
public class SecurityConfig {
    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);
    static final int MAX_FAILS = 5;
    static final Duration LOCK = Duration.ofMinutes(10);

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /** 后台只有一个管理员账号，密码来自环境变量；没配或太短就不允许登录。 */
    @Bean
    UserDetailsService users(AppProps props, PasswordEncoder encoder) {
        boolean on = props.adminPassword != null && props.adminPassword.length() >= 10;
        if (!on) log.warn("HOMEWORK_ADMIN_PASSWORD 未配置或不足 10 位，后台登录已关闭");
        String hash = on ? encoder.encode(props.adminPassword) : "";
        return username -> {
            if (!on || !"admin".equals(username)) throw new UsernameNotFoundException(username);
            return User.withUsername("admin").password(hash).roles("ADMIN").build();
        };
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, ObjectMapper mapper, RateLimiter limiter) throws Exception {
        CsrfTokenRequestAttributeHandler handler = new CsrfTokenRequestAttributeHandler();
        handler.setCsrfRequestAttributeName(null); // 立即解析 token，保证 /csrf 返回值与 cookie 一致
        OncePerRequestFilter loginGuard = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, jakarta.servlet.FilterChain chain) throws java.io.IOException, jakarta.servlet.ServletException {
                if ("POST".equals(req.getMethod()) && "/api/admin/auth/login".equals(req.getRequestURI())) {
                    String key = "login:" + TraceFilter.clientIp(req) + ":" + String.valueOf(req.getParameter("username")).toLowerCase();
                    if (limiter.blocked(key, MAX_FAILS, LOCK)) {
                        log.warn("LOGIN_LOCKED 登录失败次数过多，已临时锁定 username={}", safe(req.getParameter("username")));
                        res.setStatus(429);
                        res.setContentType("application/json;charset=UTF-8");
                        mapper.writeValue(res.getWriter(), ApiResponse.error("TOO_MANY_ATTEMPTS", "登录失败次数过多，请 10 分钟后再试"));
                        return;
                    }
                }
                chain.doFilter(req, res);
            }
        };
        return http
                .addFilterBefore(loginGuard, UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/api/admin/auth/csrf", "/api/admin/auth/login").permitAll()
                        .requestMatchers("/api/mp/**", "/api/files/**").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/**").denyAll()
                        .anyRequest().permitAll())
                .csrf(csrf -> csrf
                        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(handler)
                        .ignoringRequestMatchers(new AntPathRequestMatcher("/api/mp/**")))
                .formLogin(form -> form.loginProcessingUrl("/api/admin/auth/login")
                        .successHandler((req, res, authentication) -> {
                            limiter.reset("login:" + TraceFilter.clientIp(req) + ":" + authentication.getName().toLowerCase());
                            MDC.put("user", "admin:" + authentication.getName());
                            log.info("LOGIN_OK 后台登录成功 username={}", authentication.getName());
                            res.setContentType("application/json;charset=UTF-8");
                            mapper.writeValue(res.getWriter(), ApiResponse.ok(Map.of("username", authentication.getName())));
                        })
                        .failureHandler((req, res, ex) -> {
                            limiter.fail("login:" + TraceFilter.clientIp(req) + ":" + String.valueOf(req.getParameter("username")).toLowerCase(), LOCK);
                            log.warn("LOGIN_FAIL 后台登录失败 username={} reason={}", safe(req.getParameter("username")), ex.getClass().getSimpleName());
                            res.setStatus(401);
                            res.setContentType("application/json;charset=UTF-8");
                            mapper.writeValue(res.getWriter(), ApiResponse.error("LOGIN_FAILED", "账号或密码不正确"));
                        }))
                .logout(logout -> logout.logoutUrl("/api/admin/auth/logout")
                        .logoutSuccessHandler((req, res, a) -> {
                            log.info("LOGOUT 后台退出 username={}", a == null ? "-" : a.getName());
                            res.setStatus(204);
                        }))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((req, res, ex) -> {
                            res.setStatus(401);
                            res.setContentType("application/json;charset=UTF-8");
                            mapper.writeValue(res.getWriter(), ApiResponse.error("UNAUTHENTICATED", "请登录管理后台"));
                        })
                        .accessDeniedHandler((req, res, ex) -> {
                            log.warn("ACCESS_DENIED {} {} reason={}", req.getMethod(), req.getRequestURI(), ex.getClass().getSimpleName());
                            res.setStatus(403);
                            res.setContentType("application/json;charset=UTF-8");
                            mapper.writeValue(res.getWriter(), ApiResponse.error("FORBIDDEN", "无权访问或安全凭证已过期"));
                        }))
                .build();
    }

    private static String safe(String v) {
        if (v == null) return "-";
        String t = v.replaceAll("[\\r\\n\\t]", " ");
        return t.length() > 40 ? t.substring(0, 40) : t;
    }
}
