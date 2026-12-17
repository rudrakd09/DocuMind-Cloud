package com.documind.ai;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class FakeProvidersTest {

    private final FakeEmbeddingProvider embeddings = new FakeEmbeddingProvider(256);

    @Test
    void producesUnitLengthVectorsOfTheConfiguredSize() {
        float[] vector = embeddings.embedDocument("SHA-256 hashing speed", "Lab");

        assertThat(vector).hasSize(256);
        assertThat(norm(vector)).isCloseTo(1.0, within(1e-5));
        assertThat(norm(embeddings.embedQuery("?!"))).isCloseTo(1.0, within(1e-5));
    }

    @Test
    void ranksTextWithSharedWordsAsMoreSimilar() {
        float[] query = embeddings.embedQuery("which hash function was fastest");
        float[] related = embeddings.embedDocument("FarmHash was the fastest hash function in the test", "Lab");
        float[] unrelated = embeddings.embedDocument("The weather in Vadodara is warm in October", "Lab");

        assertThat(dot(query, related)).isGreaterThan(dot(query, unrelated));
    }

    @Test
    void extractiveAnswerCitesEveryPassage() {
        String answer = new FakeAnswerGenerator().generate("q", List.of(
                new Passage(1, "a.pdf", 1, 1, "First passage."),
                new Passage(2, "b.pdf", 2, 3, "Second passage.")));

        assertThat(answer).contains("First passage. [1]").contains("Second passage. [2]");
    }

    @Test
    void promptNumbersSourcesWithPages() {
        String prompt = PromptBuilder.userPrompt(" What is fastest? ", List.of(
                new Passage(1, "Lab8.pdf", 4, 5, "FarmHash.")));

        assertThat(prompt).isEqualTo("Sources:\n\n[1] Lab8.pdf, pages 4-5\nFarmHash.\n\nQuestion: What is fastest?");
    }

    private static double norm(float[] v) {
        return Math.sqrt(dot(v, v));
    }

    private static double dot(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += (double) a[i] * b[i];
        }
        return sum;
    }
}
