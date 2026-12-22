package com.joykit.modular.upload.service;

import com.joykit.common.exception.BusinessException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/** Short-lived bearer links let the browser stream large downloads without buffering them in JavaScript. */
@Service
@RequiredArgsConstructor
public class DownloadTickets {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration TTL = Duration.ofMinutes(10);
    private static final String PREFIX = "joykit:upload:download:";
    private final StringRedisTemplate redis;

    public record Target(long owner, UUID id) {}

    public String issue(long owner, UUID id) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        redis.opsForValue().set(PREFIX + ticket, owner + ":" + id, TTL);
        return ticket;
    }

    public Target resolve(String ticket) {
        if (!ticket.matches("[A-Za-z0-9_-]{43}")) throw missing();
        String value = redis.opsForValue().get(PREFIX + ticket);
        if (value == null) throw missing();
        String[] fields = value.split(":", 2);
        return new Target(Long.parseLong(fields[0]), UUID.fromString(fields[1]));
    }

    private static BusinessException missing() {
        return new BusinessException(BusinessException.Kind.NOT_FOUND, "下载链接已过期，请重新获取");
    }
}
