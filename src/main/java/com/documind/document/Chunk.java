package com.documind.document;

/** A slice of document text plus the 1-based pages it came from. */
public record Chunk(int index, int pageStart, int pageEnd, String text) {}
