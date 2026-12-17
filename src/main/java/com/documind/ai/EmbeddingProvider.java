package com.documind.ai;

/**
 * Turns text into unit-length vectors. Documents and queries are embedded with
 * different task types because asymmetric retrieval models score better that way.
 */
public interface EmbeddingProvider {

    float[] embedDocument(String text, String documentTitle);

    float[] embedQuery(String text);

    int dimensions();

    String modelName();
}
