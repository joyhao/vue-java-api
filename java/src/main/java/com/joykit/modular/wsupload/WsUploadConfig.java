package com.joykit.modular.wsupload;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableScheduling
@EnableWebSocket
@RequiredArgsConstructor
public class WsUploadConfig implements WebSocketConfigurer {
    private final WsUploadHandler handler;
    private final WsUploadHandshake handshake;
    @Override public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws/file-upload").addInterceptors(handshake);
    }
}
