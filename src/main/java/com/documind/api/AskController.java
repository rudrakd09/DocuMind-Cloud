package com.documind.api;

import com.documind.config.DocuMindProperties;
import com.documind.qa.QuestionService;
import com.documind.qa.QuestionService.Source;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class AskController {

    public record AskRequest(
            @NotBlank(message = "Question must not be empty.")
            @Size(max = 2000, message = "Question must be at most 2000 characters.")
            String question,
            @Min(value = 1, message = "topK must be at least 1.")
            Integer topK,
            @Size(max = 100, message = "Select at most 100 documents.")
            List<UUID> documentIds
    ) {}

    public record AskResponse(String question, String answer, List<Source> sources) {}

    private final QuestionService questions;
    private final DocuMindProperties.Retrieval retrieval;

    public AskController(QuestionService questions, DocuMindProperties properties) {
        this.questions = questions;
        this.retrieval = properties.retrieval();
    }

    @PostMapping("/ask")
    public AskResponse ask(@Valid @RequestBody AskRequest request) {
        int topK = request.topK() == null ? retrieval.defaultTopK() : request.topK();
        if (topK > retrieval.maxTopK()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "topK must be at most " + retrieval.maxTopK() + ".");
        }
        String question = request.question().strip();
        QuestionService.Answer answer = questions.ask(question, topK, request.documentIds());
        return new AskResponse(question, answer.answer(), answer.sources());
    }
}
