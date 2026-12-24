package com.example.spike.content.application;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.example.spike.content.api.ContentConstants;
import com.example.spike.content.api.ContentException;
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
 *       extension allowlist stays (txt/docx/... keep working), but every
 *       binary type on it (pdf/png/jpg/jpeg/gif/docx/xlsx/doc/xls)
 *       requires matching magic bytes, txt/csv must not be binary, and
 *       empty/oversize are enforced by the caller the same way
 *       (P0 elements 2026-12-24).</li>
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
    private static final byte[] GIF87_MAGIC = {'G', 'I', 'F', '8', '7', 'a'};
    private static final byte[] GIF89_MAGIC = {'G', 'I', 'F', '8', '9', 'a'};
    /** OOXML (docx/xlsx) is a ZIP container. */
    private static final byte[] ZIP_MAGIC = {'P', 'K', 0x03, 0x04};
    /** Legacy Office (doc/xls) is an OLE2 compound file. */
    private static final byte[] OLE_MAGIC = {
            (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
            (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};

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
        if (ContentConstants.STRICT_EXTENSIONS.contains(extension)
                || MAGIC_EXTENSIONS.contains(extension)) {
            requireMagic(extension, bytes);
            return detected(extension, null);
        }
        if (TEXT_EXTENSIONS.contains(extension)) {
            requireText(extension, bytes);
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
            // Never trust the client-declared Content-Type (OWASP file
            // upload; finding form-page-qa-adversarial-7).
            return new Detected(null, ContentConstants.MIME_OCTET_STREAM, "file");
        }
        return detected(extension, contentTypeHint);
    }

    public String mimeForExtension(String extension, String contentTypeHint) {
        if (extension == null) {
            return ContentConstants.MIME_OCTET_STREAM;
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
        // The served Content-Type comes from the extension allowlist map
        // only; the client hint is ignored, so x.txt declared text/html is
        // stored and served as text/plain (finding
        // form-page-qa-adversarial-7). Unknown extensions (allowed only via
        // operator config) fall back to octet-stream, never to the hint.
        String mime = MIME_BY_EXTENSION.getOrDefault(extension,
                ContentConstants.MIME_OCTET_STREAM);
        return new Detected(extension, mime, simpleType(mime, false));
    }


    private void requireNonEmpty(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw ContentException.invalid(ContentConstants.PROBLEM_FILE_EMPTY,
                    "Uploaded file is empty");
        }
    }

    private static final Set<String> MAGIC_EXTENSIONS =
            Set.of("gif", "docx", "xlsx", "doc", "xls");
    private static final Set<String> TEXT_EXTENSIONS = Set.of("txt", "csv");

    private void requireMagic(String extension, byte[] bytes) {
        boolean ok = switch (extension) {
            case "pdf" -> startsWith(bytes, PDF_MAGIC);
            case "png" -> startsWith(bytes, PNG_MAGIC);
            case "jpg", "jpeg" -> startsWith(bytes, JPEG_MAGIC);
            case "gif" -> startsWith(bytes, GIF87_MAGIC)
                    || startsWith(bytes, GIF89_MAGIC);
            case "docx", "xlsx" -> startsWith(bytes, ZIP_MAGIC);
            case "doc", "xls" -> startsWith(bytes, OLE_MAGIC);
            default -> false;
        };
        if (!ok) {
            throw ContentException.invalid(
                    ContentConstants.PROBLEM_FILE_TYPE_NOT_ALLOWED,
                    "File content does not match the ." + extension + " type");
        }
    }

    /** txt/csv disguising a binary payload (NUL bytes) is rejected. */
    private void requireText(String extension, byte[] bytes) {
        for (byte b : bytes) {
            if (b == 0) {
                throw ContentException.invalid(
                        ContentConstants.PROBLEM_FILE_TYPE_NOT_ALLOWED,
                        "File content does not match the ." + extension
                                + " type");
            }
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
