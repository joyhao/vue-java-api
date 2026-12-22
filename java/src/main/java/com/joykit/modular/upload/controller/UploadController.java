package com.joykit.modular.upload.controller;

import com.joykit.common.annotation.RequirePermission;
import com.joykit.common.constants.ApiConstants;
import com.joykit.common.constants.Permissions;
import com.joykit.common.result.Result;
import com.joykit.modular.auth.interceptor.AuthInterceptor;
import com.joykit.modular.upload.dto.UploadCreate;
import com.joykit.modular.upload.service.DownloadTickets;
import com.joykit.modular.upload.service.UploadService;
import com.joykit.modular.upload.vo.UploadView;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiConstants.UPLOAD_PATH)
@RequirePermission(Permissions.FILE_MANAGE)
@RequiredArgsConstructor
public class UploadController {
    private final UploadService uploads;
    private final DownloadTickets tickets;

    @Value("${app.upload.nginx-internal-prefix:}")
    private String nginxPrefix;

    private static long owner(HttpServletRequest request) {
        return AuthInterceptor.identity(request).id();
    }

    @PostMapping
    public Result<UploadView> create(@Valid @RequestBody UploadCreate body, HttpServletRequest request) {
        return Result.success(uploads.create(owner(request), body));
    }

    @GetMapping
    public Result<List<UploadView>> list(@RequestParam(defaultValue = "1") int page, HttpServletRequest request) {
        return Result.success(uploads.list(owner(request), page));
    }

    @GetMapping("/cleanup-failures")
    public Result<List<com.joykit.modular.upload.repository.UploadStore.CleanupFailure>> cleanupFailures(HttpServletRequest request) {
        return Result.success(uploads.cleanupFailures(owner(request)));
    }

    @PostMapping("/{id}/retry-cleanup")
    public Result<Void> retryCleanup(@PathVariable UUID id, HttpServletRequest request) {
        uploads.retryCleanup(owner(request), id);
        return Result.success();
    }

    @GetMapping("/{id}")
    public Result<UploadView> get(@PathVariable UUID id, HttpServletRequest request) {
        return Result.success(uploads.get(owner(request), id));
    }

    @PutMapping(value = "/{id}/parts/{index}", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public Result<Void> part(@PathVariable UUID id, @PathVariable int index,
                             @RequestHeader("X-Chunk-SHA256") String sha256, HttpServletRequest request) throws IOException {
        uploads.putPart(owner(request), id, index, sha256, request.getInputStream());
        return Result.success();
    }

    @PostMapping("/{id}/complete")
    public Result<UploadView> complete(@PathVariable UUID id, HttpServletRequest request) {
        return Result.success(uploads.complete(owner(request), id));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable UUID id, HttpServletRequest request) {
        uploads.delete(owner(request), id);
        return Result.success();
    }

    @PostMapping("/{id}/download-ticket")
    public Result<String> downloadTicket(@PathVariable UUID id, HttpServletRequest request) {
        long owner = owner(request);
        uploads.download(owner, id);
        return Result.success(tickets.issue(owner, id));
    }

    @GetMapping("/download/{ticket}")
    public ResponseEntity<Resource> download(@PathVariable String ticket) throws IOException {
        var target = tickets.resolve(ticket);
        var path = uploads.download(target.owner(), target.id());
        String name = uploads.get(target.owner(), target.id()).name();
        String disposition = ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString();
        var response = ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                .header("X-Content-Type-Options", "nosniff")
                .header("Referrer-Policy", "no-referrer")
                .header(HttpHeaders.CACHE_CONTROL, "no-store");
        if (nginxPrefix != null && nginxPrefix.matches("/[A-Za-z0-9_/-]+/")) {
            return response.header("X-Accel-Redirect",
                    nginxPrefix + target.id() + "/" + path.getFileName()).build();
        }
        return response.contentLength(Files.size(path)).body(new FileSystemResource(path));
    }
}
