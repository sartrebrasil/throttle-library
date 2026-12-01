package com.example.throttle.autoconfigure;

import com.example.throttle.spi.ThrottleMetrics;
import com.example.throttle.plan.CachedPlanProvider;
import com.example.throttle.plan.PlanProvider;
import com.example.throttle.plans.http.HttpPlanProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.DefaultUriBuilderFactory;
import org.springframework.web.util.UriBuilderFactory;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Substitui o provider local quando {@code throttle.plan-source=http} ou quando {@code plan-source=auto}
 * encontra {@code throttle.http-plan.base-url}. Clona o {@link RestClient.Builder} da aplicação para manter
 * interceptors e headers de autenticação sem alterar o builder original, e aponta a cópia para a URL do admin.
 */
@AutoConfiguration(before = ThrottleAutoConfiguration.class)
@ConditionalOnClass({RestClient.class, ClientHttpRequestFactoryBuilder.class, HttpPlanProvider.class})
@Conditional(PlanSourceConditions.OnHttpPlan.class)
@EnableConfigurationProperties(ThrottleProperties.class)
public class ThrottleHttpPlanAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(name = "throttleHttpExecutor")
    public ExecutorService throttleHttpExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    @Bean
    @ConditionalOnMissingBean(PlanProvider.class)
    public PlanProvider throttleHttpPlanProvider(
            ObjectProvider<RestClient.Builder> builders,
            ThrottleProperties props,
            @Qualifier("throttleHttpExecutor") ExecutorService throttleHttpExecutor,
            ObjectProvider<ThrottleMetrics> metrics) {
        ThrottleProperties.HttpPlan http = props.getHttpPlan();
        if (http.getBaseUrl() == null || http.getBaseUrl().isBlank()) {
            throw new IllegalStateException("throttle.http-plan.base-url é obrigatório quando plan-source=http");
        }
        RestClient.Builder source = builders.getIfAvailable(RestClient::builder);
        RestClient client = configure(source, http).build();
        Duration ttl = props.getPlanCacheTtl();
        Duration stale = http.getStaleFor() == null ? ttl.multipliedBy(2) : http.getStaleFor();
        return new CachedPlanProvider(new HttpPlanProvider(client, throttleHttpExecutor, http.getRequestTimeout()),
                ttl, stale, props.getPlanCacheMaxEntries(), metrics.getIfAvailable(() -> ThrottleMetrics.NOOP));
    }

    /**
     * Cópia do builder com a URL do admin e timeouts próprios.
     * Um {@link UriBuilderFactory} já configurado faria {@code baseUrl} ser ignorado; a cópia troca a factory.
     */
    static RestClient.Builder configure(RestClient.Builder source, ThrottleProperties.HttpPlan props) {
        RestClient.Builder builder = source.clone();
        builder.uriBuilderFactory(adminUris(trim(props.getBaseUrl())));
        builder.requestFactory(requestFactory(props));
        return builder;
    }

    static ClientHttpRequestFactory requestFactory(ThrottleProperties.HttpPlan props) {
        HttpClientSettings settings = HttpClientSettings.defaults()
                .withTimeouts(props.getConnectTimeout(), props.getReadTimeout());
        return ClientHttpRequestFactoryBuilder.jdk().build(settings);
    }

    private static UriBuilderFactory adminUris(String baseUrl) {
        return new DefaultUriBuilderFactory(baseUrl);
    }

    private static String trim(String baseUrl) {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }
}
