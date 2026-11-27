package com.example.throttle.autoconfigure;

import com.example.throttle.engine.ThrottleEngine;
import com.example.throttle.web.reactive.JwtReactiveClaimsExtractor;
import com.example.throttle.web.reactive.ReactiveClaimsExtractor;
import com.example.throttle.web.reactive.ThrottleWebFilter;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.result.method.annotation.RequestMappingHandlerMapping;

/** Registra o {@link ThrottleWebFilter} em aplicações WebFlux. */
@AutoConfiguration(after = ThrottleAutoConfiguration.class,
        afterName = "org.springframework.boot.webflux.autoconfigure.WebFluxAutoConfiguration")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
@ConditionalOnClass({RequestMappingHandlerMapping.class, ThrottleWebFilter.class})
@ConditionalOnBean(ThrottleEngine.class)
public class ThrottleReactiveAutoConfiguration {

    /** Lê claims do token quando o Spring Security OAuth2 resource server está presente. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.security.oauth2.server.resource.authentication.AbstractOAuth2TokenAuthenticationToken")
    static class JwtClaims {

        @Bean
        @ConditionalOnMissingBean(ReactiveClaimsExtractor.class)
        ReactiveClaimsExtractor throttleJwtReactiveClaimsExtractor() {
            return new JwtReactiveClaimsExtractor();
        }
    }

    @Bean
    @ConditionalOnMissingBean(ReactiveClaimsExtractor.class)
    public ReactiveClaimsExtractor throttleNoReactiveClaimsExtractor() {
        return ReactiveClaimsExtractor.NONE;
    }

    @Bean
    @ConditionalOnMissingBean
    public ThrottleWebFilter throttleWebFilter(ThrottleEngine engine,
                                               @Qualifier("requestMappingHandlerMapping")
                                               RequestMappingHandlerMapping handlerMapping,
                                               ReactiveClaimsExtractor claims,
                                               ThrottleProperties props) {
        return new ThrottleWebFilter(engine, handlerMapping, claims, props.getWeb().getOrder());
    }
}
