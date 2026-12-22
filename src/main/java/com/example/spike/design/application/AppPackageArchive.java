package com.example.spike.design.application;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import com.example.spike.design.domain.DesignDefaults;
import com.example.spike.design.domain.DesignException;
import com.example.spike.design.domain.ErrorCodes;
import com.example.spike.design.domain.ModelTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * App-package zip format (DES-04), own-decision layout:
 * {@code manifest.json} + {@code models/<type>/<key>.json} per model +
 * optional {@code workspace-app.json}. The manifest carries the app /
 * workspace identity and one entry per model with its {@code {id,key}}
 * reference ({@code id = type + "/" + key}), refKey, versions and the
 * SHA-256 of the model file, so import can resolve and verify the
 * whole graph before anything is deployed.
 *
 * <p>Decode is fail-closed: quotas on compressed size, entry count,
 * per-entry and total uncompressed size (zip-bomb guard, counted while
 * streaming, never trusting declared sizes), no duplicate entries, no
 * absolute/traversal/backslash entry names (zip-slip), no unknown
 * entries, manifest format/version pinned, model types known, keys
 * matching the registry key pattern, paths derived from type+key
 * (never trusted from the zip), checksums verified, snapshots must be
 * JSON objects whose {@code key} (when present) matches the refKey.
 * Nothing here touches the filesystem or the database.
 */
public final class AppPackageArchive {

    public static final String FORMAT = "app-package";
    public static final int FORMAT_VERSION = 1;
    public static final String MANIFEST_ENTRY = "manifest.json";
    public static final String WORKSPACE_APP_ENTRY = "workspace-app.json";

    /** Compressed upload cap; mirrors spring multipart max-file-size. */
    public static final int MAX_ZIP_BYTES = 10 * 1024 * 1024;
    public static final int MAX_ENTRIES = 512;
    public static final int MAX_MODELS = 256;
    public static final int MAX_ENTRY_BYTES = 5 * 1024 * 1024;
    public static final int MAX_TOTAL_BYTES = 25 * 1024 * 1024;
    static final int MAX_NAME_LENGTH = 255;
    static final int MAX_DESCRIPTION_LENGTH = 2000;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AppPackageArchive() {
    }

    /** One model in an archive: manifest entry + snapshot content. */
    public record ArchiveModel(String type, String key, String refKey,
                               String name, String description,
                               int registryVersion,
                               Integer definitionVersion,
                               JsonNode snapshot) {
        public String id() {
            return type + "/" + key;
        }

        public String path() {
            return "models/" + type + "/" + key + ".json";
        }
    }

    /** A fully validated archive, ready for the import orchestration. */
    public record Archive(String appKey, String appName,
                          String appDescription, String workspaceKey,
                          String workspaceName, Integer packageVersion,
                          List<ArchiveModel> models,
                          JsonNode workspaceApp) {
    }

