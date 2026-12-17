package com.documind;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Collections;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The first migration must adopt databases created by the original prototype. */
@Testcontainers(disabledWithoutDocker = true)
class LegacySchemaMigrationTest {

    private static final String LEGACY_TABLE = """
            CREATE TABLE document_chunks (
                id BIGSERIAL PRIMARY KEY,
                document_name TEXT NOT NULL,
                chunk_index INTEGER NOT NULL,
                content TEXT NOT NULL,
                embedding VECTOR(3072) NOT NULL,
                created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                UNIQUE (document_name, chunk_index)
            )
            """;

    @Test
    void dropsAnEmptyPrototypeTable() {
        JdbcTemplate db = freshDatabase();
        db.execute(LEGACY_TABLE);

        migrate(db);

        assertThat(tableExists(db, "legacy_document_chunks")).isFalse();
        assertThat(embeddingDimensions(db)).isEqualTo(1536);
        assertThat(indexMethod(db, "document_chunks_embedding_idx")).isEqualTo("hnsw");
    }

    @Test
    void keepsPrototypeRowsUnderALegacyName() {
        JdbcTemplate db = freshDatabase();
        db.execute(LEGACY_TABLE);
        String vector = "[" + String.join(",", Collections.nCopies(3072, "0.01")) + "]";
        db.update("INSERT INTO document_chunks (document_name, chunk_index, content, embedding) VALUES (?, 0, ?, ?::vector)",
                "Lab8.pdf", "old text", vector);

        migrate(db);

        assertThat(db.queryForObject("SELECT content FROM legacy_document_chunks", String.class)).isEqualTo("old text");
        assertThat(embeddingDimensions(db)).isEqualTo(1536);
        assertThat(db.queryForObject("SELECT count(*) FROM document_chunks", Integer.class)).isZero();
    }

    @Test
    void migratesAnEmptyDatabase() {
        JdbcTemplate db = freshDatabase();

        migrate(db);

        assertThat(tableExists(db, "documents")).isTrue();
        assertThat(embeddingDimensions(db)).isEqualTo(1536);
    }

    private static JdbcTemplate freshDatabase() {
        String name = "migration_" + UUID.randomUUID().toString().replace("-", "");
        new JdbcTemplate(dataSource(TestDatabase.POSTGRES.getJdbcUrl())).execute("CREATE DATABASE " + name);
        JdbcTemplate db = new JdbcTemplate(dataSource(TestDatabase.urlFor(name)));
        db.execute("CREATE EXTENSION IF NOT EXISTS vector");
        return db;
    }

    private static DriverManagerDataSource dataSource(String url) {
        return new DriverManagerDataSource(url, TestDatabase.POSTGRES.getUsername(), TestDatabase.POSTGRES.getPassword());
    }

    private static void migrate(JdbcTemplate db) {
        Flyway.configure()
                .dataSource(db.getDataSource())
                .locations("classpath:db/migration")
                .placeholders(Map.of("embedding_dimensions", "1536"))
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .load()
                .migrate();
    }

    private static boolean tableExists(JdbcTemplate db, String table) {
        return Boolean.TRUE.equals(db.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, table));
    }

    private static int embeddingDimensions(JdbcTemplate db) {
        return db.queryForObject("""
                SELECT atttypmod FROM pg_attribute
                WHERE attrelid = 'document_chunks'::regclass AND attname = 'embedding'
                """, Integer.class);
    }

    private static String indexMethod(JdbcTemplate db, String index) {
        return db.queryForObject("""
                SELECT am.amname FROM pg_class c JOIN pg_am am ON am.oid = c.relam WHERE c.relname = ?
                """, String.class, index);
    }
}
