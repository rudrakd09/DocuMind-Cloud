package com.documind.document;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class TextChunkerTest {

    private final TextChunker chunker = new TextChunker(200, 40);

    @Test
    void returnsNothingForEmptyPages() {
        assertThat(chunker.chunk(List.of())).isEmpty();
        assertThat(chunker.chunk(List.of("", "   ", "\n\n"))).isEmpty();
    }

    @Test
    void keepsShortTextAsOneChunk() {
        List<Chunk> chunks = chunker.chunk(List.of("A short page."));

        assertThat(chunks).containsExactly(new Chunk(0, 1, 1, "A short page."));
    }

    @Test
    void splitsLongTextOnWordBoundariesWithinTheSizeLimit() {
        String text = sentences(60);
        List<Chunk> chunks = chunker.chunk(List.of(text));

        assertThat(chunks).hasSizeGreaterThan(5);
        for (Chunk chunk : chunks) {
            assertThat(chunk.text().length()).isLessThanOrEqualTo(200);
            assertThat(chunk.text()).doesNotStartWith(" ").doesNotEndWith(" ");
            assertWholeWords(text, chunk.text());
        }
        assertThat(chunks).extracting(Chunk::index)
                .containsExactlyElementsOf(IntStream.range(0, chunks.size()).boxed().toList());
    }

    @Test
    void prefersSentenceEndsAndOverlapsNeighbours() {
        List<Chunk> chunks = chunker.chunk(List.of(sentences(30)));

        for (int i = 0; i < chunks.size() - 1; i++) {
            assertThat(chunks.get(i).text()).endsWith(".");
            String next = chunks.get(i + 1).text();
            String firstSentenceOfNext = next.substring(0, next.indexOf('.') + 1);
            assertThat(chunks.get(i).text()).contains(firstSentenceOfNext);
        }
    }

    @Test
    void coversEveryWordOfTheInput() {
        String text = sentences(45);
        String joined = chunker.chunk(List.of(text)).stream().map(Chunk::text).collect(Collectors.joining(" "));

        Arrays.stream(text.split("\\s+")).forEach(word -> assertThat(joined).contains(word));
    }

    @Test
    void prefersParagraphBreaks() {
        String first = "First paragraph talks about hashing and nothing else at all here";
        String second = "Second paragraph talks about timing measurements and their noise";
        List<Chunk> chunks = new TextChunker(100, 0).chunk(List.of(first + "\n\n" + second + " " + second));

        assertThat(chunks.get(0).text()).isEqualTo(first);
    }

    @Test
    void tracksPagesIncludingChunksThatSpanABreak() {
        List<Chunk> chunks = new TextChunker(500, 0).chunk(List.of("Alpha on page one.", "", "Gamma on page three."));

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).pageStart()).isEqualTo(1);
        assertThat(chunks.get(0).pageEnd()).isEqualTo(3);

        List<Chunk> separate = new TextChunker(200, 0).chunk(List.of(sentences(10), "", sentences(10)));
        assertThat(separate.get(0).pageStart()).isEqualTo(1);
        assertThat(separate.get(separate.size() - 1).pageEnd()).isEqualTo(3);
        assertThat(separate).allSatisfy(c -> assertThat(c.pageStart()).isIn(1, 3));
    }

    @Test
    void cutsUnbrokenTextAtTheHardLimit() {
        String unbroken = "x".repeat(450);
        List<Chunk> chunks = new TextChunker(200, 0).chunk(List.of(unbroken));

        assertThat(chunks).extracting(c -> c.text().length()).containsExactly(200, 200, 50);
    }

    @Test
    void rejectsOverlapThatWouldStallProgress() {
        assertThatIllegalArgumentException().isThrownBy(() -> new TextChunker(100, 50));
        assertThatIllegalArgumentException().isThrownBy(() -> new TextChunker(0, 0));
    }

    private static String sentences(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> "Sentence number " + i + " describes measurement " + (i * 7) + " in detail.")
                .collect(Collectors.joining(" "));
    }

    private static void assertWholeWords(String source, String chunk) {
        int at = source.indexOf(chunk);
        assertThat(at).as("chunk is a contiguous slice of the source").isGreaterThanOrEqualTo(0);
        if (at > 0) {
            assertThat(Character.isWhitespace(source.charAt(at - 1))).as("starts at a word boundary").isTrue();
        }
        int end = at + chunk.length();
        if (end < source.length()) {
            assertThat(Character.isWhitespace(source.charAt(end))).as("ends at a word boundary").isTrue();
        }
    }
}
