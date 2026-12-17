package com.documind.ai;

import java.util.List;

/** Writes an answer to a question using only the supplied passages. */
public interface AnswerGenerator {

    String generate(String question, List<Passage> passages);

    String modelName();
}
