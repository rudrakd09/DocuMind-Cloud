package com.documind.document;

import com.pgvector.PGvector;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class DocumentRepository {

    private static final String DOCUMENT_COLUMNS =
            "id, name, content_sha256, size_bytes, page_count, chunk_count, created_at, updated_at";

    private static final RowMapper<DocumentRecord> DOCUMENT_ROW = (rs, n) -> new DocumentRecord(
            rs.getObject("id", UUID.class),
            rs.getString("name"),
            rs.getString("content_sha256"),
            rs.getLong("size_bytes"),
            rs.getInt("page_count"),
            rs.getInt("chunk_count"),
            instant(rs, "created_at"),
            instant(rs, "updated_at"));

    private static final RowMapper<ChunkMatch> MATCH_ROW = (rs, n) -> new ChunkMatch(
            rs.getObject("document_id", UUID.class),
            rs.getString("name"),
            rs.getInt("chunk_index"),
            rs.getInt("page_start"),
            rs.getInt("page_end"),
            rs.getString("content"),
            1.0 - rs.getDouble("distance"));

    private final JdbcTemplate jdbc;
    private final TransactionTemplate readOnlyTx;
    private final VectorSupport vectorSupport;

    public DocumentRepository(JdbcTemplate jdbc, TransactionTemplate transactionTemplate, VectorSupport vectorSupport) {
        this.jdbc = jdbc;
        this.vectorSupport = vectorSupport;
        this.readOnlyTx = new TransactionTemplate(transactionTemplate.getTransactionManager());
        this.readOnlyTx.setReadOnly(true);
    }

    public List<DocumentRecord> findAll() {
        return jdbc.query("SELECT " + DOCUMENT_COLUMNS + " FROM documents ORDER BY updated_at DESC, name", DOCUMENT_ROW);
    }

    public Optional<DocumentRecord> findById(UUID id) {
        return jdbc.query("SELECT " + DOCUMENT_COLUMNS + " FROM documents WHERE id = ?", DOCUMENT_ROW, id)
                .stream().findFirst();
    }

    public Optional<DocumentRecord> findByName(String name) {
        return jdbc.query("SELECT " + DOCUMENT_COLUMNS + " FROM documents WHERE name = ?", DOCUMENT_ROW, name)
                .stream().findFirst();
    }

    public Optional<DocumentRecord> findByHash(String sha256) {
        return jdbc.query("SELECT " + DOCUMENT_COLUMNS + " FROM documents WHERE content_sha256 = ? ORDER BY created_at LIMIT 1",
                DOCUMENT_ROW, sha256).stream().findFirst();
    }

    public int countExisting(Collection<UUID> ids) {
        Integer count = jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement("SELECT count(*) FROM documents WHERE id = ANY(?)");
            ps.setArray(1, con.createArrayOf("uuid", ids.toArray()));
            return ps;
        }, rs -> rs.next() ? rs.getInt(1) : 0);
        return count == null ? 0 : count;
    }

    public long countDocuments() {
        Long count = jdbc.queryForObject("SELECT count(*) FROM documents", Long.class);
        return count == null ? 0 : count;
    }

    /** Serialises writers of the same document name until the surrounding transaction ends. */
    void lockName(String name) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> null, name);
    }

    void insert(DocumentRecord doc) {
        jdbc.update("""
                INSERT INTO documents (id, name, content_sha256, size_bytes, page_count, chunk_count, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                doc.id(), doc.name(), doc.sha256(), doc.sizeBytes(), doc.pageCount(), doc.chunkCount(),
                Timestamp.from(doc.createdAt()), Timestamp.from(doc.updatedAt()));
    }

    void update(DocumentRecord doc) {
        jdbc.update("""
                UPDATE documents
                SET content_sha256 = ?, size_bytes = ?, page_count = ?, chunk_count = ?, updated_at = ?
                WHERE id = ?
                """,
                doc.sha256(), doc.sizeBytes(), doc.pageCount(), doc.chunkCount(),
                Timestamp.from(doc.updatedAt()), doc.id());
    }

    void deleteChunks(UUID documentId) {
        jdbc.update("DELETE FROM document_chunks WHERE document_id = ?", documentId);
    }

    void insertChunks(UUID documentId, List<Chunk> chunks, List<float[]> embeddings) {
        if (chunks.size() != embeddings.size()) {
            throw new IllegalArgumentException("Each chunk needs exactly one embedding");
        }
        jdbc.batchUpdate("""
                INSERT INTO document_chunks (document_id, chunk_index, page_start, page_end, content, embedding)
                VALUES (?, ?, ?, ?, ?, ?)
                """, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                Chunk chunk = chunks.get(i);
                ps.setObject(1, documentId);
                ps.setInt(2, chunk.index());
                ps.setInt(3, chunk.pageStart());
                ps.setInt(4, chunk.pageEnd());
                ps.setString(5, chunk.text());
                ps.setObject(6, new PGvector(embeddings.get(i)));
            }

            @Override
            public int getBatchSize() {
                return chunks.size();
            }
        });
    }

    public boolean deleteById(UUID id) {
        return jdbc.update("DELETE FROM documents WHERE id = ?", id) > 0;
    }

    public boolean deleteByName(String name) {
        return jdbc.update("DELETE FROM documents WHERE name = ?", name) > 0;
    }

    /**
     * Nearest chunks by cosine distance, optionally limited to some documents.
     * Filtered queries enable pgvector's iterative index scan where available so the
     * HNSW index keeps searching until it has found enough rows that pass the filter.
     */
    public List<ChunkMatch> search(float[] query, int limit, Collection<UUID> documentIds) {
        boolean filtered = documentIds != null && !documentIds.isEmpty();
        String sql = """
                SELECT m.document_id, d.name, m.chunk_index, m.page_start, m.page_end, m.content, m.distance
                FROM (
                    SELECT c.document_id, c.chunk_index, c.page_start, c.page_end, c.content,
                           c.embedding <=> ? AS distance
                    FROM document_chunks c
                    %s
                    ORDER BY distance
                    LIMIT ?
                ) m
                JOIN documents d ON d.id = m.document_id
                ORDER BY m.distance
                """.formatted(filtered ? "WHERE c.document_id = ANY(?)" : "");

        return readOnlyTx.execute(status -> {
            if (filtered && vectorSupport.iterativeScanAvailable()) {
                jdbc.execute("SET LOCAL hnsw.iterative_scan = relaxed_order");
            }
            return jdbc.query(con -> {
                PreparedStatement ps = con.prepareStatement(sql);
                int p = 1;
                ps.setObject(p++, new PGvector(query));
                if (filtered) {
                    Array ids = con.createArrayOf("uuid", documentIds.toArray());
                    ps.setArray(p++, ids);
                }
                ps.setInt(p, limit);
                return ps;
            }, MATCH_ROW);
        });
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}
