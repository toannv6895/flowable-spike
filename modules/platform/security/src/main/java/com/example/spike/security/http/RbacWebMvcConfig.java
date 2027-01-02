package com.example.spike.security.http;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Đăng ký interceptor enforce RBAC cho mọi API (lát 2). */
@Configuration
public class RbacWebMvcConfig implements WebMvcConfigurer {

    private final RbacEnforceInterceptor interceptor;

    public RbacWebMvcConfig(RbacEnforceInterceptor interceptor) {
        this.interceptor = interceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor)
                .addPathPatterns("/api/**", "/scim/v2/**");
    }
}
