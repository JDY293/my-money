package com.mymoney.config;

import com.mymoney.policy.ConsentEnforcementInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebMvcConfig implements WebMvcConfigurer {
    private final ConsentEnforcementInterceptor consentInterceptor;

    public WebMvcConfig(ConsentEnforcementInterceptor consentInterceptor) {
        this.consentInterceptor = consentInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(consentInterceptor).addPathPatterns("/api/**");
    }
}
