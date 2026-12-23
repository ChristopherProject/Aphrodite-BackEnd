package it.adrian.code.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.BinarySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import it.adrian.code.web.security.JwtAuthenticationFilter;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Map;

/** API docs are opt-in. The browser UI and management routes are outside this contract. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true")
public class ApiDocumentation {
    private static final Map<String, List<String>> BINARY = Map.of(
            "/api/sendPhoto", List.of("image/jpeg", "image/png"),
            "/api/sendVideo", List.of("video/mp4"),
            "/api/sendAudio", List.of("audio/mpeg", "audio/mp4", "audio/webm", "audio/ogg"));

    @Bean
    OpenAPI aphroditeApi() {
        return new OpenAPI().info(new Info().title("Aphrodite API").version("2.0.0")
                .description("HTTP API for messaging, calls and social features. Signed operations also require "
                        + "the request metadata described in BACKEND.md. The documentation UI is read-only."))
                .components(new Components().addSecuritySchemes("bearerAuth",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")));
    }

    @Bean
    OpenApiCustomizer operationContracts(AphroditeProperties props) {
        return api -> api.getPaths().forEach((path, item) -> item.readOperations().forEach(operation -> {
            if (!JwtAuthenticationFilter.PUBLIC_API_PATHS.contains(path)) {
                operation.addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
                operation.getResponses().addApiResponse("401", new ApiResponse().description("Authentication required"));
                if (props.getChainRatchet().isEnabled() && !path.startsWith("/api/auth/chain/")) {
                    operation.addExtension("x-aphrodite-signed", true);
                }
            }
            if (BINARY.containsKey(path)) {
                Content content = new Content();
                BINARY.get(path).forEach(type -> content.addMediaType(type, new MediaType().schema(new BinarySchema())));
                operation.setRequestBody(new RequestBody().content(content).required(true));
                if (operation.getParameters() != null) {
                    operation.setParameters(operation.getParameters().stream()
                            .filter(p -> !"Content-Type".equalsIgnoreCase(p.getName())).toList());
                }
            }
        }));
    }
}
