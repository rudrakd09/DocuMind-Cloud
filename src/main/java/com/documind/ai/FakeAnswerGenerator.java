package com.documind.ai;

import java.util.List;

/** Offline answer generator: quotes the best passages instead of writing prose. */
public final class FakeAnswerGenerator implements AnswerGenerator {

    private static final int EXCERPT_LENGTH = 220;

    @Override
    public String generate(String question, List<Passage> passages) {
        StringBuilder answer = new StringBuilder(
                "Offline mode is on, so this reply quotes the closest passages instead of using a model.\n\n");
        for (Passage p : passages) {
            answer.append("- ").append(excerpt(p.text())).append(" [").append(p.number()).append("]\n");
        }
        return answer.toString().strip();
    }

    private static String excerpt(String text) {
        String flat = text.replaceAll("\\s+", " ").strip();
        if (flat.length() <= EXCERPT_LENGTH) {
            return flat;
        }
        int cut = flat.lastIndexOf(' ', EXCERPT_LENGTH);
        return flat.substring(0, cut > 0 ? cut : EXCERPT_LENGTH) + "...";
    }

    @Override
    public String modelName() {
        return "fake-extractive";
    }
}
