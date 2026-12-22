package com.joykit.modular.wsupload;

import com.joykit.common.annotation.RequirePermission;
import com.joykit.common.constants.Permissions;
import com.joykit.common.result.Result;
import com.joykit.modular.auth.controller.AuthController;
import com.joykit.modular.auth.interceptor.AuthInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/ws-uploads")
@RequirePermission(Permissions.WS_FILE_MANAGE)
@RequiredArgsConstructor
public class WsUploadController {
    private final WsUploadService uploads;
    private final WsUploadTickets tickets;
    public record Create(String name, long size, String fingerprint) {}
    private long owner(HttpServletRequest request) { return AuthInterceptor.identity(request).id(); }

    @PostMapping
    public Result<WsUploadService.View> create(@RequestBody Create body, HttpServletRequest request) {
        return Result.success(uploads.create(owner(request), body.name(), body.size(), body.fingerprint()));
    }
    @GetMapping
    public Result<List<WsUploadService.View>> list(@RequestParam(defaultValue = "1") int page, HttpServletRequest request) {
        return Result.success(uploads.list(owner(request), page));
    }
    @GetMapping("/cleanup-failures")
    public Result<List<WsUploadService.CleanupFailure>> cleanupFailures(HttpServletRequest request) {
        return Result.success(uploads.cleanupFailures(owner(request)));
    }
    @PostMapping("/{id}/retry-cleanup")
    public Result<Void> retryCleanup(@PathVariable UUID id, HttpServletRequest request) {
        uploads.retryCleanup(owner(request), id);
        return Result.success();
    }
    @GetMapping("/{id}")
    public Result<WsUploadService.View> get(@PathVariable UUID id, HttpServletRequest request) {
        return Result.success(uploads.get(owner(request), id));
    }
    @PostMapping("/{id}/socket-ticket")
    public Result<String> socketTicket(@PathVariable UUID id, HttpServletRequest request) {
        var session = uploads.get(owner(request), id);
        if ("CANCELED".equals(session.status())) throw new com.joykit.common.exception.BusinessException(
                com.joykit.common.exception.BusinessException.Kind.CONFLICT, "任务已取消");
        return Result.success(tickets.issue(owner(request), id, AuthController.token(request), false));
    }
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable UUID id, HttpServletRequest request) {
        uploads.delete(owner(request), id);
        return Result.success();
    }
    @PostMapping("/{id}/download-ticket")
    public Result<String> downloadTicket(@PathVariable UUID id, HttpServletRequest request) {
        uploads.download(owner(request), id);
        return Result.success(tickets.issue(owner(request), id, null, true));
    }
    @GetMapping("/download/{ticket}")
    public ResponseEntity<Resource> download(@PathVariable String ticket) throws java.io.IOException {
        var target = tickets.resolve(ticket, true);
        var path = uploads.download(target.owner(), target.id());
        String name = uploads.get(target.owner(), target.id()).name();
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(Files.size(path))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff").header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("Referrer-Policy", "no-referrer").body(new FileSystemResource(path));
    }
}
