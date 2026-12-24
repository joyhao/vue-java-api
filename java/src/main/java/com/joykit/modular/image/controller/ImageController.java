package com.joykit.modular.image.controller;

import com.joykit.common.annotation.RequirePermission;
import com.joykit.common.constants.ApiConstants;
import com.joykit.common.constants.Permissions;
import com.joykit.common.result.PageResult;
import com.joykit.common.result.Result;
import com.joykit.modular.image.docs.ImageApiDocs;
import com.joykit.modular.image.dto.ImageQueryDTO;
import com.joykit.modular.image.service.ImageService;
import com.joykit.modular.image.service.ImageSyncStatus;
import com.joykit.modular.image.vo.ImageVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "图片管理", description = "图片目录的扫描同步、分页查询与预览")
@RestController
@RequiredArgsConstructor
@RequestMapping(ApiConstants.IMAGE_PATH)
// 缩略图和原图都经过这里：只持有 image:list 的人才能看到图片内容
@RequirePermission(Permissions.IMAGE_LIST)
public class ImageController {
    private final ImageService imageService;
    private final ImageSyncStatus imageSyncStatus;

    @Operation(summary = ImageApiDocs.LIST_SUMMARY, description = ImageApiDocs.LIST_DESCRIPTION)
    @PostMapping("/page")
    public Result<PageResult<ImageVO>> list(@Valid @RequestBody ImageQueryDTO dto) {
        return imageService.findPage(dto);
    }

    @Operation(summary = ImageApiDocs.SYNC_SUMMARY, description = ImageApiDocs.SYNC_DESCRIPTION)
    @PostMapping("/sync")
    @RequirePermission(Permissions.IMAGE_SYNC)
    public Result<UUID> sync() {
        return Result.success(imageService.startSync());
    }

    @Operation(summary = ImageApiDocs.SYNC_STATE_SUMMARY, description = ImageApiDocs.SYNC_STATE_DESCRIPTION)
    @GetMapping("/sync")
    public Result<ImageSyncStatus.Event> syncState() {
        return Result.success(imageSyncStatus.current());
    }

    @Operation(summary = ImageApiDocs.THUMBNAIL_SUMMARY, description = ImageApiDocs.THUMBNAIL_DESCRIPTION)
    @GetMapping("/{id}/thumbnail")
    public ResponseEntity<Resource> thumbnail(
            @Parameter(description = "图片 ID", example = "4d7bdb7f-d6c5-3b74-a9ce-d02b482b3351")
            @PathVariable String id) throws IOException {
        return inline(imageService.thumbnail(id));
    }

    @Operation(summary = ImageApiDocs.CONTENT_SUMMARY, description = ImageApiDocs.CONTENT_DESCRIPTION)
    @GetMapping("/{id}/content")
    public ResponseEntity<Resource> content(
            @Parameter(description = "图片 ID", example = "4d7bdb7f-d6c5-3b74-a9ce-d02b482b3351")
            @PathVariable String id) throws IOException {
        return inline(imageService.content(id));
    }

    /** 图片内容只对已登录且有权的人开放，不写进浏览器缓存，避免同一台电脑上换账号后还能读到 */
    private static ResponseEntity<Resource> inline(ImageService.ImageFile file) throws IOException {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.contentType()))
                .contentLength(Files.size(file.path()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .body(new FileSystemResource(file.path()));
    }
}
