package com.documind.document;

import java.time.Instant;
import java.util.UUID;

public record DocumentRecord(
        UUID id,
        String name,
        String sha256,
        long sizeBytes,
        int pageCount,
        int chunkCount,
        Instant createdAt,
        Instant updatedAt
) {}
