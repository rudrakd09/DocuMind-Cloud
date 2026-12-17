package com.documind.document;

import com.documind.ai.EmbeddingProvider;
import com.documind.config.DocuMindProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;

@Service
public class DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);

    public enum Outcome { CREATED, REPLACED, UNCHANGED }

    public record IngestResult(DocumentRecord document, Outcome outcome) {}

    private final DocumentRepository repository;
    private final PdfTextExtractor extractor;
    private final TextChunker chunker;
    private final EmbeddingProvider embeddings;
    private final ExecutorService embeddingExecutor;
    private final TransactionTemplate tx;
    private final int maxChunks;

    public DocumentService(DocumentRepository repository,
                           PdfTextExtractor extractor,
                           TextChunker chunker,
                           EmbeddingProvider embeddings,
                           ExecutorService embeddingExecutor,
                           TransactionTemplate tx,
                           DocuMindProperties properties) {
        this.repository = repository;
        this.extractor = extractor;
        this.chunker = chunker;
        this.embeddings = embeddings;
        this.embeddingExecutor = embeddingExecutor;
        this.tx = tx;
        this.maxChunks = properties.ingestion().maxChunks();
    }

    /**
     * Indexes a PDF. All embeddings are computed before anything is written, and the
     * write is one transaction, so a failure part-way leaves the previous state intact
     * and re-uploading a changed file never leaves stale chunks behind.
     */
    public IngestResult ingest(String originalFilename, byte[] content) {
        String name = DocumentNames.fromUpload(originalFilename);
        if (content == null || content.length == 0) {
            throw new InvalidDocumentException(InvalidDocumentException.Reason.NOT_PDF, "The file is empty.");
        }
        String sha256 = sha256(content);

        Optional<DocumentRecord> sameName = repository.findByName(name);
        if (sameName.isPresent() && sameName.get().sha256().equals(sha256)) {
            return new IngestResult(sameName.get(), Outcome.UNCHANGED);
        }
        Optional<DocumentRecord> sameContent = repository.findByHash(sha256);
        if (sameContent.isPresent() && !sameContent.get().name().equals(name)) {
            throw new DuplicateDocumentException(sameContent.get());
        }

        long started = System.nanoTime();
        List<String> pages = extractor.extractPages(content);
        List<Chunk> chunks = chunker.chunk(pages);
        if (chunks.isEmpty()) {
            throw new InvalidDocumentException(InvalidDocumentException.Reason.NO_TEXT,
                    "No selectable text was found. Scanned PDFs need OCR before they can be indexed.");
        }
        if (chunks.size() > maxChunks) {
            throw new InvalidDocumentException(InvalidDocumentException.Reason.TOO_LARGE,
                    "The PDF produced " + chunks.size() + " chunks; the limit is " + maxChunks + ".");
        }

        List<float[]> vectors = embedAll(chunks, DocumentNames.title(name));

        IngestResult result = tx.execute(status -> {
            repository.lockName(name);
            // Postgres keeps microseconds; truncate so the response matches later reads.
            Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
            Optional<DocumentRecord> existing = repository.findByName(name);
            if (existing.isPresent()) {
                DocumentRecord previous = existing.get();
                DocumentRecord updated = new DocumentRecord(previous.id(), name, sha256, content.length,
                        pages.size(), chunks.size(), previous.createdAt(), now);
                repository.deleteChunks(previous.id());
                repository.update(updated);
                repository.insertChunks(updated.id(), chunks, vectors);
                return new IngestResult(updated, Outcome.REPLACED);
            }
            DocumentRecord created = new DocumentRecord(UUID.randomUUID(), name, sha256, content.length,
                    pages.size(), chunks.size(), now, now);
            repository.insert(created);
            repository.insertChunks(created.id(), chunks, vectors);
            return new IngestResult(created, Outcome.CREATED);
        });

        log.info("Indexed '{}' ({}): {} pages, {} chunks in {} ms", name, result.outcome(),
                pages.size(), chunks.size(), (System.nanoTime() - started) / 1_000_000);
        return result;
    }

    public List<DocumentRecord> list() {
        return repository.findAll();
    }

    public DocumentRecord get(UUID id) {
        return repository.findById(id)
                .orElseThrow(() -> new DocumentNotFoundException("No document with id " + id + "."));
    }

    public void delete(UUID id) {
        if (!repository.deleteById(id)) {
            throw new DocumentNotFoundException("No document with id " + id + ".");
        }
        log.info("Deleted document {}", id);
    }

    public void deleteByName(String name) {
        if (!repository.deleteByName(name)) {
            throw new DocumentNotFoundException("No document named '" + name + "'.");
        }
        log.info("Deleted document '{}'", name);
    }

    private List<float[]> embedAll(List<Chunk> chunks, String title) {
        List<CompletableFuture<float[]>> futures = new ArrayList<>(chunks.size());
        for (Chunk chunk : chunks) {
            futures.add(CompletableFuture.supplyAsync(
                    () -> embeddings.embedDocument(chunk.text(), title), embeddingExecutor));
        }
        List<float[]> vectors = new ArrayList<>(chunks.size());
        try {
            for (CompletableFuture<float[]> future : futures) {
                vectors.add(future.join());
            }
            return vectors;
        } catch (CompletionException | CancellationException e) {
            // Stop queued work for this upload; there's no point embedding the rest.
            futures.forEach(f -> f.cancel(false));
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException("Embedding failed", cause);
        }
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
