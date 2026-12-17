package com.documind.document;

import com.documind.TestPdfs;
import com.documind.config.DocuMindProperties;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfTextExtractorTest {

    private final PdfTextExtractor extractor = new PdfTextExtractor(properties(10));

    @Test
    void extractsTextPerPage() {
        byte[] pdf = TestPdfs.withPages("Hashing basics on the first page.", "Timing results on the second page.");

        List<String> pages = extractor.extractPages(pdf);

        assertThat(pages).containsExactly("Hashing basics on the first page.", "Timing results on the second page.");
    }

    @Test
    void returnsEmptyTextForImageOnlyPages() {
        assertThat(extractor.extractPages(TestPdfs.blankPages(2))).containsExactly("", "");
    }

    @Test
    void rejectsFilesThatAreNotPdfs() {
        assertThatThrownBy(() -> extractor.extractPages("just text".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(InvalidDocumentException.class)
                .extracting(e -> ((InvalidDocumentException) e).reason())
                .isEqualTo(InvalidDocumentException.Reason.NOT_PDF);
    }

    @Test
    void rejectsDamagedPdfs() {
        byte[] truncated = "%PDF-1.7\n1 0 obj << /Type /Catalog".getBytes(StandardCharsets.US_ASCII);

        assertThatThrownBy(() -> extractor.extractPages(truncated))
                .isInstanceOf(InvalidDocumentException.class)
                .extracting(e -> ((InvalidDocumentException) e).reason())
                .isEqualTo(InvalidDocumentException.Reason.UNREADABLE);
    }

    @Test
    void rejectsPasswordProtectedPdfs() {
        assertThatThrownBy(() -> extractor.extractPages(TestPdfs.encrypted("secret", "hidden text")))
                .isInstanceOf(InvalidDocumentException.class)
                .extracting(e -> ((InvalidDocumentException) e).reason())
                .isEqualTo(InvalidDocumentException.Reason.ENCRYPTED);
    }

    @Test
    void enforcesThePageLimit() {
        PdfTextExtractor strict = new PdfTextExtractor(properties(1));

        assertThatThrownBy(() -> strict.extractPages(TestPdfs.withPages("one", "two")))
                .isInstanceOf(InvalidDocumentException.class)
                .hasMessageContaining("limit is 1")
                .extracting(e -> ((InvalidDocumentException) e).reason())
                .isEqualTo(InvalidDocumentException.Reason.TOO_LARGE);
    }

    @Test
    void acceptsHeadersAfterLeadingJunk() {
        byte[] bytes = ("\n\n  %PDF-1.4").getBytes(StandardCharsets.US_ASCII);
        assertThat(PdfTextExtractor.looksLikePdf(bytes)).isTrue();
        assertThat(PdfTextExtractor.looksLikePdf(new byte[0])).isFalse();
    }

    @Test
    void normalizesExtractedText() {
        String raw = "mea-\r\nsurement\u0000 is   done\t \n\n\n\nnext  part  ";

        assertThat(PdfTextExtractor.normalize(raw)).isEqualTo("measurement is done\n\nnext part");
    }

    static DocuMindProperties properties(int maxPages) {
        return new DocuMindProperties(
                new DocuMindProperties.Ai(DocuMindProperties.Provider.FAKE, null, "us-central1", "global", null,
                        "gemini-embedding-001", 1536, "test-model", null, null, 1, Duration.ofSeconds(5), 1),
                new DocuMindProperties.Ingestion(1200, 200, maxPages, 3000),
                new DocuMindProperties.Retrieval(5, 10),
                new DocuMindProperties.Security(null),
                new DocuMindProperties.Cors(List.of()));
    }
}
