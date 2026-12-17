package com.documind.ai;

import com.google.genai.Client;
import com.google.genai.errors.ApiException;
import com.google.genai.errors.GenAiIOException;
import com.google.genai.types.Content;
import com.google.genai.types.FinishReason;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.GenerateContentResponsePromptFeedback;
import com.google.genai.types.Part;
import com.google.genai.types.ThinkingConfig;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public final class GoogleAnswerGenerator implements AnswerGenerator, AutoCloseable {

    private static final Set<FinishReason.Known> BLOCKED_REASONS = EnumSet.of(
            FinishReason.Known.SAFETY,
            FinishReason.Known.BLOCKLIST,
            FinishReason.Known.PROHIBITED_CONTENT,
            FinishReason.Known.SPII,
            FinishReason.Known.RECITATION);

    private final Client client;
    private final String model;
    private final String location;
    private final GenerateContentConfig config;

    public GoogleAnswerGenerator(Client client, String model, String location,
                                 Float temperature, String thinkingLevel) {
        this.client = client;
        this.model = model;
        this.location = location;

        // Gemini 3 models are tuned for their default temperature, so we only override it on request.
        GenerateContentConfig.Builder builder = GenerateContentConfig.builder()
                .systemInstruction(Content.fromParts(Part.fromText(PromptBuilder.SYSTEM_INSTRUCTION)))
                .candidateCount(1);
        if (temperature != null) {
            builder.temperature(temperature);
        }
        if (thinkingLevel != null && !thinkingLevel.isBlank()) {
            builder.thinkingConfig(ThinkingConfig.builder().thinkingLevel(thinkingLevel.trim().toUpperCase()).build());
        }
        this.config = builder.build();
    }

    @Override
    public String generate(String question, List<Passage> passages) {
        GenerateContentResponse response;
        try {
            response = client.models.generateContent(model, PromptBuilder.userPrompt(question, passages), config);
        } catch (ApiException e) {
            throw AiServiceException.from(e, model, location);
        } catch (GenAiIOException e) {
            throw new AiServiceException(AiServiceException.Kind.UNAVAILABLE,
                    "Could not reach the answer model: " + e.getMessage(), e);
        }

        // Check why generation stopped before reading text(): the SDK throws on unexpected reasons.
        boolean promptBlocked = response.promptFeedback().flatMap(GenerateContentResponsePromptFeedback::blockReason).isPresent();
        FinishReason.Known reason = response.finishReason().knownEnum();
        if (promptBlocked || BLOCKED_REASONS.contains(reason)) {
            throw new AiServiceException(AiServiceException.Kind.BLOCKED,
                    "The model declined to answer this question (" + (promptBlocked ? "prompt blocked" : reason) + ").");
        }

        String text;
        try {
            text = response.text();
        } catch (IllegalArgumentException e) {
            throw new AiServiceException(AiServiceException.Kind.INVALID_RESPONSE,
                    "The model stopped unexpectedly (" + reason + ").", e);
        }
        if (text == null || text.isBlank()) {
            throw new AiServiceException(AiServiceException.Kind.INVALID_RESPONSE,
                    "The model returned an empty answer (finish reason " + reason + ").");
        }
        return text.strip();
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
