package com.documind.qa;

import com.documind.ai.AnswerGenerator;
import com.documind.ai.EmbeddingProvider;
import com.documind.ai.Passage;
import com.documind.document.ChunkMatch;
import com.documind.document.DocumentNotFoundException;
import com.documind.document.DocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class QuestionService {

    private static final Logger log = LoggerFactory.getLogger(QuestionService.class);

    static final String NO_DOCUMENTS = "There are no documents yet. Upload a PDF, then ask again.";
    static final String NO_MATCHES = "I couldn't find anything in the selected documents related to that question.";

    public record Source(int number, UUID documentId, String documentName, int pageStart, int pageEnd,
                         double score, String text) {}

    public record Answer(String answer, List<Source> sources) {}

    private final DocumentRepository repository;
    private final EmbeddingProvider embeddings;
    private final AnswerGenerator generator;

    public QuestionService(DocumentRepository repository, EmbeddingProvider embeddings, AnswerGenerator generator) {
        this.repository = repository;
        this.embeddings = embeddings;
        this.generator = generator;
    }

    public Answer ask(String question, int topK, List<UUID> documentIds) {
        List<UUID> filter = documentIds == null ? List.of() : documentIds.stream().distinct().toList();
        if (!filter.isEmpty()) {
            if (repository.countExisting(filter) != filter.size()) {
                throw new DocumentNotFoundException("One or more of the selected documents no longer exist.");
            }
        } else if (repository.countDocuments() == 0) {
            return new Answer(NO_DOCUMENTS, List.of());
        }

        long started = System.nanoTime();
        List<ChunkMatch> matches = repository.search(embeddings.embedQuery(question), topK, filter);
        if (matches.isEmpty()) {
            return new Answer(NO_MATCHES, List.of());
        }

        List<Passage> passages = new ArrayList<>(matches.size());
        List<Source> sources = new ArrayList<>(matches.size());
        for (int i = 0; i < matches.size(); i++) {
            ChunkMatch m = matches.get(i);
            int number = i + 1;
            passages.add(new Passage(number, m.documentName(), m.pageStart(), m.pageEnd(), m.content()));
            sources.add(new Source(number, m.documentId(), m.documentName(), m.pageStart(), m.pageEnd(),
                    Math.round(m.score() * 1000) / 1000.0, m.content()));
        }

        String answer = generator.generate(question, passages);
        log.info("Answered with {} sources in {} ms", sources.size(), (System.nanoTime() - started) / 1_000_000);
        return new Answer(answer, sources);
    }
}
