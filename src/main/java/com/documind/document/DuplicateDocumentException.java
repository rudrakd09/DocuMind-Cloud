package com.documind.document;

/** The same file content is already indexed under a different name. */
public class DuplicateDocumentException extends RuntimeException {

    private final DocumentRecord existing;

    public DuplicateDocumentException(DocumentRecord existing) {
        super("This file is already indexed as '" + existing.name() + "'.");
        this.existing = existing;
    }

    public DocumentRecord existing() {
        return existing;
    }
}
