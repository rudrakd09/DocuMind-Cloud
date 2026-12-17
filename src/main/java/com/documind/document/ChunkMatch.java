package com.documind.document;

import java.util.UUID;

/** A chunk returned by similarity search. {@code score} is cosine similarity, 1.0 being identical. */
public record ChunkMatch(
        UUID documentId,
        String documentName,
        int chunkIndex,
        int pageStart,
        int pageEnd,
        String content,
        double score
) {}
