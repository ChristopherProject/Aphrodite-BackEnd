package it.adrian.code.config;

import it.adrian.code.ws.CallSignalingHandler;
import it.adrian.code.ws.SignalingHandshakeInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final CallSignalingHandler signalingHandler;
    private final SignalingHandshakeInterceptor signalingInterceptor;
    private final AphroditeProperties props;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        var registration = registry.addHandler(signalingHandler, props.getSignaling().getPath())
                .addInterceptors(signalingInterceptor);
        String origins = props.getSignaling().getAllowedOrigins();
        if (origins == null || origins.isBlank()) {
            // Origin enforcement happens in SignalingHandshakeInterceptor.
            registration.setAllowedOriginPatterns("*");
        } else {
            registration.setAllowedOriginPatterns(origins.split(","));
        }
    }

    @Bean
    public ServletServerContainerFactoryBean webSocketContainer(AphroditeProperties props) {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(props.getSignaling().getMaxTextMessageSize());
        container.setMaxSessionIdleTimeout(props.getSignaling().getMaxSessionIdleTimeoutMs());
        return container;
    }
}
