/*
 * Decides what a file REALLY is by inspecting its bytes. Browsers derive the Content-Type header from the file
 * extension, and an attacker can set it to anything, so neither is trusted.
 *
 *   PDF  : must start with "%PDF-".
 *   DOCX : must be a valid ZIP containing word/document.xml and [Content_Types].xml (the OOXML structure).
 *          Only the entry names are read; nothing is decompressed, so zip bombs do not matter here
 *          (the extractor in the AI service enforces its own limits).
 *   TXT/MD: must decode as strict UTF-8 (invalid byte sequences are rejected, not replaced) and contain no NUL bytes.
 *          This keeps binaries renamed to .txt out.
 *
 * Corrupt files that pass these checks (e.g. a PDF with a damaged body) are caught later during extraction,
 * and the document ends up FAILED with a reason.
 */
package dev.nexus.document.application;

import dev.nexus.document.domain.FileType;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipFile;

final class FileSniffer {

    private FileSniffer() {
    }

    /** True if the file's content is consistent with the claimed type. */
    static boolean matches(Path file, FileType claimed) throws IOException {
        return switch (claimed) {
            case PDF -> startsWith(file, "%PDF-".getBytes(StandardCharsets.US_ASCII));
            case DOCX -> isDocx(file);
            case TXT, MD -> isUtf8Text(file);
        };
    }

    private static boolean startsWith(Path file, byte[] magic) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            byte[] head = in.readNBytes(magic.length);
            return java.util.Arrays.equals(head, magic);
        }
    }

    private static boolean isDocx(Path file) throws IOException {
        if (!startsWith(file, new byte[] {'P', 'K', 3, 4})) {
            return false;
        }
        try (ZipFile zip = new ZipFile(file.toFile())) {
            return zip.getEntry("word/document.xml") != null && zip.getEntry("[Content_Types].xml") != null;
        } catch (java.util.zip.ZipException corrupt) {
            return false;
        }
    }

    private static boolean isUtf8Text(Path file) throws IOException {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        // Files are capped at max-file-size (20 MB), so reading into memory here is bounded.
        byte[] bytes = Files.readAllBytes(file);
        for (byte b : bytes) {
            if (b == 0) {
                return false;
            }
        }
        try {
            decoder.decode(ByteBuffer.wrap(bytes));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }
}
