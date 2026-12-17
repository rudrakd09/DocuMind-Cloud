package com.documind.api;

import com.documind.ai.AiServiceException;
import com.documind.document.DocumentRecord;
import com.documind.document.DocumentService;
import com.documind.document.DocumentService.IngestResult;
import com.documind.document.DocumentService.Outcome;
import com.documind.document.DuplicateDocumentException;
import com.documind.document.InvalidDocumentException;
import com.documind.qa.QuestionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest
@ActiveProfiles("test")
class ApiWebTest {

    private static final DocumentRecord DOC = new DocumentRecord(
            UUID.fromString("7f1c1f8e-4a5b-4c37-9a51-0c2b3d4e5f60"), "Lab8.pdf", "ab".repeat(32),
            1024, 7, 15, Instant.parse("2026-10-21T10:00:00Z"), Instant.parse("2026-10-21T10:00:00Z"));

    private static final MockMultipartFile PDF =
            new MockMultipartFile("file", "Lab8.pdf", "application/pdf", "%PDF-1.7".getBytes());

    @Autowired
    MockMvc mvc;

    @MockitoBean
    DocumentService documents;

    @MockitoBean
    QuestionService questions;

    @Test
    void healthIsPublicAndDescribesTheServer() throws Exception {
        mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.authRequired").value(false))
                .andExpect(jsonPath("$.maxUploadBytes").value(25 * 1024 * 1024));
    }

    @Test
    void newUploadsReturnCreatedWithALocation() throws Exception {
        given(documents.ingest(eq("Lab8.pdf"), any())).willReturn(new IngestResult(DOC, Outcome.CREATED));

        mvc.perform(multipart("/api/documents").file(PDF))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/documents/" + DOC.id()))
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andExpect(jsonPath("$.document.chunkCount").value(15))
                .andExpect(jsonPath("$.document.sha256").doesNotExist());
    }

    @Test
    void repeatUploadsReturnOkOnTheLegacyPath() throws Exception {
        given(documents.ingest(eq("Lab8.pdf"), any())).willReturn(new IngestResult(DOC, Outcome.UNCHANGED));

        mvc.perform(multipart("/api/documents/upload").file(PDF))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNCHANGED"));
    }

    @Test
    void invalidFilesBecomeProblemResponses() throws Exception {
        given(documents.ingest(anyString(), any())).willThrow(
                new InvalidDocumentException(InvalidDocumentException.Reason.ENCRYPTED, "The PDF is password-protected."));

        mvc.perform(multipart("/api/documents").file(PDF))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(header().string("Content-Type", MediaType.APPLICATION_PROBLEM_JSON_VALUE))
                .andExpect(jsonPath("$.detail").value("The PDF is password-protected."))
                .andExpect(jsonPath("$.code").value("ENCRYPTED"));
    }

    @Test
    void duplicatesPointAtTheExistingDocument() throws Exception {
        given(documents.ingest(anyString(), any())).willThrow(new DuplicateDocumentException(DOC));

        mvc.perform(multipart("/api/documents").file(PDF))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.existingDocumentName").value("Lab8.pdf"))
                .andExpect(jsonPath("$.code").value("DUPLICATE_DOCUMENT"));
    }

    @Test
    void missingFilePartIsABadRequest() throws Exception {
        mvc.perform(multipart("/api/documents"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    void deleteReturnsNoContent() throws Exception {
        mvc.perform(delete("/api/documents/" + DOC.id())).andExpect(status().isNoContent());
        mvc.perform(delete("/api/documents").param("name", "Lab8.pdf")).andExpect(status().isNoContent());
    }

    @Test
    void askReturnsTheAnswerAndSources() throws Exception {
        given(questions.ask(eq("Which was fastest?"), eq(5), any())).willReturn(new QuestionService.Answer(
                "FarmHash [1].",
                List.of(new QuestionService.Source(1, DOC.id(), "Lab8.pdf", 4, 4, 0.81, "FarmHash 0.908 us"))));

        mvc.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"  Which was fastest?  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.question").value("Which was fastest?"))
                .andExpect(jsonPath("$.answer").value("FarmHash [1]."))
                .andExpect(jsonPath("$.sources[0].pageStart").value(4));
    }

    @Test
    void askValidatesInput() throws Exception {
        mvc.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON).content("{\"question\":\" \",\"topK\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.question").value("Question must not be empty."))
                .andExpect(jsonPath("$.errors.topK").exists());

        mvc.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"x\",\"topK\":11}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("topK must be at most 10."));

        verifyNoInteractions(questions);
    }

    @Test
    void rateLimitsAskTheClientToRetryLater() throws Exception {
        given(questions.ask(anyString(), anyInt(), any())).willThrow(
                new AiServiceException(AiServiceException.Kind.RATE_LIMITED, "Slow down."));

        mvc.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"x\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "30"))
                .andExpect(jsonPath("$.code").value("AI_RATE_LIMITED"));
    }

    @Test
    void unexpectedErrorsDoNotLeakDetails() throws Exception {
        given(questions.ask(anyString(), anyInt(), any())).willThrow(new IllegalStateException("password=hunter2"));

        mvc.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"x\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.detail").value("Something went wrong on the server."));
    }

    @Test
    void allowsTheViteDevServerOrigin() throws Exception {
        mvc.perform(options("/api/documents")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));

        mvc.perform(options("/api/documents")
                        .header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden());
    }
}
