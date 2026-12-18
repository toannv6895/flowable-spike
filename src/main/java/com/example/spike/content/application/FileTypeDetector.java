package com.example.spike.content.application;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.example.spike.content.domain.ContentConstants;
import com.example.spike.content.domain.ContentException;
import org.springframework.stereotype.Component;

/**
 * Upload type validation with real magic-byte detection (the demo detects
 * the media type server-side; a renamed executable is rejected).
 *
 * <p>Two modes, own-decision documented in the batch report:
 * <ul>
 *   <li><b>Strict</b> (Documents API): only pdf/png/jpg/jpeg, suffix and
 *       magic bytes must agree. Empty file is 400 (demo returns 500).</li>
 *   <li><b>Legacy adapter</b> (form files + task documents): the configured
 *       extension allowlist stays (txt/docx/... keep working), but
 *       pdf/png/jpg/jpeg still require matching magic bytes, and
 *       empty/oversize are enforced by the caller the same way.</li>
 * </ul>
 */
@Component
public class FileTypeDetector {

    public record Detected(String extension, String mimeType, String simpleType) {
    }

    private static final Map<String, String> MIME_BY_EXTENSION = Map.ofEntries(
            Map.entry("pdf", ContentConstants.MIME_PDF),
            Map.entry("png", ContentConstants.MIME_PNG),
            Map.entry("jpg", ContentConstants.MIME_JPEG),
            Map.entry("jpeg", ContentConstants.MIME_JPEG),
            Map.entry("gif", "image/gif"),
            Map.entry("txt", "text/plain"),
            Map.entry("csv", "text/csv"),
            Map.entry("doc", "application/msword"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument"
                    + ".wordprocessingml.document"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument"
                    + ".spreadsheetml.sheet"));

    private static final byte[] PDF_MAGIC = {'%', 'P', 'D', 'F'};
    private static final byte[] PNG_MAGIC = {
            (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPEG_MAGIC = {(byte) 0xFF, (byte) 0xD8};

    /** Strict Documents validation; throws 400 on any mismatch. */
    public Detected detectStrict(String name, byte[] bytes) {
        requireNonEmpty(bytes);
        String extension = extensionOf(name);
        if (extension == null || !ContentConstants.STRICT_EXTENSIONS.contains(extension)) {
            throw typeNotAllowed(extension);
        }
        requireMagic(extension, bytes);
        return detected(extension, null);
    }

    /** Legacy form/task validation against the configured allowlist. */
    public Detected detectLegacy(String name, byte[] bytes,
                                 Set<String> allowedExtensions,
                                 String contentTypeHint) {
        requireNonEmpty(bytes);
        String extension = extensionOf(name);
        if (extension == null || !allowedExtensions.contains(extension)) {
            throw typeNotAllowed(extension);
        }
        if (ContentConstants.STRICT_EXTENSIONS.contains(extension)) {
            requireMagic(extension, bytes);
            return detected(extension, null);
        }
        return detected(extension, contentTypeHint);
    }

    /** URL attachments have no bytes: only the suffix allowlist applies. */
    public Detected detectLegacyUrl(String name, Set<String> allowedExtensions,
                                    String contentTypeHint) {
        String extension = extensionOf(name);
        if (extension != null && !allowedExtensions.contains(extension)) {
            throw typeNotAllowed(extension);
        }
        if (extension == null) {
            String mime = usableHint(contentTypeHint);
            return new Detected(null,
                    mime == null ? ContentConstants.MIME_OCTET_STREAM : mime, "file");
        }
        return detected(extension, contentTypeHint);
    }

    public String mimeForExtension(String extension, String contentTypeHint) {
        if (extension == null) {
            String mime = usableHint(contentTypeHint);
            return mime == null ? ContentConstants.MIME_OCTET_STREAM : mime;
        }
        return detected(extension.toLowerCase(Locale.ROOT), contentTypeHint).mimeType();
    }

    public String simpleType(String mimeType, boolean folder) {
        if (folder) {
            return ContentConstants.TYPE_FOLDER;
        }
        if (mimeType == null) {
            return "file";
        }
        return switch (mimeType) {
            case ContentConstants.MIME_PDF -> "pdf";
            case ContentConstants.MIME_PNG, ContentConstants.MIME_JPEG,
                    "image/gif" -> "image";
            case "text/plain", "text/csv" -> "text";
            default -> mimeType.contains("word") || mimeType.contains("msword")
                    || mimeType.contains("excel") || mimeType.contains("spreadsheet")
                    ? "document" : "file";
        };
    }

    /** Strip any client-supplied path; keep a plain display name. */
    public String sanitizeName(String originalName) {
        if (originalName == null || originalName.isBlank()) {
            return null;
        }
        String name = originalName.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).trim();
        return name.isBlank() ? null : name;
    }

    public String extensionOf(String name) {
        if (name == null) {
            return null;
        }
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) {
            return null;
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private Detected detected(String extension, String contentTypeHint) {
        String mime = MIME_BY_EXTENSION.get(extension);
        if (mime == null || !ContentConstants.STRICT_EXTENSIONS.contains(extension)) {
            String hint = usableHint(contentTypeHint);
            if (hint != null && !ContentConstants.STRICT_EXTENSIONS.contains(extension)) {
                mime = hint;
            }
        }
        if (mime == null) {
            mime = ContentConstants.MIME_OCTET_STREAM;
        }
        return new Detected(extension, mime, simpleType(mime, false));
    }

    private String usableHint(String contentTypeHint) {
        if (contentTypeHint == null || contentTypeHint.isBlank()
                || ContentConstants.MIME_OCTET_STREAM.equals(contentTypeHint.trim())) {
            return null;
        }
        return contentTypeHint.trim();
    }

    private void requireNonEmpty(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw ContentException.invalid(ContentConstants.PROBLEM_FILE_EMPTY,
                    "Uploaded file is empty");
        }
    }

    private void requireMagic(String extension, byte[] bytes) {
        boolean ok = switch (extension) {
            case "pdf" -> startsWith(bytes, PDF_MAGIC);
            case "png" -> startsWith(bytes, PNG_MAGIC);
            case "jpg", "jpeg" -> startsWith(bytes, JPEG_MAGIC);
            default -> false;
        };
        if (!ok) {
            throw ContentException.invalid(
                    ContentConstants.PROBLEM_FILE_TYPE_NOT_ALLOWED,
                    "File content does not match the ." + extension + " type");
        }
    }

    private boolean startsWith(byte[] bytes, byte[] magic) {
        if (bytes.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if (bytes[i] != magic[i]) {
                return false;
            }
        }
        return true;
    }

    private ContentException typeNotAllowed(String extension) {
        return ContentException.invalid(
                ContentConstants.PROBLEM_FILE_TYPE_NOT_ALLOWED,
                "File suffix is not allowed " + extension);
    }
}
