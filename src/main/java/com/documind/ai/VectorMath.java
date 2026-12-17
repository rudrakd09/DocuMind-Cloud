package com.documind.ai;

import java.util.List;

public final class VectorMath {

    private VectorMath() {}

    /**
     * Copies the values into a float array scaled to unit length. Gemini only
     * normalises its full 3072-dimension output, so truncated vectors need this.
     */
    public static float[] normalize(List<Float> values) {
        float[] vector = new float[values.size()];
        for (int i = 0; i < vector.length; i++) {
            Float v = values.get(i);
            if (v == null || !Float.isFinite(v)) {
                throw new IllegalArgumentException("Embedding contains a non-finite value at index " + i);
            }
            vector[i] = v;
        }
        return normalizeInPlace(vector);
    }

    public static float[] normalizeInPlace(float[] vector) {
        double sumOfSquares = 0;
        for (float v : vector) {
            sumOfSquares += (double) v * v;
        }
        if (sumOfSquares == 0) {
            throw new IllegalArgumentException("Embedding is a zero vector");
        }
        double norm = Math.sqrt(sumOfSquares);
        for (int i = 0; i < vector.length; i++) {
            vector[i] = (float) (vector[i] / norm);
        }
        return vector;
    }
}
