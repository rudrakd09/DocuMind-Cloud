package com.documind.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * All application settings, bound from {@code documind.*} in application.yml.
 * Every value there can be overridden with an environment variable.
 */
@Validated
@ConfigurationProperties(prefix = "documind")
public record DocuMindProperties(
        @Valid @NotNull Ai ai,
        @Valid @NotNull Ingestion ingestion,
        @Valid @NotNull Retrieval retrieval,
        @Valid @NotNull Security security,
        @Valid @NotNull Cors cors
) {

    public enum Provider {
        /** Gemini on Vertex AI, authenticated with Application Default Credentials. */
        VERTEX,
        /** Gemini Developer API (AI Studio), authenticated with an API key. */
        GEMINI_API,
        /** Deterministic offline stand-in, for tests and UI work without cloud access. */
        FAKE
    }

    public record Ai(
            @NotNull Provider provider,
            String project,
            @NotBlank String embeddingLocation,
            @NotBlank String chatLocation,
            String apiKey,
            @NotBlank String embeddingModel,
            @Min(128) @Max(3072) int embeddingDimensions,
            @NotBlank String chatModel,
            Float temperature,
            String thinkingLevel,
            @Min(1) @Max(10) int maxAttempts,
            @NotNull @DurationUnit(ChronoUnit.SECONDS) Duration requestTimeout,
            @Min(1) @Max(32) int embeddingConcurrency
    ) {
        @AssertTrue(message = "documind.ai.project (GOOGLE_CLOUD_PROJECT) is required when the provider is VERTEX")
        public boolean isProjectPresentForVertex() {
            return provider != Provider.VERTEX || (project != null && !project.isBlank());
        }

        @AssertTrue(message = "documind.ai.api-key (GEMINI_API_KEY) is required when the provider is GEMINI_API")
        public boolean isApiKeyPresentForGeminiApi() {
            return provider != Provider.GEMINI_API || (apiKey != null && !apiKey.isBlank());
        }
    }

    public record Ingestion(
            @Min(200) @Max(8000) int chunkSize,
            @Min(0) int chunkOverlap,
            @Min(1) int maxPages,
            @Min(1) int maxChunks
    ) {
        @AssertTrue(message = "documind.ingestion.chunk-overlap must be smaller than half the chunk size")
        public boolean isOverlapSmallerThanHalfChunk() {
            return chunkOverlap * 2 < chunkSize;
        }
    }

    public record Retrieval(
            @Min(1) int defaultTopK,
            @Min(1) @Max(50) int maxTopK
    ) {}

    public record Security(String apiKey) {
        public boolean enabled() {
            return apiKey != null && !apiKey.isBlank();
        }
    }

    public record Cors(List<String> allowedOrigins) {
        public Cors {
            allowedOrigins = allowedOrigins == null
                    ? List.of()
                    : allowedOrigins.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
    }
}
