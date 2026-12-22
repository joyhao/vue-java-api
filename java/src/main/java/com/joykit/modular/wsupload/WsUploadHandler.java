package com.joykit.modular.wsupload;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.joykit.common.constants.Permissions;
import com.joykit.common.exception.BusinessException;
import com.joykit.modular.auth.service.AuthService;
import com.joykit.modular.authorization.service.AuthorizationService;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

@Slf4j
@Component
public class WsUploadHandler extends AbstractWebSocketHandler {
    private final WsUploadService uploads;
    private final AuthService auth;
    private final AuthorizationService permissions;
    private final ObjectMapper json;
    private final ExecutorService executor;
    private final Semaphore connections = new Semaphore(36);

    public WsUploadHandler(WsUploadService uploads, AuthService auth, AuthorizationService permissions,
                           ObjectMapper json, @Qualifier("wsUploadExecutor") ExecutorService executor) {
        this.uploads = uploads; this.auth = auth; this.permissions = permissions; this.json = json; this.executor = executor;
    }
    @Override public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        if (!connections.tryAcquire()) { session.close(CloseStatus.SERVICE_OVERLOAD); return; }
        session.getAttributes().put("accepted", true);
        session.getAttributes().put("busy", new AtomicInteger());
        session.getAttributes().put("lastAuth", System.currentTimeMillis());
        session.getAttributes().put("sender", new ConcurrentWebSocketSessionDecorator(session, 10000, 65536));
        session.setBinaryMessageSizeLimit(WsUploadService.PART_SIZE + 36);
        session.setTextMessageSizeLimit(1024);
        send(session, Map.of("type", "ready"));
    }
    @Override protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
        ByteBuffer payload = message.getPayload();
        if (payload.remaining() < 37 || payload.remaining() > WsUploadService.PART_SIZE + 36) {
            close(session, CloseStatus.TOO_BIG_TO_PROCESS); return;
        }
        if (!claim(session, false)) return;
        byte[] bytes = new byte[payload.remaining()];
        payload.get(bytes);
        int index = ByteBuffer.wrap(bytes).getInt();
        submit(session, () -> {
            var target = target(session);
            uploads.put(target.owner(), target.id(), ByteBuffer.wrap(bytes));
            return Map.of("type", "ack", "index", index);
        });
    }
    @Override protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        if (!"complete".equals(message.getPayload())) { close(session, CloseStatus.POLICY_VIOLATION); return; }
        if (!claim(session, true)) return;
        submit(session, () -> {
            var target = target(session);
            uploads.complete(target.owner(), target.id());
            return Map.of("type", "completed");
        });
    }
    private boolean claim(WebSocketSession session, boolean exclusive) {
        Object value = session.getAttributes().get("busy");
        if (value instanceof AtomicInteger busy) {
            while (true) {
                int current = busy.get();
                if (current < 0 || (exclusive ? current != 0 : current >= 6)) break;
                if (busy.compareAndSet(current, exclusive ? -1 : current + 1)) return true;
            }
        }
        close(session, CloseStatus.POLICY_VIOLATION); return false;
    }
    private WsUploadTickets.Target target(WebSocketSession session) {
        return (WsUploadTickets.Target) session.getAttributes().get("target");
    }
    private void submit(WebSocketSession session, java.util.concurrent.Callable<Map<String, ?>> task) {
        AtomicInteger busy = (AtomicInteger) session.getAttributes().get("busy");
        try {
            executor.execute(() -> {
                try {
                    var target = target(session);
                    long last = (long) session.getAttributes().get("lastAuth");
                    if (System.currentTimeMillis() - last > 60000) {
                        var identity = auth.authenticate(target.accessToken());
                        if (identity == null || identity.id() != target.owner()
                                || !permissions.granted(identity.roles(), Permissions.WS_FILE_MANAGE)) {
                            close(session, CloseStatus.POLICY_VIOLATION); return;
                        }
                        session.getAttributes().put("lastAuth", System.currentTimeMillis());
                    }
                    Map<String, ?> reply = task.call();
                    release(busy);
                    send(session, reply);
                } catch (Exception e) {
                    release(busy);
                    if (!(e instanceof BusinessException)) log.warn("WebSocket upload operation failed", e);
                    send(session, Map.of("type", "error", "message",
                            e instanceof BusinessException ? e.getMessage() : "文件处理失败，请稍后重试"));
                    close(session, CloseStatus.SERVER_ERROR);
                }
            });
        } catch (RejectedExecutionException e) {
            release(busy);
            send(session, Map.of("type", "busy", "message", "上传服务繁忙，请稍后续传"));
            close(session, CloseStatus.SERVICE_OVERLOAD);
        }
    }
    private static void release(AtomicInteger busy) {
        if (busy.get() < 0) busy.set(0);
        else busy.decrementAndGet();
    }
    private void send(WebSocketSession session, Map<String, ?> message) {
        Object sender = session.getAttributes().get("sender");
        if (!(sender instanceof WebSocketSession socket) || !socket.isOpen()) return;
        try { socket.sendMessage(new TextMessage(json.writeValueAsString(message))); }
        catch (IOException | RuntimeException e) { close(session, CloseStatus.SERVER_ERROR); }
    }
    private void close(WebSocketSession session, CloseStatus status) {
        try { if (session.isOpen()) session.close(status); } catch (IOException ignored) {}
    }
    @Override public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        if (Boolean.TRUE.equals(session.getAttributes().remove("accepted"))) connections.release();
    }
    @Override public void handleTransportError(WebSocketSession session, Throwable exception) {
        close(session, CloseStatus.SERVER_ERROR);
    }
}
