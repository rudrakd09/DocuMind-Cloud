package com.documind.ai;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bag-of-words feature hashing. Texts that share words land close together, which
 * is enough to exercise retrieval end to end without calling a real model.
 */
public final class FakeEmbeddingProvider implements EmbeddingProvider {

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");

    private final int dimensions;

    public FakeEmbeddingProvider(int dimensions) {
        this.dimensions = dimensions;
    }

    @Override
    public float[] embedDocument(String text, String documentTitle) {
        return embed(text);
    }

    @Override
    public float[] embedQuery(String text) {
        return embed(text);
    }

    private float[] embed(String text) {
        float[] vector = new float[dimensions];
        Matcher words = WORD.matcher(text.toLowerCase(Locale.ROOT));
        boolean any = false;
        while (words.find()) {
            String word = words.group();
            if (word.length() < 2) {
                continue;
            }
            int hash = mix(word.hashCode());
            vector[Math.floorMod(hash, dimensions)] += (hash & 0x4000_0000) == 0 ? 1f : -1f;
            any = true;
        }
        if (!any) {
            vector[0] = 1f;
        }
        try {
            return VectorMath.normalizeInPlace(vector);
        } catch (IllegalArgumentException cancelledOut) {
            vector[0] = 1f;
            return vector;
        }
    }

    private static int mix(int h) {
        h ^= h >>> 16;
        h *= 0x85ebca6b;
        h ^= h >>> 13;
        h *= 0xc2b2ae35;
        h ^= h >>> 16;
        return h;
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    @Override
    public String modelName() {
        return "fake-hashing-embedding";
    }
}
