CREATE EXTENSION IF NOT EXISTS vector;

-- The first prototype created a single document_chunks table keyed by document_name,
-- with a 3072-dimension column that HNSW can't index. Drop it if it's empty; otherwise
-- keep the rows under a legacy name so nothing is lost.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = current_schema()
          AND table_name = 'document_chunks'
          AND column_name = 'document_name'
    ) THEN
        IF EXISTS (SELECT 1 FROM document_chunks) THEN
            ALTER TABLE document_chunks RENAME TO legacy_document_chunks;
            ALTER INDEX IF EXISTS document_chunks_pkey RENAME TO legacy_document_chunks_pkey;
            ALTER INDEX IF EXISTS document_chunks_document_name_chunk_index_key
                RENAME TO legacy_document_chunks_name_index_key;
            ALTER INDEX IF EXISTS document_chunks_embedding_idx RENAME TO legacy_document_chunks_embedding_idx;
            ALTER SEQUENCE IF EXISTS document_chunks_id_seq RENAME TO legacy_document_chunks_id_seq;
        ELSE
            DROP TABLE document_chunks;
        END IF;
    END IF;
END $$;

CREATE TABLE documents (
    id             UUID        PRIMARY KEY,
    name           TEXT        NOT NULL UNIQUE,
    content_sha256 CHAR(64)    NOT NULL,
    size_bytes     BIGINT      NOT NULL CHECK (size_bytes > 0),
    page_count     INTEGER     NOT NULL CHECK (page_count >= 0),
    chunk_count    INTEGER     NOT NULL CHECK (chunk_count >= 0),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX documents_content_sha256_idx ON documents (content_sha256);

CREATE TABLE document_chunks (
    id          BIGSERIAL PRIMARY KEY,
    document_id UUID    NOT NULL REFERENCES documents (id) ON DELETE CASCADE,
    chunk_index INTEGER NOT NULL,
    page_start  INTEGER NOT NULL,
    page_end    INTEGER NOT NULL,
    content     TEXT    NOT NULL,
    embedding   vector(${embedding_dimensions}) NOT NULL,
    CONSTRAINT document_chunks_document_chunk_key UNIQUE (document_id, chunk_index),
    CONSTRAINT document_chunks_pages_check CHECK (page_start >= 1 AND page_end >= page_start)
);

-- Embeddings are unit length, so cosine distance ranks exactly like inner product.
CREATE INDEX document_chunks_embedding_idx
    ON document_chunks USING hnsw (embedding vector_cosine_ops);
