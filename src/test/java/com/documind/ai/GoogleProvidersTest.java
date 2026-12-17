package com.documind.ai;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * Runs the real Gen AI SDK against a local stub server, so request shape, response
 * parsing and error mapping are checked without Google Cloud credentials.
 */
class GoogleProvidersTest {

    record Recorded(String path, String body) {}

    record Reply(int status, String body) {}

    private HttpServer server;
    private final List<Recorded> requests = new CopyOnWriteArrayList<>();
    private final Deque<Reply> replies = new ArrayDeque<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private synchronized void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(new Recorded(exchange.getRequestURI().getPath(), body));
        Reply reply = replies.size() > 1 ? replies.poll() : replies.peek();
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(reply.status(), bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private void reply(int status, String body) {
        replies.add(new Reply(status, body));
    }

    private Client vertexClient(int attempts) {
        return Client.builder()
                .vertexAI(true)
                .project("test-project")
                .location("us-central1")
                .credentials(GoogleCredentials.create(new AccessToken("test-token", new Date(Long.MAX_VALUE))))
                .httpOptions(httpOptions(attempts))
                .build();
    }

    private Client apiKeyClient() {
        return Client.builder().apiKey("test-key").httpOptions(httpOptions(1)).build();
    }

    private HttpOptions httpOptions(int attempts) {
        return HttpOptions.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/")
                .retryOptions(HttpRetryOptions.builder()
                        .attempts(attempts).initialDelay(0.01).maxDelay(0.05).jitter(0.0)
                        .httpStatusCodes(429, 503))
                .build();
    }

    @Test
    void vertexEmbeddingAsksForTheConfiguredSizeAndNormalizes() {
        reply(200, """
                {"predictions":[{"embeddings":{"values":[3.0,4.0,0.0,0.0],"statistics":{"token_count":4,"truncated":false}}}]}
                """);
        GoogleEmbeddingProvider provider = new GoogleEmbeddingProvider(vertexClient(1), "gemini-embedding-001", "us-central1", 4);

        float[] vector = provider.embedDocument("FarmHash is fast.", "Lab8");

        assertThat(vector[0]).isCloseTo(0.6f, within(1e-6f));
        assertThat(vector[1]).isCloseTo(0.8f, within(1e-6f));
        Recorded request = requests.get(0);
        assertThat(request.path()).endsWith(
                "/projects/test-project/locations/us-central1/publishers/google/models/gemini-embedding-001:predict");
        assertThat(request.body())
                .contains("RETRIEVAL_DOCUMENT")
                .contains("\"title\":\"Lab8\"")
                .contains("\"outputDimensionality\":4")
                .contains("FarmHash is fast.");
    }

    @Test
    void geminiApiEmbeddingUsesTheQueryTaskType() {
        reply(200, """
                {"embeddings":[{"values":[0.0,0.0,2.0,0.0]}]}
                """);
        GoogleEmbeddingProvider provider = new GoogleEmbeddingProvider(apiKeyClient(), "gemini-embedding-001", "Gemini API", 4);

        float[] vector = provider.embedQuery("which hash is fastest?");

        assertThat(vector).containsExactly(0f, 0f, 1f, 0f);
        assertThat(requests.get(0).path()).endsWith("models/gemini-embedding-001:batchEmbedContents");
        assertThat(requests.get(0).body()).contains("RETRIEVAL_QUERY").contains("\"outputDimensionality\":4");
    }

    @Test
    void rejectsEmbeddingsOfTheWrongSize() {
        reply(200, """
                {"predictions":[{"embeddings":{"values":[1.0,2.0,3.0]}}]}
                """);
        GoogleEmbeddingProvider provider = new GoogleEmbeddingProvider(vertexClient(1), "gemini-embedding-001", "us-central1", 4);

        assertThatThrownBy(() -> provider.embedQuery("hello"))
                .isInstanceOf(AiServiceException.class)
                .hasMessageContaining("Expected a 4-dimension embedding")
                .extracting(e -> ((AiServiceException) e).kind())
                .isEqualTo(AiServiceException.Kind.INVALID_RESPONSE);
    }

    @Test
    void answerSendsTheSystemInstructionAndReturnsText() {
        reply(200, """
                {"candidates":[{"content":{"role":"model","parts":[{"text":"FarmHash was fastest [1]."}]},"finishReason":"STOP"}]}
                """);
        GoogleAnswerGenerator generator = new GoogleAnswerGenerator(vertexClient(1), "gemini-test", "global", null, "low");

        String answer = generator.generate("Which was fastest?",
                List.of(new Passage(1, "Lab8.pdf", 4, 4, "FarmHash took 0.908 us.")));

        assertThat(answer).isEqualTo("FarmHash was fastest [1].");
        Recorded request = requests.get(0);
        assertThat(request.path()).endsWith("/models/gemini-test:generateContent");
        assertThat(request.body())
                .contains("You are DocuMind")
                .contains("[1] Lab8.pdf, page 4")
                .contains("\"thinkingLevel\":\"LOW\"")
                .doesNotContain("temperature");
    }

    @Test
    void mapsMissingModelsToAHelpfulError() {
        reply(404, """
                {"error":{"code":404,"message":"Publisher Model was not found","status":"NOT_FOUND"}}
                """);
        GoogleAnswerGenerator generator = new GoogleAnswerGenerator(vertexClient(1), "gemini-2.5-flash", "us-central1", null, null);

        assertThatThrownBy(() -> generator.generate("q", List.of(new Passage(1, "a.pdf", 1, 1, "text"))))
                .isInstanceOf(AiServiceException.class)
                .hasMessageContaining("gemini-2.5-flash")
                .hasMessageContaining("retired")
                .extracting(e -> ((AiServiceException) e).kind())
                .isEqualTo(AiServiceException.Kind.MODEL_NOT_FOUND);
    }

    @Test
    void retriesRateLimitsBeforeGivingUp() {
        String quota = """
                {"error":{"code":429,"message":"Quota exceeded","status":"RESOURCE_EXHAUSTED"}}
                """;
        reply(429, quota);
        reply(200, """
                {"predictions":[{"embeddings":{"values":[1.0,0.0,0.0,0.0]}}]}
                """);
        GoogleEmbeddingProvider provider = new GoogleEmbeddingProvider(vertexClient(3), "gemini-embedding-001", "us-central1", 4);

        assertThat(provider.embedQuery("hello")).containsExactly(1f, 0f, 0f, 0f);
        assertThat(requests).hasSize(2);

        replies.clear();
        requests.clear();
        reply(429, quota);
        assertThatThrownBy(() -> provider.embedQuery("hello"))
                .isInstanceOf(AiServiceException.class)
                .extracting(e -> ((AiServiceException) e).kind())
                .isEqualTo(AiServiceException.Kind.RATE_LIMITED);
        assertThat(requests).hasSize(3);
    }

    @Test
    void reportsBlockedAnswers() {
        reply(200, """
                {"candidates":[{"finishReason":"SAFETY"}]}
                """);
        GoogleAnswerGenerator generator = new GoogleAnswerGenerator(vertexClient(1), "gemini-test", "global", 0.2f, null);

        assertThatThrownBy(() -> generator.generate("q", List.of(new Passage(1, "a.pdf", 1, 1, "text"))))
                .isInstanceOf(AiServiceException.class)
                .extracting(e -> ((AiServiceException) e).kind())
                .isEqualTo(AiServiceException.Kind.BLOCKED);
        assertThat(requests.get(0).body()).contains("\"temperature\":0.2");
    }
}
