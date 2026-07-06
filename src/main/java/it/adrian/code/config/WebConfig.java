package it.adrian.code.config;

import it.adrian.code.web.security.AuthenticatedUserArgumentResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

    private final AphroditeProperties props;
    private final AuthenticatedUserArgumentResolver authResolver;

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String origins = props.getCorsAllowedOrigin();
        if (origins == null || origins.isBlank() || "*".equals(origins.trim())) {
            return;
        }
        registry.addMapping("/**")
                .allowedOriginPatterns(origins.split(","))
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("Content-Type", "Authorization", "User-Agent",
                        "X-Chain-Key-Id", "X-Chain-Index", "X-Chain-Timestamp",
                        "X-Chain-Nonce", "X-Chain-Signature")
                .allowCredentials(true)
                .maxAge(3600);
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(authResolver);
    }
}
