package com.massmutual.cheque.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Upload metadata only. No storage path is ever returned to clients. */
public record ChequeResponse(
    UUID chequeId,
    String status,
    String originalFilename,
    String contentType,
    Long fileSizeBytes,
    String uploadedBy,
    OffsetDateTime uploadedAt) {}
