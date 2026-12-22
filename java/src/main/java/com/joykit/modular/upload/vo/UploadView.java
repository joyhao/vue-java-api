package com.joykit.modular.upload.vo;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record UploadView(UUID id, String name, long size, String fingerprint, int chunkSize,
                         int chunkCount, String status, List<Integer> uploadedParts,
                         Instant expiresAt, Instant updatedAt) {}
