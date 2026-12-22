package com.joykit.modular.wsupload;

import com.joykit.common.constants.Permissions;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.authorization.service.AuthorizationService;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

@Component
@RequiredArgsConstructor
public class WsUploadHandshake implements HandshakeInterceptor {
    private final WsUploadTickets tickets;
    private final AuthService auth;
    private final AuthorizationService permissions;
    @Override public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                              WebSocketHandler handler, Map<String, Object> attributes) {
        try {
            String ticket = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("ticket");
            var target = tickets.resolve(ticket, false);
            var identity = auth.authenticate(target.accessToken());
            if (identity == null || identity.id() != target.owner()
                    || !permissions.granted(identity.roles(), Permissions.WS_FILE_MANAGE)) {
                response.setStatusCode(HttpStatus.FORBIDDEN);
                return false;
            }
            attributes.put("target", target);
            return true;
        } catch (RuntimeException e) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
    }
    @Override public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                         WebSocketHandler handler, Exception exception) {}
}
