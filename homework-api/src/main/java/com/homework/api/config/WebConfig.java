package com.homework.api.config;

import com.homework.api.service.MpAuth;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Files;
import java.nio.file.Path;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    private final MpAuth mpAuth;
    private final AppProps props;

    public WebConfig(MpAuth mpAuth, AppProps props) {
        this.mpAuth = mpAuth;
        this.props = props;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(mpAuth).addPathPatterns("/api/mp/**").excludePathPatterns("/api/mp/auth/login", "/api/mp/config");
    }

    /** 可选：直接由后端托管后台前端构建产物（npm run build 之后）。 */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        if (props.adminStaticDir == null || props.adminStaticDir.isBlank()) return;
        Path dir = Path.of(props.adminStaticDir).toAbsolutePath().normalize();
        if (Files.isDirectory(dir)) {
            registry.addResourceHandler("/**").addResourceLocations(dir.toUri().toString());
        }
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        if (props.adminStaticDir != null && !props.adminStaticDir.isBlank()
                && Files.isRegularFile(Path.of(props.adminStaticDir, "index.html"))) {
            registry.addViewController("/").setViewName("forward:/index.html");
        }
    }
}
