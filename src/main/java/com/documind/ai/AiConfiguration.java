package com.documind.ai;

import com.documind.config.DocuMindProperties;
import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

@Configuration(proxyBeanMethods = false)
public class AiConfiguration {

    private static final Logger log = LoggerFactory.getLogger(AiConfiguration.class);

    @Bean
    EmbeddingProvider embeddingProvider(DocuMindProperties properties) {
        DocuMindProperties.Ai ai = properties.ai();
        EmbeddingProvider provider = switch (ai.provider()) {
            case FAKE -> new FakeEmbeddingProvider(ai.embeddingDimensions());
            case VERTEX, GEMINI_API -> new GoogleEmbeddingProvider(
                    client(ai, ai.embeddingLocation()), ai.embeddingModel(),
                    locationLabel(ai, ai.embeddingLocation()), ai.embeddingDimensions());
        };
        log.info("Embeddings: {} via {} ({} dimensions)", provider.modelName(), ai.provider(), ai.embeddingDimensions());
        return provider;
    }

    @Bean
    AnswerGenerator answerGenerator(DocuMindProperties properties) {
        DocuMindProperties.Ai ai = properties.ai();
        AnswerGenerator generator = switch (ai.provider()) {
            case FAKE -> new FakeAnswerGenerator();
            case VERTEX, GEMINI_API -> new GoogleAnswerGenerator(
                    client(ai, ai.chatLocation()), ai.chatModel(),
                    locationLabel(ai, ai.chatLocation()), ai.temperature(), ai.thinkingLevel());
        };
        log.info("Answers: {} via {}", generator.modelName(), ai.provider());
        return generator;
    }

    /** Shared pool that caps concurrent embedding calls across all uploads, protecting the API quota. */
    @Bean(destroyMethod = "shutdownNow")
    ExecutorService embeddingExecutor(DocuMindProperties properties) {
        ThreadFactory threads = Thread.ofPlatform().name("embedding-", 0).daemon(true).factory();
        return Executors.newFixedThreadPool(properties.ai().embeddingConcurrency(), threads);
    }

    private static Client client(DocuMindProperties.Ai ai, String location) {
        HttpOptions httpOptions = HttpOptions.builder()
                .timeout(Math.toIntExact(ai.requestTimeout().toMillis()))
                .retryOptions(HttpRetryOptions.builder()
                        .attempts(ai.maxAttempts())
                        .initialDelay(1.0)
                        .maxDelay(30.0)
                        .httpStatusCodes(408, 429, 500, 502, 503, 504))
                .build();

        Client.Builder builder = Client.builder().httpOptions(httpOptions);
        if (ai.provider() == DocuMindProperties.Provider.GEMINI_API) {
            builder.apiKey(ai.apiKey());
        } else {
            builder.vertexAI(true).project(ai.project()).location(location);
        }
        return builder.build();
    }

    private static String locationLabel(DocuMindProperties.Ai ai, String location) {
        return ai.provider() == DocuMindProperties.Provider.GEMINI_API ? "Gemini API" : location;
    }
}
