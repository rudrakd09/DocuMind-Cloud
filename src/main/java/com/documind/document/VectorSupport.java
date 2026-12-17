package com.documind.document;

import com.documind.config.DocuMindProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Checks the migrated schema against the configuration at startup, so a mismatched
 * embedding size fails fast with instructions instead of on the first upload.
 */
@Component
public class VectorSupport {

    private static final Logger log = LoggerFactory.getLogger(VectorSupport.class);

    private final String extensionVersion;
    private final boolean iterativeScanAvailable;

    public VectorSupport(JdbcTemplate jdbc, DocuMindProperties properties) {
        this.extensionVersion = jdbc.queryForObject(
                "SELECT extversion FROM pg_extension WHERE extname = 'vector'", String.class);
        Integer columnDimensions = jdbc.queryForObject("""
                SELECT atttypmod FROM pg_attribute
                WHERE attrelid = 'document_chunks'::regclass AND attname = 'embedding'
                """, Integer.class);

        int configured = properties.ai().embeddingDimensions();
        if (columnDimensions == null || columnDimensions != configured) {
            throw new IllegalStateException(("""
                    The database stores %s-dimension embeddings but EMBEDDING_DIMENSIONS is %d. \
                    Vectors of different sizes can't be compared, so either set EMBEDDING_DIMENSIONS=%s \
                    or reset the index with: DROP TABLE document_chunks, documents, flyway_schema_history; \
                    then restart and re-upload your PDFs.""")
                    .formatted(columnDimensions, configured, columnDimensions));
        }

        this.iterativeScanAvailable = isAtLeast(extensionVersion, 0, 8);
        log.info("pgvector {} ready; embedding column has {} dimensions", extensionVersion, columnDimensions);
    }

    public boolean iterativeScanAvailable() {
        return iterativeScanAvailable;
    }

    public String extensionVersion() {
        return extensionVersion;
    }

    static boolean isAtLeast(String version, int major, int minor) {
        if (version == null) {
            return false;
        }
        String[] parts = version.split("\\.");
        try {
            int maj = Integer.parseInt(parts[0]);
            int min = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            return maj > major || (maj == major && min >= minor);
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
