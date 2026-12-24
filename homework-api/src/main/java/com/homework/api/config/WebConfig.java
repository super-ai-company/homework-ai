package com.homework.api.config;

import com.homework.api.service.MpAuth;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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

    /** 后台 /admin/ 和试用网页 /try/ 由后端直接托管。 */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        for (String name : List.of("admin", "try"))
            if (has(name)) registry.addResourceHandler("/" + name + "/**").addResourceLocations(Path.of(props.staticDir, name).toAbsolutePath().normalize().toUri() + "/");
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        for (String name : List.of("admin", "try")) if (has(name)) {
            registry.addRedirectViewController("/" + name, "/" + name + "/");
            registry.addViewController("/" + name + "/").setViewName("forward:/" + name + "/index.html");
        }
    }

    private boolean has(String name) {
        return props.staticDir != null && !props.staticDir.isBlank() && Files.isRegularFile(Path.of(props.staticDir, name, "index.html"));
    }
}
