package com.joykit.modular.wsupload;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.joykit.common.exception.BusinessException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class WsUploadTickets {
    public record Target(long owner, UUID id, String accessToken) {}
    private static final SecureRandom RANDOM = new SecureRandom();
    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    public String issue(long owner, UUID id, String token, boolean download) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        try {
            redis.opsForValue().set(key(ticket, download), json.writeValueAsString(new Target(owner, id, token)),
                    download ? Duration.ofMinutes(10) : Duration.ofSeconds(30));
            return ticket;
        } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    public Target resolve(String ticket, boolean download) {
        if (ticket == null || !ticket.matches("[A-Za-z0-9_-]{43}")) throw missing();
        String value = download ? redis.opsForValue().get(key(ticket, true))
                : redis.opsForValue().getAndDelete(key(ticket, false));
        if (value == null) throw missing();
        try { return json.readValue(value, Target.class); }
        catch (JsonProcessingException e) { throw missing(); }
    }
    private static String key(String ticket, boolean download) {
        return "joykit:ws-upload:" + (download ? "download:" : "socket:") + ticket;
    }
    private static BusinessException missing() {
        return new BusinessException(BusinessException.Kind.NOT_FOUND, "链接已过期，请重新获取");
    }
}
