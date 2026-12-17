package com.documind.ai;

import com.google.genai.Client;
import com.google.genai.errors.ApiException;
import com.google.genai.errors.GenAiIOException;
import com.google.genai.types.ContentEmbedding;
import com.google.genai.types.EmbedContentConfig;
import com.google.genai.types.EmbedContentResponse;

import java.util.List;

/**
 * Embeddings from a Gemini embedding model. The model supports Matryoshka truncation,
 * so we request exactly the dimension the database column was created with.
 */
public final class GoogleEmbeddingProvider implements EmbeddingProvider, AutoCloseable {

    private final Client client;
    private final String model;
    private final String location;
    private final int dimensions;

    public GoogleEmbeddingProvider(Client client, String model, String location, int dimensions) {
        this.client = client;
        this.model = model;
        this.location = location;
        this.dimensions = dimensions;
    }

    @Override
    public float[] embedDocument(String text, String documentTitle) {
        return embed(text, "RETRIEVAL_DOCUMENT", documentTitle);
    }

    @Override
    public float[] embedQuery(String text) {
        return embed(text, "RETRIEVAL_QUERY", null);
    }

    private float[] embed(String text, String taskType, String title) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Text to embed must not be blank");
        }
        EmbedContentConfig.Builder config = EmbedContentConfig.builder()
                .taskType(taskType)
                .outputDimensionality(dimensions);
        if (title != null && !title.isBlank()) {
            config.title(title);
        }

        EmbedContentResponse response;
        try {
            response = client.models.embedContent(model, text, config.build());
        } catch (ApiException e) {
            throw AiServiceException.from(e, model, location);
        } catch (GenAiIOException e) {
            throw new AiServiceException(AiServiceException.Kind.UNAVAILABLE,
                    "Could not reach the embedding service: " + e.getMessage(), e);
        }

        List<Float> values = response.embeddings()
                .flatMap(list -> list.stream().findFirst())
                .flatMap(ContentEmbedding::values)
                .orElseThrow(() -> new AiServiceException(AiServiceException.Kind.INVALID_RESPONSE,
                        "The embedding service returned no vector"));

        if (values.size() != dimensions) {
            throw new AiServiceException(AiServiceException.Kind.INVALID_RESPONSE,
                    "Expected a " + dimensions + "-dimension embedding from " + model
                            + " but received " + values.size());
        }
        return VectorMath.normalize(values);
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    @Override
    public String modelName() {
        return model;
    }

    @Override
    public void close() {
        client.close();
    }
}
