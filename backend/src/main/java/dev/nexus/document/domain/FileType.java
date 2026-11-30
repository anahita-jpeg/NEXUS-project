/*
 * The document formats Nexus accepts, with their allowed filename extensions and the Content-Type we serve them
 * with. The type is decided by FileSniffer from the file's bytes; the extension must merely agree with it.
 */
package dev.nexus.document.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

public enum FileType {
    PDF("application/pdf", List.of("pdf")),
    DOCX("application/vnd.openxmlformats-officedocument.wordprocessingml.document", List.of("docx")),
    TXT("text/plain; charset=utf-8", List.of("txt")),
    MD("text/markdown; charset=utf-8", List.of("md", "markdown"));

    private final String contentType;
    private final List<String> extensions;

    FileType(String contentType, List<String> extensions) {
        this.contentType = contentType;
        this.extensions = extensions;
    }

    public String contentType() {
        return contentType;
    }

    public static Optional<FileType> fromFilename(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return Optional.empty();
        }
        String ext = filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        return Arrays.stream(values()).filter(t -> t.extensions.contains(ext)).findFirst();
    }
}