    /**
     * Encodes an archive. {@code manifest} carries app/workspace/
     * package identity fields; the models array (with checksums) is
     * built here so encode and decode cannot drift.
     */
    public static byte[] encode(ObjectNode manifest,
                                List<ArchiveModel> models,
                                JsonNode workspaceApp) {
        if (models.isEmpty() || models.size() > MAX_MODELS) {
            throw invalid("App package must contain 1.." + MAX_MODELS
                    + " models (got " + models.size() + ")");
        }
        try {
            ArrayNode entries = manifest.putArray("models");
            Map<String, byte[]> files = new LinkedHashMap<>();
            for (ArchiveModel model : models) {
                byte[] content = MAPPER.writerWithDefaultPrettyPrinter()
                        .writeValueAsBytes(model.snapshot());
                if (content.length > MAX_ENTRY_BYTES) {
                    throw invalid("Model " + model.id()
                            + " snapshot exceeds the per-model size limit");
                }
                if (files.put(model.path(), content) != null) {
                    throw invalid("Duplicate model " + model.id()
                            + " in app package");
                }
                ObjectNode entry = entries.addObject();
                entry.put("id", model.id());
                entry.put("type", model.type());
                entry.put("key", model.key());
                entry.put("refKey", model.refKey());
                entry.put("name", model.name());
                if (model.description() != null) {
                    entry.put("description", model.description());
                }
                entry.put("registryVersion", model.registryVersion());
                if (model.definitionVersion() != null) {
                    entry.put("definitionVersion",
                            model.definitionVersion());
                }
                entry.put("path", model.path());
                entry.put("sha256", sha256(content));
            }
            if (workspaceApp != null && !workspaceApp.isNull()) {
                manifest.put("workspaceApp", WORKSPACE_APP_ENTRY);
                files.put(WORKSPACE_APP_ENTRY, MAPPER
                        .writerWithDefaultPrettyPrinter()
                        .writeValueAsBytes(workspaceApp));
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(out)) {
                writeEntry(zip, MANIFEST_ENTRY, MAPPER
                        .writerWithDefaultPrettyPrinter()
                        .writeValueAsBytes(manifest));
                for (Map.Entry<String, byte[]> file : files.entrySet()) {
                    writeEntry(zip, file.getKey(), file.getValue());
                }
            }
            byte[] zipBytes = out.toByteArray();
            if (zipBytes.length > MAX_ZIP_BYTES) {
                throw new DesignException(
                        ErrorCodes.PACKAGE_ARCHIVE_TOO_LARGE, 413,
                        "App package archive exceeds the "
                                + (MAX_ZIP_BYTES / (1024 * 1024))
                                + " MB limit");
            }
            return zipBytes;
        } catch (DesignException e) {
            throw e;
        } catch (Exception e) {
            throw new DesignException(ErrorCodes.PACKAGE_ARCHIVE_INVALID,
                    500, "App package archive cannot be written: "
                            + e.getMessage());
        }
    }

    /** Decodes and validates an archive; any defect rejects the whole zip. */
    public static Archive decode(byte[] zipBytes) {
        if (zipBytes == null || zipBytes.length == 0) {
            throw invalid("App package archive is empty");
        }
        if (zipBytes.length > MAX_ZIP_BYTES) {
            throw new DesignException(
                    ErrorCodes.PACKAGE_ARCHIVE_TOO_LARGE, 413,
                    "App package archive exceeds the "
                            + (MAX_ZIP_BYTES / (1024 * 1024)) + " MB limit");
        }
        Map<String, byte[]> files = readEntries(zipBytes);
        byte[] manifestBytes = files.get(MANIFEST_ENTRY);
        if (manifestBytes == null) {
            throw invalid("App package archive has no " + MANIFEST_ENTRY);
        }
        JsonNode manifest = parseJson(manifestBytes, MANIFEST_ENTRY);
        if (!manifest.isObject()) {
            throw invalid(MANIFEST_ENTRY + " must be a JSON object");
        }
        if (!FORMAT.equals(text(manifest, "format"))) {
            throw invalid("Unsupported app package format '"
                    + text(manifest, "format") + "'");
        }
        JsonNode formatVersion = manifest.get("formatVersion");
        if (formatVersion == null || !formatVersion.isNumber()
                || formatVersion.asInt() != FORMAT_VERSION) {
            throw new DesignException(
                    ErrorCodes.PACKAGE_ARCHIVE_UNSUPPORTED_VERSION, 422,
                    "Unsupported app package formatVersion "
                            + (formatVersion == null ? "(missing)"
                                    : formatVersion.asText())
                            + "; this server reads version "
                            + FORMAT_VERSION);
        }
        String appKey = requireKey(manifest, "appKey");
        String workspaceKey = requireKey(manifest, "workspaceKey");
        String appName = requireText(manifest, "appName", appKey,
                MAX_NAME_LENGTH);
        String appDescription = optionalText(manifest, "appDescription",
                MAX_DESCRIPTION_LENGTH);
        String workspaceName = requireText(manifest, "workspaceName",
                workspaceKey, MAX_NAME_LENGTH);
        Integer packageVersion = optionalVersion(manifest,
                "packageVersion");
        JsonNode modelEntries = manifest.get("models");
        if (modelEntries == null || !modelEntries.isArray()
                || modelEntries.isEmpty()
                || modelEntries.size() > MAX_MODELS) {
            throw invalid("App package manifest must list 1.."
                    + MAX_MODELS + " models");
        }
        List<ArchiveModel> models = new ArrayList<>();
        Map<String, Boolean> seen = new LinkedHashMap<>();
        for (JsonNode entry : modelEntries) {
            models.add(decodeModel(entry, files, seen));
        }
        JsonNode workspaceApp = null;
        String workspaceAppPath = text(manifest, "workspaceApp");
        if (workspaceAppPath != null) {
            if (!WORKSPACE_APP_ENTRY.equals(workspaceAppPath)) {
                throw invalid("Manifest workspaceApp must be "
                        + WORKSPACE_APP_ENTRY);
            }
            byte[] content = files.get(WORKSPACE_APP_ENTRY);
            if (content == null) {
                throw invalid("Manifest references missing "
                        + WORKSPACE_APP_ENTRY);
            }
            workspaceApp = parseJson(content, WORKSPACE_APP_ENTRY);
            if (!workspaceApp.isObject()) {
                throw invalid(WORKSPACE_APP_ENTRY
                        + " must be a JSON object");
            }
        } else if (files.containsKey(WORKSPACE_APP_ENTRY)) {
            throw invalid(WORKSPACE_APP_ENTRY
                    + " is present but not referenced by the manifest");
        }
        // Fail-closed: every file in the zip is accounted for.
        for (String path : files.keySet()) {
            if (MANIFEST_ENTRY.equals(path)
                    || WORKSPACE_APP_ENTRY.equals(path)) {
                continue;
            }
            boolean known = models.stream()
                    .anyMatch(m -> m.path().equals(path));
            if (!known) {
                throw invalid("Unknown entry '" + path
                        + "' in app package archive");
            }
        }
        return new Archive(appKey, appName, appDescription, workspaceKey,
                workspaceName, packageVersion, List.copyOf(models),
                workspaceApp);
    }

