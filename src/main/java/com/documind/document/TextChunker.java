package com.documind.document;

import com.documind.config.DocuMindProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Splits page text into overlapping chunks of roughly {@code chunkSize} characters.
 * Each cut lands on the best boundary available in the back half of the window,
 * preferring paragraph, then sentence, then line, then word breaks, so chunks
 * don't end mid-word. Chunks may span a page break and record both pages.
 */
@Component
public class TextChunker {

    private static final String PAGE_SEPARATOR = "\n\n";

    private final int chunkSize;
    private final int overlap;

    @Autowired
    public TextChunker(DocuMindProperties properties) {
        this(properties.ingestion().chunkSize(), properties.ingestion().chunkOverlap());
    }

    public TextChunker(int chunkSize, int overlap) {
        if (chunkSize < 1 || overlap < 0 || overlap * 2 >= chunkSize) {
            throw new IllegalArgumentException("Need chunkSize > 0 and 0 <= overlap < chunkSize / 2");
        }
        this.chunkSize = chunkSize;
        this.overlap = overlap;
    }

    public List<Chunk> chunk(List<String> pages) {
        StringBuilder all = new StringBuilder();
        int[] pageStarts = new int[pages.size()];
        for (int i = 0; i < pages.size(); i++) {
            pageStarts[i] = all.length();
            all.append(pages.get(i)).append(PAGE_SEPARATOR);
        }
        String text = all.toString();
        int length = text.length();

        List<Chunk> chunks = new ArrayList<>();
        int start = skipWhitespace(text, 0);
        while (start < length) {
            int hardEnd = Math.min(start + chunkSize, length);
            int end = hardEnd == length ? length : findBreak(text, start + chunkSize / 2, hardEnd);

            int contentStart = skipWhitespace(text, start);
            int contentEnd = trimEnd(text, contentStart, end);
            if (contentEnd > contentStart) {
                chunks.add(new Chunk(
                        chunks.size(),
                        pageOf(pageStarts, contentStart),
                        pageOf(pageStarts, contentEnd - 1),
                        text.substring(contentStart, contentEnd)));
            }
            if (end >= length) {
                break;
            }
            start = skipWhitespace(text, nextStart(text, start, end));
        }
        return chunks;
    }

    /** Where the next chunk begins: about {@code overlap} characters back, aligned to a sentence or word. */
    private int nextStart(String text, int previousStart, int end) {
        int candidate = end - overlap;
        if (overlap == 0 || candidate <= previousStart) {
            return end;
        }
        for (int i = candidate; i < end - 1; i++) {
            if (isSentenceEnd(text, i)) {
                return i + 1;
            }
        }
        for (int i = candidate; i < end; i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }
        return end;
    }

    /** Best cut position in [min, max), searched from the right. Returns an exclusive end index. */
    private static int findBreak(String text, int min, int max) {
        int paragraph = text.lastIndexOf("\n\n", max - 2);
        if (paragraph >= min) {
            return paragraph;
        }
        for (int i = max - 2; i >= min; i--) {
            if (isSentenceEnd(text, i)) {
                return i + 1;
            }
        }
        int line = text.lastIndexOf('\n', max - 1);
        if (line >= min) {
            return line;
        }
        for (int i = max - 1; i >= min; i--) {
            if (Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }
        return max;
    }

    private static boolean isSentenceEnd(String text, int i) {
        char c = text.charAt(i);
        return (c == '.' || c == '!' || c == '?')
                && i + 1 < text.length()
                && Character.isWhitespace(text.charAt(i + 1));
    }

    private static int skipWhitespace(String text, int from) {
        int i = from;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
            i++;
        }
        return i;
    }

    private static int trimEnd(String text, int from, int end) {
        int i = end;
        while (i > from && Character.isWhitespace(text.charAt(i - 1))) {
            i--;
        }
        return i;
    }

    /** 1-based page number containing the given offset. */
    private static int pageOf(int[] pageStarts, int offset) {
        int idx = Arrays.binarySearch(pageStarts, offset);
        if (idx < 0) {
            idx = -idx - 2;
        } else {
            // Empty pages share a start offset with the next page; take the last one.
            while (idx + 1 < pageStarts.length && pageStarts[idx + 1] == offset) {
                idx++;
            }
        }
        return Math.max(idx, 0) + 1;
    }
}
