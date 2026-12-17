package com.documind;

import com.documind.ai.AiServiceException;
import com.documind.ai.EmbeddingProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The whole stack against a real pgvector database, with the offline AI provider. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class DocuMindIntegrationTest {

    private static final String HASHING = "Hash functions such as SHA-256 and MD5 turn input bytes into a fixed digest.";
    private static final String TIMING = "Timing used the perf_counter_ns clock with twenty readings per hash and warm-up calls.";
    private static final String RESULTS = "FarmHash was the fastest, CityHash second, and Whirlpool the slowest overall.";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper json;

    @MockitoSpyBean
    EmbeddingProvider embeddings;

    @BeforeEach
    void emptyTheIndex() {
        jdbc.update("DELETE FROM documents");
    }

    @Test
    void uploadsAnswersAndDeletes() throws Exception {
        JsonNode created = body(upload("Lab8.pdf", TestPdfs.withPages(HASHING, TIMING, RESULTS))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andExpect(jsonPath("$.document.pageCount").value(3)));
        String id = created.at("/document/id").asText();

        assertThat(chunkRows(id)).isEqualTo(created.at("/document/chunkCount").asInt());
        mvc.perform(get("/api/documents"))
                .andExpect(jsonPath("$[0].name").value("Lab8.pdf"))
                .andExpect(jsonPath("$[0].id").value(id));

        JsonNode answer = body(ask("{\"question\":\"Which clock was used for timing the readings?\",\"topK\":1}")
                .andExpect(status().isOk()));
        assertThat(answer.at("/sources/0/documentName").asText()).isEqualTo("Lab8.pdf");
        assertThat(answer.at("/sources/0/text").asText()).contains("perf_counter_ns");
        assertThat(answer.at("/answer").asText()).contains("[1]");

        mvc.perform(delete("/api/documents/" + id)).andExpect(status().isNoContent());
        assertThat(chunkRows(id)).isZero();
        mvc.perform(delete("/api/documents/" + id)).andExpect(status().isNotFound());
    }

    @Test
    void recordsWhichPagesEachChunkCameFrom() throws Exception {
        String id = body(upload("pages.pdf", TestPdfs.withPages(HASHING, TIMING, RESULTS))).at("/document/id").asText();

        JsonNode answer = body(ask("{\"question\":\"FarmHash fastest Whirlpool slowest\",\"topK\":1}"));
        assertThat(answer.at("/sources/0/pageStart").asInt()).isLessThanOrEqualTo(3);
        assertThat(answer.at("/sources/0/pageEnd").asInt()).isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "SELECT max(page_end) FROM document_chunks WHERE document_id = ?::uuid", Integer.class, id)).isEqualTo(3);
    }

    @Test
    void reuploadingTheSameFileIsANoOpAndADifferentNameIsAConflict() throws Exception {
        byte[] pdf = TestPdfs.withPages(HASHING);
        upload("Lab8.pdf", pdf).andExpect(status().isCreated());

        upload("Lab8.pdf", pdf).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UNCHANGED"));
        upload("Copy of Lab8.pdf", pdf)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.existingDocumentName").value("Lab8.pdf"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM documents", Integer.class)).isEqualTo(1);
    }

    @Test
    void replacingADocumentLeavesNoStaleChunks() throws Exception {
        JsonNode first = body(upload("report.pdf", TestPdfs.withPages(longText(40), longText(40), longText(40))));
        String id = first.at("/document/id").asText();
        int firstCount = first.at("/document/chunkCount").asInt();

        JsonNode second = body(upload("report.pdf", TestPdfs.withPages(RESULTS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REPLACED")));

        assertThat(second.at("/document/id").asText()).isEqualTo(id);
        assertThat(second.at("/document/createdAt").asText()).isEqualTo(first.at("/document/createdAt").asText());
        assertThat(second.at("/document/chunkCount").asInt()).isEqualTo(1).isLessThan(firstCount);
        assertThat(chunkRows(id)).isEqualTo(1);
    }

    @Test
    void aFailedReplacementKeepsThePreviousVersion() throws Exception {
        String id = body(upload("report.pdf", TestPdfs.withPages(HASHING))).at("/document/id").asText();
        failEmbeddingOnCall(2);

        upload("report.pdf", TestPdfs.withPages(longText(30), longText(30)))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("AI_UNAVAILABLE"));

        assertThat(chunkRows(id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT content FROM document_chunks WHERE document_id = ?::uuid", String.class, id))
                .isEqualTo(HASHING);
    }

    @Test
    void aFailedFirstUploadStoresNothing() throws Exception {
        failEmbeddingOnCall(3);

        upload("new.pdf", TestPdfs.withPages(longText(30), longText(30))).andExpect(status().isBadGateway());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM documents", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunks", Integer.class)).isZero();
    }

    @Test
    void rejectsScannedPdfsWithoutText() throws Exception {
        upload("scan.pdf", TestPdfs.blankPages(2))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("NO_TEXT"));
    }

    @Test
    void canRestrictQuestionsToChosenDocuments() throws Exception {
        upload("hashing.pdf", TestPdfs.withPages(HASHING, RESULTS));
        String timingId = body(upload("timing.pdf", TestPdfs.withPages(TIMING))).at("/document/id").asText();

        JsonNode answer = body(ask("{\"question\":\"FarmHash fastest\",\"topK\":5,\"documentIds\":[\"" + timingId + "\"]}"));

        assertThat(answer.at("/sources")).isNotEmpty();
        answer.at("/sources").forEach(s -> assertThat(s.at("/documentName").asText()).isEqualTo("timing.pdf"));
    }

    @Test
    void explainsWhenThereIsNothingToSearch() throws Exception {
        ask("{\"question\":\"anything\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value("There are no documents yet. Upload a PDF, then ask again."))
                .andExpect(jsonPath("$.sources").isEmpty());
    }

    private void failEmbeddingOnCall(int failingCall) {
        AtomicInteger calls = new AtomicInteger();
        doAnswer(invocation -> {
            if (calls.incrementAndGet() == failingCall) {
                throw new AiServiceException(AiServiceException.Kind.UNAVAILABLE, "Simulated outage");
            }
            return invocation.callRealMethod();
        }).when(embeddings).embedDocument(anyString(), anyString());
    }

    private ResultActions upload(String name, byte[] pdf) throws Exception {
        return mvc.perform(multipart("/api/documents").file(new MockMultipartFile("file", name, "application/pdf", pdf)));
    }

    private ResultActions ask(String body) throws Exception {
        return mvc.perform(post("/api/ask").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private int chunkRows(String documentId) {
        return jdbc.queryForObject("SELECT count(*) FROM document_chunks WHERE document_id = ?::uuid",
                Integer.class, documentId);
    }

    private static String longText(int sentences) {
        return IntStream.range(0, sentences)
                .mapToObj(i -> "Measurement " + i + " repeats the benchmark with a different seed value.")
                .collect(Collectors.joining(" "));
    }
}
