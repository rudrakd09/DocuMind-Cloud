package com.documind.document;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

final class DocumentNames {

    static final int MAX_LENGTH = 200;

    private static final Pattern CONTROL_CHARS = Pattern.compile("\\p{Cntrl}");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private DocumentNames() {}

    /** Reduces an uploaded filename to a safe display name, dropping any client-side path. */
    static String fromUpload(String originalFilename) {
        if (originalFilename == null) {
            throw new InvalidDocumentException(InvalidDocumentException.Reason.INVALID_NAME,
                    "The upload has no filename.");
        }
        String name = originalFilename.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        name = Normalizer.normalize(name, Normalizer.Form.NFC);
        name = WHITESPACE.matcher(name).replaceAll(" ");
        name = CONTROL_CHARS.matcher(name).replaceAll("");
        name = WHITESPACE.matcher(name).replaceAll(" ").strip();

        if (!name.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            throw new InvalidDocumentException(InvalidDocumentException.Reason.NOT_PDF,
                    "Only PDF files are supported.");
        }
        if (name.length() <= ".pdf".length()) {
            throw new InvalidDocumentException(InvalidDocumentException.Reason.INVALID_NAME,
                    "The filename is empty.");
        }
        if (name.length() > MAX_LENGTH) {
            name = name.substring(0, MAX_LENGTH - 4).strip() + ".pdf";
        }
        return name;
    }

    static String title(String documentName) {
        return documentName.substring(0, documentName.length() - 4);
    }
}