    private static ArchiveModel decodeModel(JsonNode entry,
                                            Map<String, byte[]> files,
                                            Map<String, Boolean> seen) {
        if (entry == null || !entry.isObject()) {
            throw invalid("Manifest model entry must be a JSON object");
        }
        String type = text(entry, "type");
        if (!ModelTypes.isKnown(type)) {
            throw invalid("Unknown model type '" + type
                    + "' in app package manifest");
        }
        String key = requireKey(entry, "key");
        String refKey = requireKey(entry, "refKey");
        String id = type + "/" + key;
        String declaredId = text(entry, "id");
        if (declaredId != null && !id.equals(declaredId)) {
            throw invalid("Manifest model id '" + declaredId
                    + "' does not resolve to '" + id + "'");
        }
        if (seen.put(id, Boolean.TRUE) != null) {
            throw invalid("Duplicate model " + id
                    + " in app package manifest");
        }
        String path = "models/" + type + "/" + key + ".json";
        String declaredPath = text(entry, "path");
        if (declaredPath != null && !path.equals(declaredPath)) {
            throw invalid("Manifest model " + id + " path '"
                    + declaredPath + "' does not match '" + path + "'");
        }
        byte[] content = files.get(path);
        if (content == null) {
            throw invalid("App package archive is missing " + path);
        }
        String declaredSha = text(entry, "sha256");
        if (declaredSha == null || !sha256(content).equals(declaredSha)) {
            throw invalid("Checksum mismatch for " + path
                    + "; archive is corrupt or tampered");
        }
        JsonNode snapshot = parseJson(content, path);
        if (!snapshot.isObject()) {
            throw invalid("Model snapshot " + path
                    + " must be a JSON object");
        }
        // The snapshot must be the definition the manifest claims:
        // a mismatched inner key would deploy under the wrong refKey.
        String innerKey = text(snapshot, "key");
        if (innerKey != null && !refKey.equals(innerKey)) {
            throw invalid("Model snapshot " + path + " has key '"
                    + innerKey + "' but the manifest refKey is '"
                    + refKey + "'");
        }
        int registryVersion = optionalVersion(entry, "registryVersion")
                == null ? 0 : entry.get("registryVersion").asInt();
        Integer definitionVersion = optionalVersion(entry,
                "definitionVersion");
        String name = requireText(entry, "name", key, MAX_NAME_LENGTH);
        String description = optionalText(entry, "description",
                MAX_DESCRIPTION_LENGTH);
        return new ArchiveModel(type, key, refKey, name, description,
                registryVersion, definitionVersion, snapshot);
    }

