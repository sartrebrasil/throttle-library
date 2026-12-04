package com.example.throttle.autoconfigure;

import com.example.throttle.engine.ThrottleEngine;
import com.example.throttle.web.servlet.JwtServletClaimsExtractor;
import com.example.throttle.web.servlet.ServletClaimsExtractor;
import com.example.throttle.web.servlet.ThrottleInterceptor;
import com.example.throttle.web.servlet.ThrottleRejectionHandler;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registra o {@link ThrottleInterceptor} em aplicações Spring MVC (servlet). */
@AutoConfiguration(after = ThrottleAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({WebMvcConfigurer.class, ThrottleInterceptor.class})
@ConditionalOnBean(ThrottleEngine.class)
public class ThrottleServletAutoConfiguration {

    /** Lê claims do token quando o Spring Security OAuth2 resource server está presente. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.security.oauth2.server.resource.authentication.AbstractOAuth2TokenAuthenticationToken")
    static class JwtClaims {

        @Bean
        @ConditionalOnMissingBean(ServletClaimsExtractor.class)
        ServletClaimsExtractor throttleJwtServletClaimsExtractor() {
            return new JwtServletClaimsExtractor();
        }
    }

    @Bean
    @ConditionalOnMissingBean(ServletClaimsExtractor.class)
    public ServletClaimsExtractor throttleNoClaimsExtractor() {
        return ServletClaimsExtractor.NONE;
    }

    @Bean
    @ConditionalOnMissingBean
    public ThrottleInterceptor throttleInterceptor(ThrottleEngine engine, ServletClaimsExtractor claims,
                                                   @Qualifier("requestMappingHandlerMapping")
                                                   ObjectProvider<RequestMappingHandlerMapping> handlerMapping,
                                                   ObjectProvider<ThrottleRejectionHandler> rejections,
                                                   ThrottleProperties props) {
        return new ThrottleInterceptor(engine, claims, handlerMapping::getObject,
                rejections.getIfAvailable(() -> ThrottleRejectionHandler.PROBLEM_JSON), props.getUsage().isCompensateOnError());
    }

    @Bean
    public WebMvcConfigurer throttleWebMvcConfigurer(ThrottleInterceptor interceptor, ThrottleProperties props) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(interceptor).addPathPatterns("/**").order(props.getWeb().getOrder());
            }
        };
    }
}
