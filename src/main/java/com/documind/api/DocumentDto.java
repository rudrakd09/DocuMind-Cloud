package com.documind.api;

import com.documind.document.DocumentRecord;

import java.time.Instant;
import java.util.UUID;

public record DocumentDto(
        UUID id,
        String name,
        long sizeBytes,
        int pageCount,
        int chunkCount,
        Instant createdAt,
        Instant updatedAt
) {
    static DocumentDto from(DocumentRecord doc) {
        return new DocumentDto(doc.id(), doc.name(), doc.sizeBytes(), doc.pageCount(), doc.chunkCount(),
                doc.createdAt(), doc.updatedAt());
    }
}