    /**
     * Streams entries with counted quotas. Entry names are validated
     * (zip-slip) even though nothing is written to disk: the same
     * names become manifest paths, so traversal must never enter.
     */
    private static Map<String, byte[]> readEntries(byte[] zipBytes) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                requireSafeEntryName(name);
                if (files.size() >= MAX_ENTRIES) {
                    throw invalid("App package archive has more than "
                            + MAX_ENTRIES + " entries");
                }
                if (entry.isDirectory()) {
                    throw invalid("App package archive must not contain"
                            + " directory entry '" + name + "'");
                }
                ByteArrayOutputStream content = new ByteArrayOutputStream();
                int read;
                while ((read = zip.read(buffer)) > 0) {
                    content.write(buffer, 0, read);
                    if (content.size() > MAX_ENTRY_BYTES) {
                        throw new DesignException(
                                ErrorCodes.PACKAGE_ARCHIVE_TOO_LARGE, 413,
                                "Entry '" + name + "' exceeds the "
                                        + (MAX_ENTRY_BYTES
                                                / (1024 * 1024))
                                        + " MB per-entry limit");
                    }
                    total += read;
                    if (total > MAX_TOTAL_BYTES) {
                        throw new DesignException(
                                ErrorCodes.PACKAGE_ARCHIVE_TOO_LARGE, 413,
                                "App package archive expands beyond the "
                                        + (MAX_TOTAL_BYTES
                                                / (1024 * 1024))
                                        + " MB limit");
                    }
                }
                if (files.put(name, content.toByteArray()) != null) {
                    throw invalid("Duplicate entry '" + name
                            + "' in app package archive");
                }
            }
        } catch (DesignException e) {
            throw e;
        } catch (IOException e) {
            throw invalid("App package archive is not a readable zip: "
                    + e.getMessage());
        }
        if (files.isEmpty()) {
            throw invalid("App package archive is not a readable zip");
        }
        return files;
    }

    private static void requireSafeEntryName(String name) {
        if (name == null || name.isBlank() || name.startsWith("/")
                || name.startsWith("\\") || name.contains("\\")
                || name.contains(":") || name.contains("\0")) {
            throw invalid("Unsafe entry name '" + name
                    + "' in app package archive");
        }
        for (String segment : name.split("/")) {
            if (segment.isEmpty() || ".".equals(segment)
                    || "..".equals(segment)) {
                throw invalid("Unsafe entry name '" + name
                        + "' in app package archive");
            }
        }
    }

    private static void writeEntry(ZipOutputStream zip, String name,
                                   byte[] content) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        // Fixed timestamp: same content exports byte-identical archives.
        entry.setTime(0);
        zip.putNextEntry(entry);
        zip.write(content);
        zip.closeEntry();
    }

    private static JsonNode parseJson(byte[] content, String path) {
        try {
            return MAPPER.readTree(new String(content,
                    StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw invalid("Entry " + path + " is not valid JSON");
        }
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString()
                && !value.asText().isBlank() ? value.asText().trim()
                        : null;
    }

    private static String requireKey(JsonNode node, String field) {
        String value = text(node, field);
        if (value == null || value.length() > MAX_NAME_LENGTH
                || !value.matches(DesignDefaults.KEY_PATTERN)) {
            throw invalid("Manifest field '" + field
                    + "' is required and must match "
                    + DesignDefaults.KEY_PATTERN);
        }
        return value;
    }

    private static String requireText(JsonNode node, String field,
                                      String fallback, int maxLength) {
        String value = text(node, field);
        if (value == null) {
            value = fallback;
        }
        if (value.length() > maxLength) {
            throw invalid("Manifest field '" + field
                    + "' must be at most " + maxLength + " characters");
        }
        return value;
    }

    private static String optionalText(JsonNode node, String field,
                                       int maxLength) {
        String value = text(node, field);
        if (value != null && value.length() > maxLength) {
            throw invalid("Manifest field '" + field
                    + "' must be at most " + maxLength + " characters");
        }
        return value;
    }

    private static Integer optionalVersion(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isNumber() || value.asInt() < 0
                || value.asDouble() != value.asInt()) {
            throw invalid("Manifest field '" + field
                    + "' must be a non-negative integer version");
        }
        return value.asInt();
    }

    private static DesignException invalid(String message) {
        return new DesignException(ErrorCodes.PACKAGE_ARCHIVE_INVALID,
                422, message);
    }
}
