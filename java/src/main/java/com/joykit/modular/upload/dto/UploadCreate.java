package com.joykit.modular.upload.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record UploadCreate(@NotBlank @Size(max = 255) String name, @PositiveOrZero long size,
                           @NotBlank @Pattern(regexp = "[a-f0-9]{64}") String fingerprint) {}
