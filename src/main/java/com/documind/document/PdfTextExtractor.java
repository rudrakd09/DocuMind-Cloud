package com.documind.document;

import com.documind.config.DocuMindProperties;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

@Component
public class PdfTextExtractor {

    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    /** The PDF spec lets the header appear anywhere in the first 1024 bytes. */
    private static final int HEADER_SEARCH_WINDOW = 1024;

    // PostgreSQL TEXT rejects NUL, and the other control characters only add noise to embeddings.
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F\\uFFFE\\uFFFF]");
    private static final Pattern HYPHENATED_LINE_BREAK = Pattern.compile("(\\p{Ll})-\\n(\\p{Ll})");
    private static final Pattern TRAILING_SPACES = Pattern.compile("[ \\t]+$", Pattern.MULTILINE);
    private static final Pattern REPEATED_SPACES = Pattern.compile("[ \\t\\u00A0]{2,}");
    private static final Pattern EXCESS_BLANK_LINES = Pattern.compile("\\n{3,}");

    private final int maxPages;

    public PdfTextExtractor(DocuMindProperties properties) {
        this.maxPages = properties.ingestion().maxPages();
    }

    /** Returns the cleaned text of every page, in order. Image-only pages come back empty. */
    public List<String> extractPages(byte[] pdf) {
        if (!looksLikePdf(pdf)) {
            throw new InvalidDocumentException(InvalidDocumentException.Reason.NOT_PDF,
                    "The file is not a PDF.");
        }
        try (PDDocument document = Loader.loadPDF(pdf)) {
            int pageCount = document.getNumberOfPages();
            if (pageCount > maxPages) {
                throw new InvalidDocumentException(InvalidDocumentException.Reason.TOO_LARGE,
                        "The PDF has " + pageCount + " pages; the limit is " + maxPages + ".");
            }

            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setLineSeparator("\n");
            stripper.setParagraphEnd("\n");

            List<String> pages = new ArrayList<>(pageCount);
            for (int page = 1; page <= pageCount; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                pages.add(normalize(stripper.getText(document)));
            }
            return pages;
        } catch (InvalidPasswordException e) {
            throw new InvalidDocumentException(InvalidDocumentException.Reason.ENCRYPTED,
                    "The PDF is password-protected. Remove the password and upload it again.", e);
        } catch (IOException e) {
            throw new InvalidDocumentException(InvalidDocumentException.Reason.UNREADABLE,
                    "The PDF could not be read. It may be damaged.", e);
        }
    }

    static boolean looksLikePdf(byte[] bytes) {
        int limit = Math.min(bytes.length, HEADER_SEARCH_WINDOW) - PDF_MAGIC.length;
        outer:
        for (int i = 0; i <= limit; i++) {
            for (int j = 0; j < PDF_MAGIC.length; j++) {
                if (bytes[i + j] != PDF_MAGIC[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    static String normalize(String raw) {
        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        text = CONTROL_CHARS.matcher(text).replaceAll("");
        text = HYPHENATED_LINE_BREAK.matcher(text).replaceAll("$1$2");
        text = TRAILING_SPACES.matcher(text).replaceAll("");
        text = REPEATED_SPACES.matcher(text).replaceAll(" ");
        text = EXCESS_BLANK_LINES.matcher(text).replaceAll("\n\n");
        return text.strip();
    }
}
