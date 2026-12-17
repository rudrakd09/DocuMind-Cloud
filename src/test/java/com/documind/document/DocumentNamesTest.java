package com.documind.document;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentNamesTest {

    @Test
    void dropsClientSidePaths() {
        assertThat(DocumentNames.fromUpload("C:\\fakepath\\Lab8.pdf")).isEqualTo("Lab8.pdf");
        assertThat(DocumentNames.fromUpload("../../etc/notes.PDF")).isEqualTo("notes.PDF");
    }

    @Test
    void tidiesWhitespaceAndControlCharacters() {
        assertThat(DocumentNames.fromUpload("  My\tLab \u0007 Report.pdf ")).isEqualTo("My Lab Report.pdf");
    }

    @Test
    void rejectsOtherFileTypesAndEmptyNames() {
        assertThatThrownBy(() -> DocumentNames.fromUpload("notes.docx"))
                .isInstanceOf(InvalidDocumentException.class);
        assertThatThrownBy(() -> DocumentNames.fromUpload(".pdf"))
                .isInstanceOf(InvalidDocumentException.class);
        assertThatThrownBy(() -> DocumentNames.fromUpload(null))
                .isInstanceOf(InvalidDocumentException.class);
    }

    @Test
    void shortensVeryLongNamesButKeepsTheExtension() {
        String name = DocumentNames.fromUpload("a".repeat(300) + ".pdf");

        assertThat(name).hasSize(DocumentNames.MAX_LENGTH).endsWith(".pdf");
    }

    @Test
    void buildsATitleWithoutTheExtension() {
        assertThat(DocumentNames.title("Lab8.pdf")).isEqualTo("Lab8");
    }
}
