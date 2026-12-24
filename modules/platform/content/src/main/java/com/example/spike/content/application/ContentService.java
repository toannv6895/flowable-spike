package com.example.spike.content.application;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import tools.jackson.databind.JsonNode;
import com.example.spike.content.api.ContentCaller;
import com.example.spike.content.api.ContentConstants;
import com.example.spike.content.api.ContentException;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import com.example.spike.content.infrastructure.storage.ContentFileStorage;
import com.example.spike.content.api.ContentFileService;
import com.example.spike.content.api.ContentIndexRefreshPort;
import com.example.spike.content.api.LegacyFormFilePort;
import com.example.spike.audit.api.AuditDefaults;
import org.flowable.engine.TaskService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.example.spike.audit.api.AuditTrail;

/**
 * Content store core: folder tree (Top > Personal/Work > scope folders),
 * version chains, metadata/content type, ZIP download-all, and the
 * legacy adapters' write path (form files, task documents).
 *
 * <p>Bytes go through the shared {@link ContentFileStorage} (filesystem/S3);
 * metadata lives in {@code content_item}. Tenant isolation is absolute:
 * another tenant's item is 404 on every endpoint, including download,
 * ZIP and versions. Upload size cap is the existing
 * {@code spike.form.files.max-size-bytes} config (default 10485760);
 * oversize is 413.
 */
@Service
public class ContentService {

    public record DownloadedFile(String name, String mimeType, long size, byte[] bytes) {
    }

    public record ZipDownload(String name, byte[] bytes) {
    }

    private record ScopeFields(String scopeType, String scopeId, String taskId,
                               String processInstanceId) {
    }

    private static final DateTimeFormatter SCOPE_FOLDER_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ContentItemRepository repository;
    private final ContentDefinitionService definitionService;
    private final ContentPermissionService permissionService;
    private final ContentViewMapper viewMapper;
    private final FileTypeDetector fileTypeDetector;
    private final ContentFileStorage storage;
    private final ScopeResolver scopeResolver;
    private final AuditTrail auditService;
    private final LegacyFormFilePort legacyFormFiles;
    private final TaskService taskService;
    private final DocumentScopePolicy documentScopePolicy;
    private final RenditionService renditionService;
    private final ContentIndexRefreshPort indexRefresh;
    private final long maxSizeBytes;
    private final Set<String> legacyAllowedExtensions;

    public ContentService(ContentItemRepository repository,
                          ContentDefinitionService definitionService,
                          ContentPermissionService permissionService,
                          ContentViewMapper viewMapper,
                          FileTypeDetector fileTypeDetector,
                          ContentFileStorage storage,
                          ScopeResolver scopeResolver,
                          AuditTrail auditService,
                          LegacyFormFilePort legacyFormFiles,
                          TaskService taskService,
                          DocumentScopePolicy documentScopePolicy,
                          RenditionService renditionService,
                          ContentIndexRefreshPort indexRefresh,
                          @Value("${" + ContentConstants.FILE_MAX_SIZE_PROPERTY + ":"
                                  + ContentConstants.DEFAULT_FILE_MAX_SIZE_BYTES + "}")
                          long maxSizeBytes,
                          @Value("${" + ContentConstants.FILE_ALLOWED_EXTENSIONS_PROPERTY
                                  + ":" + ContentConstants.DEFAULT_FILE_ALLOWED_EXTENSIONS + "}")
                          String legacyAllowedExtensions) {
        this.repository = repository;
        this.definitionService = definitionService;
        this.permissionService = permissionService;
        this.viewMapper = viewMapper;
        this.fileTypeDetector = fileTypeDetector;
        this.storage = storage;
        this.scopeResolver = scopeResolver;
        this.auditService = auditService;
        this.legacyFormFiles = legacyFormFiles;
        this.taskService = taskService;
        this.documentScopePolicy = documentScopePolicy;
        this.renditionService = renditionService;
        this.indexRefresh = indexRefresh;
        this.maxSizeBytes = maxSizeBytes;
        this.legacyAllowedExtensions = parseExtensions(legacyAllowedExtensions);
    }

    // --- Folder tree -------------------------------------------------------

    @Transactional
    public Map<String, Object> top(ContentCaller caller) {
        var ctx = permissionService.context(caller);
        ContentItemEntity personal = ensurePersonalFolder(caller);
        ContentItemEntity work = ensureWorkFolder(caller.effectiveTenant());
        Map<String, String> names = definitionService.namesById(caller.effectiveTenant());
        return viewMapper.topView(List.of(
                viewMapper.itemView(ctx, personal, names),
                viewMapper.itemView(ctx, work, names)));
    }

    @Transactional
    public Map<String, Object> folder(ContentCaller caller, String folderId,
                                      boolean showFolders, String sort, String order) {
        if (ContentConstants.TOP_ID.equals(folderId)) {
            if (showFolders) {
                return top(caller);
            }
            var ctx = permissionService.context(caller);
            ContentItemEntity personal = ensurePersonalFolder(caller);
            ContentItemEntity work = ensureWorkFolder(caller.effectiveTenant());
            List<ContentItemEntity> files = new ArrayList<>();
            files.addAll(subtreeLatestFiles(caller.effectiveTenant(), personal));
            files.addAll(subtreeLatestFiles(caller.effectiveTenant(), work));
            Map<String, Object> view = top(caller);
            view.put("content", sortedViews(ctx, caller, files, sort, order));
            return view;
        }
        ContentItemEntity folder = requiredFolder(caller.effectiveTenant(), folderId);
        return folderView(caller, folder, showFolders, sort, order);
    }

    @Transactional
    public Map<String, Object> scopeFolder(ContentCaller caller, String scopeType,
                                           String scopeId, boolean showFolders,
                                           String sort, String order) {
        ContentItemEntity folder = uploadFolderForScope(caller, scopeType, scopeId);
        return folderView(caller, folder, showFolders, sort, order);
    }

    /**
     * Folder uploads for a scope land in, after the case-model document
     * config (root-instance redirect + folder path). Defaults keep the
     * plain scope folder.
     */
    @Transactional
    public synchronized ContentItemEntity uploadFolderForScope(
            ContentCaller caller, String scopeType, String scopeId) {
        // Validate the requested scope first (404 unknown/other tenant),
        // even when config redirects to the root case.
        ensureScopeFolder(caller, scopeType, scopeId);
        var effective = documentScopePolicy.effectiveScope(
                caller.effectiveTenant(), scopeType, scopeId);
        ContentItemEntity folder = ensureScopeFolder(caller,
                effective.scopeType(), effective.scopeId());
        for (String segment : effective.folderPathSegments()) {
            folder = ensureChildFolder(caller, folder, segment);
        }
        return folder;
    }

    private ContentItemEntity ensureChildFolder(ContentCaller caller,
                                                ContentItemEntity parent,
                                                String name) {
        for (ContentItemEntity child : repository
                .findByTenantIdAndParentFolderId(caller.effectiveTenant(),
                        parent.getId())) {
            if (child.isFolder() && name.equals(child.getName())) {
                return child;
            }
        }
        ContentItemEntity folder = newFolder(caller.effectiveTenant(), name,
                parent.getId(), false, inheritScope(parent),
                ContentConstants.SYSTEM_USER);
        return repository.save(folder);
    }

    private Map<String, Object> folderView(ContentCaller caller,
                                           ContentItemEntity folder,
                                           boolean showFolders,
                                           String sort, String order) {
        var ctx = permissionService.context(caller);
        requirePermission(ctx, folder, ContentConstants.PERM_VIEW);
        String tenant = caller.effectiveTenant();
        List<ContentItemEntity> content = showFolders
                ? directChildren(tenant, folder.getId())
                : subtreeLatestFiles(tenant, folder);
        content = content.stream()
                .filter(item -> permissionService.can(ctx, item,
                        ContentConstants.PERM_VIEW))
                .toList();
        Map<String, Object> view = viewMapper.itemView(ctx, folder,
                definitionService.namesById(tenant));
        view.put("path", folderPath(tenant, folder));
        view.put("content", sortedViews(ctx, caller, content, sort, order));
        return view;
    }

    @Transactional
    public synchronized ContentItemEntity ensurePersonalFolder(ContentCaller caller) {
        String tenant = caller.effectiveTenant();
        String owner = caller.effectiveUser();
        for (ContentItemEntity root : roots(tenant)) {
            if (root.isSpecial() && ContentConstants.SCOPE_USER.equals(root.getScopeType())
                    && owner.equals(root.getScopeId())) {
                return root;
            }
        }
        ContentItemEntity folder = newFolder(tenant, ContentConstants.PERSONAL_NAME,
                null, true, new ScopeFields(ContentConstants.SCOPE_USER, owner, null, null),
                owner);
        return repository.save(folder);
    }

    @Transactional
    public synchronized ContentItemEntity ensureWorkFolder(String tenant) {
        for (ContentItemEntity root : roots(tenant)) {
            if (permissionService.isWorkRoot(root)) {
                return root;
            }
        }
        ContentItemEntity folder = newFolder(tenant, ContentConstants.WORK_NAME,
                null, true, new ScopeFields(null, null, null, null),
                ContentConstants.SYSTEM_USER);
        return repository.save(folder);
    }

    /**
     * Scope folder under Work, created on first use. Unknown scope, wrong
     * scope type, or another tenant's scope is 404. An already-created
     * folder is returned even if the engine instance has since finished
     * (documents outlive the work item; own-decision).
     */
    @Transactional
    public synchronized ContentItemEntity ensureScopeFolder(ContentCaller caller,
                                                            String scopeType,
                                                            String scopeId) {
        String tenant = caller.effectiveTenant();
        if (!ContentConstants.ENGINE_SCOPES.contains(scopeType)) {
            throw scopeNotFound(scopeType, scopeId);
        }
        List<ContentItemEntity> existing = repository
                .findByTenantIdAndScopeTypeAndScopeIdAndSpecialTrue(
                        tenant, scopeType, scopeId);
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        ScopeResolver.ScopeInfo info = scopeResolver.resolve(tenant, scopeType, scopeId);
        if (info == null) {
            throw scopeNotFound(scopeType, scopeId);
        }
        ContentItemEntity work = ensureWorkFolder(tenant);
        String name = info.name() + " - " + SCOPE_FOLDER_TIME.format(
                Instant.now().atZone(ZoneId.systemDefault()));
        if (name.length() > 255) {
            name = name.substring(0, 255);
        }
        ScopeFields scope = new ScopeFields(scopeType, scopeId, info.taskId(),
                info.processInstanceId());
        ContentItemEntity folder = newFolder(tenant, name, work.getId(), true, scope,
                ContentConstants.SYSTEM_USER);
        return repository.save(folder);
    }

    private List<ContentItemEntity> roots(String tenant) {
        return repository.findByTenantIdAndParentFolderId(tenant, null).stream()
                .filter(item -> item.isFolder() && item.isSpecial())
                .toList();
    }

    // --- Create / upload ---------------------------------------------------

    @Transactional
    public Map<String, Object> createFolder(ContentCaller caller, String name,
                                            String parentFolderId) {
        var ctx = permissionService.context(caller);
        ContentItemEntity parent = requiredWritableFolder(ctx, caller, parentFolderId);
        String cleanName = requiredName(name);
        ContentItemEntity folder = newFolder(caller.effectiveTenant(), cleanName,
                parent.getId(), false, inheritScope(parent), caller.effectiveUser());
        folder = repository.save(folder);
        audit(caller, "createFolder", folder);
        return view(ctx, caller, folder);
    }

    /** Strict Documents upload (pdf/png/jpg/jpeg, magic bytes checked). */
    @Transactional
    public Map<String, Object> upload(ContentCaller caller, String parentFolderId,
                                      String name, byte[] bytes) {
        var ctx = permissionService.context(caller);
        ContentItemEntity parent = requiredWritableFolder(ctx, caller, parentFolderId);
        if (parent.isSpecial() && parent.getScopeType() != null
                && ContentConstants.ENGINE_SCOPES.contains(parent.getScopeType())) {
            // Case-model document config redirects scope uploads.
            parent = uploadFolderForScope(caller, parent.getScopeType(),
                    parent.getScopeId());
        }
        String cleanName = requiredName(name);
        requireSize(bytes);
        FileTypeDetector.Detected detected =
                fileTypeDetector.detectStrict(cleanName, bytes);
        ContentItemEntity item = newFile(caller.effectiveTenant(), cleanName,
                detected.mimeType(), bytes.length, parent.getId(),
                inheritScope(parent), ContentConstants.ORIGIN_LIBRARY,
                caller.effectiveUser());
        item.setStorageName(storeBytes(item.getId(), detected.extension(), bytes,
                detected.mimeType()));
        item = repository.save(item);
        audit(caller, "upload", item);
        return view(ctx, caller, item);
    }

    /**
     * Legacy adapter write. Keeps the configured extension allowlist
     * (txt/docx/...), enforces empty/size and pdf/png/jpg magic bytes.
     * Create permission is not re-checked here: the form adapter writes
     * into the caller's own Personal folder and the task adapter is gated
     * by the Work ABAC document action (own-decision, keeps old behaviour).
     */
    @Transactional
    public ContentItemEntity createLegacyFile(ContentCaller caller,
                                              ContentFileService.LegacyFileCommand command) {
        String tenant = caller.effectiveTenant();
        String cleanName = requiredName(command.name());
        ContentItemEntity parent = command.parentFolderId() == null ? null
                : requiredFolder(tenant, command.parentFolderId());
        ScopeFields scope = parent == null
                ? new ScopeFields(null, null, null, null) : inheritScope(parent);
        if (command.definitionId() != null) {
            definitionService.required(tenant, command.definitionId());
        }
        ContentItemEntity item;
        if (command.bytes() != null) {
            requireSize(command.bytes());
            FileTypeDetector.Detected detected = fileTypeDetector.detectLegacy(
                    cleanName, command.bytes(), legacyAllowedExtensions,
                    command.contentTypeHint());
            item = newFile(tenant, cleanName, detected.mimeType(),
                    command.bytes().length,
                    parent == null ? null : parent.getId(), scope, command.origin(),
                    caller.effectiveUser());
            item.setStorageName(storeBytes(item.getId(), detected.extension(),
                    command.bytes(), detected.mimeType()));
        } else if (command.url() != null && !command.url().isBlank()) {
            FileTypeDetector.Detected detected = fileTypeDetector.detectLegacyUrl(
                    cleanName, legacyAllowedExtensions, command.contentTypeHint());
            item = newFile(tenant, cleanName, detected.mimeType(), 0,
                    parent == null ? null : parent.getId(), scope, command.origin(),
                    caller.effectiveUser());
            item.setUrl(command.url().trim());
        } else {
            throw ContentException.invalid(ContentConstants.PROBLEM_FILE_EMPTY,
                    "Document content or url is required");
        }
        item.setDescription(command.description());
        if (command.definitionId() != null) {
            // DOC-06: content type attached at upload must exist in the
            // caller's tenant (deleted/other-tenant definitions reject).
            definitionService.required(tenant, command.definitionId());
            item.setDefinitionId(command.definitionId());
        }
        if (command.metadataJson() != null) {
            item.setMetadataJson(command.metadataJson());
        }
        item = repository.save(item);
        audit(caller, "upload", item);
        return item;
    }

    /**
     * DOC-09 generated file (Generate Document task output). Lands in
     * the scope folder after the case document config, like an upload,
     * but the strict upload allowlist does not apply — observed on the
     * demo, a generated .docx exists in the store although .docx upload
     * is rejected. {@code metadataJson} records the template reference.
     */
    @Transactional
    public ContentItemEntity createGeneratedFile(ContentCaller caller,
                                                 String scopeType,
                                                 String scopeId,
                                                 String name,
                                                 String mimeType,
                                                 String extension,
                                                 byte[] bytes,
                                                 String metadataJson) {
        ContentItemEntity folder = scopeType == null
                ? ensurePersonalFolder(caller)
                : uploadFolderForScope(caller, scopeType, scopeId);
        String cleanName = requiredName(name);
        requireSize(bytes);
        ContentItemEntity item = newFile(caller.effectiveTenant(), cleanName,
                mimeType, bytes.length, folder.getId(), inheritScope(folder),
                com.example.spike.content.domain.TemplateConstants
                        .ORIGIN_GENERATED,
                caller.effectiveUser());
        if (metadataJson != null) {
            item.setMetadataJson(metadataJson);
        }
        item.setStorageName(storeBytes(item.getId(), extension, bytes,
                mimeType));
        item = repository.save(item);
        audit(caller, "generate", item);
        return item;
    }

    // --- Item operations ---------------------------------------------------

    @Transactional(readOnly = true)
    public Map<String, Object> item(ContentCaller caller, String id) {
        var ctx = permissionService.context(caller);
        ContentItemEntity item = requiredItem(caller.effectiveTenant(), id);
        requirePermission(ctx, item, ContentConstants.PERM_VIEW);
        return view(ctx, caller, item);
    }

    /** Rename / move / attach-detach content type; fields present apply. */
    @Transactional
    public Map<String, Object> update(ContentCaller caller, String id, JsonNode body) {
        var ctx = permissionService.context(caller);
        String tenant = caller.effectiveTenant();
        ContentItemEntity item = requiredItem(tenant, id);
        if (body == null || body.isEmpty()) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "Nothing to update");
        }
        boolean changed = false;
        if (body.has("name")) {
            requireEditable(ctx, item);
            String name = requiredName(text(body, "name"));
            for (ContentItemEntity row : chain(tenant, item)) {
                row.setName(name);
                touch(row, caller);
                repository.save(row);
            }
            changed = true;
            audit(caller, "rename", item);
        }
        if (body.has("definitionId")) {
            requireEditable(ctx, item);
            if (item.isFolder()) {
                throw ContentException.invalid(ContentConstants.ERR_INVALID,
                        "A folder cannot have a content type");
            }
            JsonNode value = body.get("definitionId");
            String definitionId = value == null || value.isNull() ? null
                    : value.asString();
            if (definitionId != null) {
                definitionService.required(tenant, definitionId);
            }
            for (ContentItemEntity row : chain(tenant, item)) {
                row.setDefinitionId(definitionId);
                touch(row, caller);
                repository.save(row);
            }
            changed = true;
            audit(caller, "definition", item);
        }
        if (body.has("parentFolderId")) {
            move(ctx, caller, item, text(body, "parentFolderId"));
            changed = true;
        }
        if (!changed) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "Nothing to update");
        }
        return view(ctx, caller, requiredItem(tenant, id));
    }

    private void move(ContentPermissionService.Context ctx, ContentCaller caller,
                      ContentItemEntity item, String parentFolderId) {
        if (item.isFolder() && item.isSpecial()) {
            throw specialFolder(item);
        }
        requirePermission(ctx, item, ContentConstants.PERM_MOVE_OR_COPY);
        ContentItemEntity parent = requiredWritableFolder(ctx, caller, parentFolderId);
        if (parent.getId().equals(item.getParentFolderId())) {
            return;
        }
        if (item.isFolder() && subtreeFolderIds(caller.effectiveTenant(), item)
                .contains(parent.getId())) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "A folder cannot be moved into itself");
        }
        ScopeFields scope = inheritScope(parent);
        List<ContentItemEntity> rows = item.isFolder()
                ? subtreeRows(caller.effectiveTenant(), item)
                : chain(caller.effectiveTenant(), item);
        for (ContentItemEntity row : rows) {
            if (row.getId().equals(item.getId())
                    || chainContains(rows, item, row)) {
                row.setParentFolderId(parent.getId());
            }
            applyScope(row, scope);
            touch(row, caller);
            repository.save(row);
        }
        audit(caller, "move", item);
    }

    @Transactional
    public Map<String, Object> copy(ContentCaller caller, String id,
                                    String parentFolderId) {
        var ctx = permissionService.context(caller);
        String tenant = caller.effectiveTenant();
        ContentItemEntity source = requiredItem(tenant, id);
        requirePermission(ctx, source, ContentConstants.PERM_MOVE_OR_COPY);
        ContentItemEntity parent = requiredWritableFolder(ctx, caller, parentFolderId);
        ContentItemEntity copied = copyInto(ctx, caller, source, parent);
        audit(caller, "copy", copied);
        return view(ctx, caller, copied);
    }

    private ContentItemEntity copyInto(ContentPermissionService.Context ctx,
                                       ContentCaller caller,
                                       ContentItemEntity source,
                                       ContentItemEntity parent) {
        String tenant = caller.effectiveTenant();
        ScopeFields scope = inheritScope(parent);
        String origin = scope.scopeType() != null
                && ContentConstants.ENGINE_SCOPES.contains(scope.scopeType())
                ? ContentConstants.ORIGIN_TASK : ContentConstants.ORIGIN_LIBRARY;
        if (source.isFolder()) {
            ContentItemEntity folder = newFolder(tenant, source.getName(),
                    parent.getId(), false, scope, caller.effectiveUser());
            folder.setOrigin(origin);
            folder = repository.save(folder);
            for (ContentItemEntity child : directChildren(tenant, source.getId())) {
                requirePermission(ctx, child, ContentConstants.PERM_VIEW);
                copyInto(ctx, caller, child, folder);
            }
            return folder;
        }
        ContentItemEntity latest = latest(tenant, source);
        ContentItemEntity item = newFile(tenant, latest.getName(),
                latest.getMimeType(), latest.getSize(), parent.getId(), scope,
                origin, caller.effectiveUser());
        item.setDefinitionId(latest.getDefinitionId());
        item.setMetadataJson(latest.getMetadataJson());
        item.setDescription(latest.getDescription());
        item.setUrl(latest.getUrl());
        if (latest.getStorageName() != null) {
            byte[] bytes = readBytes(latest);
            item.setStorageName(storeBytes(item.getId(),
                    fileTypeDetector.extensionOf(latest.getName()), bytes,
                    latest.getMimeType()));
        }
        return repository.save(item);
    }

    @Transactional
    public void delete(ContentCaller caller, String id) {
        var ctx = permissionService.context(caller);
        String tenant = caller.effectiveTenant();
        ContentItemEntity item = requiredItem(tenant, id);
        if (item.isFolder() && item.isSpecial()) {
            throw specialFolder(item);
        }
        requirePermission(ctx, item, ContentConstants.PERM_DELETE);
        if (item.isFolder()) {
            List<ContentItemEntity> rows = subtreeRows(tenant, item);
            for (ContentItemEntity row : rows) {
                if (row.isFolder() && row.isSpecial()) {
                    throw specialFolder(row);
                }
                requirePermission(ctx, row, ContentConstants.PERM_DELETE);
            }
            deleteRows(rows);
        } else {
            deleteRows(chain(tenant, item));
        }
        audit(caller, "delete", item);
    }

    /**
     * Hub DOC-11 admin delete: tenant-scoped, bypasses the Work
     * document permission (the Hub gate already ran) but keeps the
     * special-folder guard and the full chain/subtree cleanup. The
     * Hub layer writes the operator audit row.
     */
    @Transactional
    public void deleteForHub(String tenant, String id) {
        ContentItemEntity item = requiredItem(tenant, id);
        if (item.isFolder() && item.isSpecial()) {
            throw specialFolder(item);
        }
        if (item.isFolder()) {
            List<ContentItemEntity> rows = subtreeRows(tenant, item);
            for (ContentItemEntity row : rows) {
                if (row.isFolder() && row.isSpecial()) {
                    throw specialFolder(row);
                }
            }
            deleteRows(rows);
        } else {
            deleteRows(chain(tenant, item));
        }
    }

    /** Hub DOC-11 admin download: tenant-scoped, latest version. */
    @Transactional(readOnly = true)
    public DownloadedFile downloadForHub(String tenant, String id) {
        ContentItemEntity item = requiredItem(tenant, id);
        ContentItemEntity target = latest(tenant, item);
        if (target.isFolder()) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "A folder has no file data");
        }
        return new DownloadedFile(target.getName(), target.getMimeType(),
                target.getSize(), readBytes(target));
    }

    /**
     * Delete rows + bytes + legacy links (form_file row / engine
     * attachment) + DOC-08 rendition cache rows/bytes for every row, so
     * chain, folder-subtree and form-file deletes all clean renditions.
     */
    void deleteRows(List<ContentItemEntity> rows) {
        renditionService.deleteForItems(rows);
        Set<String> storageNames = new HashSet<>();
        for (ContentItemEntity row : rows) {
            if (row.getStorageName() != null) {
                storageNames.add(row.getStorageName());
            }
            if (row.getLegacyId() != null) {
                // Legacy row delete by PK via the driven port, in the
                // same position as before (renditions, legacy row,
                // engine attachment, rows, bytes).
                legacyFormFiles.deleteById(row.getTenantId(), row.getLegacyId());
                if (ContentConstants.ORIGIN_LEGACY.equals(row.getOrigin())) {
                    try {
                        taskService.deleteAttachment(row.getLegacyId());
                    } catch (RuntimeException ignored) {
                        // Attachment already gone; content row still deletes.
                    }
                }
            }
        }
        repository.deleteAll(rows);
        for (String storageName : storageNames) {
            try {
                storage.delete(storageName);
            } catch (IOException e) {
                throw new ContentException(ContentConstants.ERR_INVALID, 500,
                        ContentConstants.PROBLEM_CONTENT_NOT_AVAILABLE,
                        "File cannot be deleted: " + e.getMessage());
            }
        }
        // W2-GEN-5 stale half: document names are part of the task
        // search text, so every delete path that funnels through
        // here (content API, Hub delete, form-file delete, folder
        // subtree, version chain) must refresh the affected tasks.
        // The port refreshes after commit; a rollback above never
        // reaches this call with a committed delete.
        Map<String, Set<String>> taskIdsByTenant = new HashMap<>();
        for (ContentItemEntity row : rows) {
            if (row.isFolder()) {
                continue;
            }
            String taskId = row.getTaskId();
            if ((taskId == null || taskId.isBlank())
                    && ContentConstants.SCOPE_TASK.equals(
                            row.getScopeType())) {
                taskId = row.getScopeId();
            }
            if (taskId != null && !taskId.isBlank()) {
                taskIdsByTenant
                        .computeIfAbsent(row.getTenantId(),
                                tenant -> new HashSet<>())
                        .add(taskId);
            }
        }
        taskIdsByTenant.forEach(indexRefresh::taskDocumentsDeleted);
    }

    // --- Download / ZIP ----------------------------------------------------

    @Transactional
    public DownloadedFile download(ContentCaller caller, String id, boolean latest) {
        var ctx = permissionService.context(caller);
        String tenant = caller.effectiveTenant();
        ContentItemEntity item = requiredItem(tenant, id);
        requirePermission(ctx, item, ContentConstants.PERM_VIEW);
        ContentItemEntity target = latest ? latest(tenant, item) : item;
        if (target.isFolder()) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "A folder has no file data; use the folder ZIP download");
        }
        // P0 elements: downloads are audited like uploads/deletes.
        audit(caller, "download", target);
        return new DownloadedFile(target.getName(), target.getMimeType(),
                target.getSize(), readBytes(target));
    }

    /** Flat ZIP of every latest-version file in the subtree. */
    @Transactional
    public ZipDownload zip(ContentCaller caller, String folderId) {
        var ctx = permissionService.context(caller);
        String tenant = caller.effectiveTenant();
        List<ContentItemEntity> files;
        String zipName;
        if (ContentConstants.TOP_ID.equals(folderId)) {
            files = new ArrayList<>();
            files.addAll(subtreeLatestFiles(tenant, ensurePersonalFolder(caller)));
            files.addAll(subtreeLatestFiles(tenant, ensureWorkFolder(tenant)));
            zipName = ContentConstants.TOP_NAME + ".zip";
        } else {
            ContentItemEntity folder = requiredFolder(tenant, folderId);
            requirePermission(ctx, folder, ContentConstants.PERM_VIEW);
            files = subtreeLatestFiles(tenant, folder);
            zipName = folder.getName() + ".zip";
        }
        files = files.stream()
                .filter(f -> f.getStorageName() != null)
                .filter(f -> permissionService.can(ctx, f,
                        ContentConstants.PERM_VIEW))
                .sorted(Comparator.comparing(ContentItemEntity::getName,
                        String.CASE_INSENSITIVE_ORDER))
                .toList();
        Map<String, Integer> seen = new HashMap<>();
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             ZipOutputStream zip = new ZipOutputStream(out)) {
            for (ContentItemEntity file : files) {
                int count = seen.merge(file.getName(), 1, Integer::sum);
                String entryName = count == 1 ? file.getName()
                        : duplicateName(file.getName(), count);
                zip.putNextEntry(new ZipEntry(entryName));
                zip.write(readBytes(file));
                zip.closeEntry();
            }
            zip.finish();
            return new ZipDownload(zipName, out.toByteArray());
        } catch (IOException e) {
            throw new ContentException(ContentConstants.ERR_INVALID, 500,
                    ContentConstants.PROBLEM_CONTENT_NOT_AVAILABLE,
                    "ZIP cannot be created: " + e.getMessage());
        }
    }

    private String duplicateName(String name, int count) {
        String extension = fileTypeDetector.extensionOf(name);
        if (extension == null) {
            return name + " (" + count + ")";
        }
        String base = name.substring(0, name.length() - extension.length() - 1);
        return base + " (" + count + ")." + extension;
    }

    // --- Versions ----------------------------------------------------------

    @Transactional
    public Map<String, Object> newVersion(ContentCaller caller, String id,
                                          String uploadedName, byte[] bytes) {
        var ctx = permissionService.context(caller);
        String tenant = caller.effectiveTenant();
        ContentItemEntity item = requiredItem(tenant, id);
        requireEditable(ctx, item);
        if (item.isFolder()) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "A folder cannot have versions");
        }
        requireSize(bytes);
        String validationName = fileTypeDetector.sanitizeName(uploadedName);
        FileTypeDetector.Detected detected = fileTypeDetector.detectStrict(
                validationName == null ? item.getName() : validationName, bytes);
        ContentItemEntity latest = latest(tenant, item);
        ContentItemEntity version = newVersionRow(caller, latest,
                detected.mimeType(), bytes.length);
        version.setStorageName(storeBytes(version.getId(), detected.extension(),
                bytes, detected.mimeType()));
        version = repository.save(version);
        audit(caller, "newVersion", version);
        return view(ctx, caller, version);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> versions(ContentCaller caller, String id) {
        var ctx = permissionService.context(caller);
        String tenant = caller.effectiveTenant();
        ContentItemEntity item = requiredItem(tenant, id);
        requirePermission(ctx, item, ContentConstants.PERM_VIEW);
        Map<String, String> names = definitionService.namesById(tenant);
        return chain(tenant, item).stream()
                .map(row -> viewMapper.itemView(ctx, row, names))
                .toList();
    }

    @Transactional
    public Map<String, Object> revert(ContentCaller caller, String id,
                                      String targetId) {
        var ctx = permissionService.context(caller);
        String tenant = caller.effectiveTenant();
        ContentItemEntity item = requiredItem(tenant, id);
        requireEditable(ctx, item);
        ContentItemEntity target = requiredItem(tenant, targetId);
        if (item.isFolder() || target.isFolder()
                || !chainKey(item).equals(chainKey(target))) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "Revert target is not a version of this item");
        }
        ContentItemEntity latest = latest(tenant, item);
        ContentItemEntity version = newVersionRow(caller, latest,
                target.getMimeType(), target.getSize());
        // Same chain: sharing the target's bytes is safe, chain delete
        // removes storage names once.
        version.setStorageName(target.getStorageName());
        version.setUrl(target.getUrl());
        version = repository.save(version);
        audit(caller, "revert", version);
        return view(ctx, caller, version);
    }

    private ContentItemEntity newVersionRow(ContentCaller caller,
                                            ContentItemEntity latest,
                                            String mimeType, long size) {
        ContentItemEntity version = new ContentItemEntity();
        version.setId(UUID.randomUUID().toString());
        version.setTenantId(latest.getTenantId());
        version.setName(latest.getName());
        version.setMimeType(mimeType);
        version.setSize(size);
        version.setParentFolderId(latest.getParentFolderId());
        version.setFolder(false);
        version.setSpecial(false);
        version.setScopeType(latest.getScopeType());
        version.setScopeId(latest.getScopeId());
        version.setTaskId(latest.getTaskId());
        version.setProcessInstanceId(latest.getProcessInstanceId());
        version.setDefinitionId(latest.getDefinitionId());
        version.setMetadataJson(latest.getMetadataJson());
        version.setVersion(latest.getVersion() + 1);
        version.setVersionParentId(chainKey(latest));
        version.setOrigin(latest.getOrigin());
        version.setDescription(latest.getDescription());
        Instant now = Instant.now();
        version.setCreatedBy(caller.effectiveUser());
        version.setCreatedAt(now);
        version.setLastModifiedBy(caller.effectiveUser());
        version.setLastModifiedAt(now);
        return version;
    }

    // --- Metadata / definitions --------------------------------------------

    @Transactional
    public Map<String, Object> saveMetadata(ContentCaller caller, String id,
                                            JsonNode body) {
        var ctx = permissionService.context(caller);
        String tenant = caller.effectiveTenant();
        List<JsonNode> attachments = new ArrayList<>();
        if (body != null && body.has("attachments")
                && body.get("attachments").isArray()) {
            body.get("attachments").forEach(attachments::add);
        } else if (body != null && body.has("metadataProperties")) {
            attachments.add(body);
        } else {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "attachments with metadataProperties are required");
        }
        if (attachments.isEmpty()) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "attachments with metadataProperties are required");
        }
        ContentItemEntity first = null;
        for (JsonNode attachment : attachments) {
            String itemId = text(attachment, "id");
            ContentItemEntity item = requiredItem(tenant,
                    itemId == null ? id : itemId);
            requireEditable(ctx, item);
            if (item.isFolder()) {
                throw ContentException.invalid(ContentConstants.ERR_INVALID,
                        "A folder cannot have metadata");
            }
            JsonNode properties = attachment.get("metadataProperties");
            if (properties == null || !properties.isObject()) {
                throw ContentException.invalid(ContentConstants.ERR_INVALID,
                        "metadataProperties object is required");
            }
            String definitionId = null;
            boolean definitionPresent = properties.has("type");
            if (definitionPresent && !properties.get("type").isNull()) {
                definitionId = properties.get("type").asString();
                definitionService.required(tenant, definitionId);
            }
            for (ContentItemEntity row : chain(tenant, item)) {
                row.setMetadataJson(properties.toString());
                if (definitionPresent) {
                    row.setDefinitionId(definitionId);
                }
                touch(row, caller);
                repository.save(row);
            }
            if (first == null) {
                first = item;
            }
            audit(caller, "metadata", item);
        }
        return view(ctx, caller, requiredItem(tenant, first.getId()));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> metadata(ContentCaller caller, String id) {
        var ctx = permissionService.context(caller);
        ContentItemEntity item = requiredItem(caller.effectiveTenant(), id);
        requirePermission(ctx, item, ContentConstants.PERM_VIEW);
        return viewMapper.metadataProperties(item);
    }

    @Transactional
    public Map<String, Object> definitions(ContentCaller caller) {
        return definitionService.listView(caller.effectiveTenant());
    }

    @Transactional
    public Map<String, Object> scopedDefinitions(ContentCaller caller, String kind,
                                                 String scopeId) {
        String scopeType = switch (kind) {
            case "tasks" -> ContentConstants.SCOPE_TASK;
            case "case-instances" -> ContentConstants.SCOPE_CMMN;
            case "process-instances" -> ContentConstants.SCOPE_BPMN;
            default -> null;
        };
        if (scopeType == null || scopeResolver.resolve(
                caller.effectiveTenant(), scopeType, scopeId) == null) {
            throw scopeNotFound(scopeType, scopeId);
        }
        return definitionService.listView(caller.effectiveTenant());
    }

    /**
     * DOC-06 Document Gallery query: latest-version files of the
     * caller's tenant filtered by scope, content-model keys, name
     * substring and mime type, restricted to items the caller may view
     * (another user's Personal files never appear), newest first.
     * {@code maxRows} is clamped to 1..200.
     */
    @Transactional
    public Map<String, Object> queryGallery(ContentCaller caller,
                                            String scopeType, String scopeId,
                                            List<String> definitionKeys,
                                            String nameLike, String mimeType,
                                            int maxRows) {
        var ctx = permissionService.context(caller);
        String tenant = caller.effectiveTenant();
        Set<String> definitionIds = definitionKeys == null
                || definitionKeys.isEmpty() ? null
                : new HashSet<>(definitionService.idsForKeys(tenant,
                        definitionKeys));
        String nameNeedle = nameLike == null || nameLike.isBlank() ? null
                : nameLike.toLowerCase(Locale.ROOT);
        List<ContentItemEntity> files = latestPerChain(
                repository.findByTenantId(tenant)).stream()
                .filter(item -> !item.isFolder())
                .filter(item -> scopeType == null
                        || scopeType.equals(item.getScopeType()))
                .filter(item -> scopeId == null
                        || scopeId.equals(item.getScopeId())
                        || scopeId.equals(item.getTaskId())
                        || scopeId.equals(item.getProcessInstanceId()))
                .filter(item -> definitionIds == null
                        || definitionIds.contains(item.getDefinitionId()))
                .filter(item -> nameNeedle == null || item.getName()
                        .toLowerCase(Locale.ROOT).contains(nameNeedle))
                .filter(item -> mimeType == null
                        || mimeType.equals(item.getMimeType()))
                .filter(item -> permissionService.can(ctx, item,
                        ContentConstants.PERM_VIEW))
                .sorted(Comparator.comparing(
                        ContentItemEntity::getLastModifiedAt).reversed())
                .limit(Math.max(1, Math.min(200, maxRows)))
                .toList();
        return Map.of("items", sortedViews(ctx, caller, files,
                "lastModified", "desc"));
    }

    // --- Legacy adapter reads ----------------------------------------------

    /** Latest form-origin files of the tenant, newest first. */
    @Transactional(readOnly = true)
    public List<ContentItemEntity> listFormFiles(String tenant) {
        return latestPerChain(repository
                .findByTenantIdAndOriginOrderByCreatedAtDescIdDesc(
                        tenant, ContentConstants.ORIGIN_FORM));
    }

    /** Form-origin item or 404 (library items are not form files). */
    @Transactional(readOnly = true)
    public ContentItemEntity requiredFormFile(String tenant, String fileId) {
        ContentItemEntity item = requiredItem(tenant, fileId);
        if (!ContentConstants.ORIGIN_FORM.equals(item.getOrigin()) || item.isFolder()) {
            throw ContentException.notFound("File " + fileId + " not found");
        }
        return latest(tenant, item);
    }

    /** Only the creator (or system) may delete a form file. */
    @Transactional
    public void deleteFormFile(ContentCaller caller, String fileId) {
        deleteFormFile(caller, fileId,
                ContentFileService.DeletePolicy.NEW_ONLY);
    }

    /**
     * DOC-06 delete policy on top of creator-or-system: {@code none}
     * blocks every non-system delete, {@code newOnly} blocks deleting a
     * file a successful submission already referenced, {@code all}
     * keeps the creator rule only. The policy comes from the form
     * definition (resolved by the caller), never from the client.
     */
    @Transactional
    public void deleteFormFile(ContentCaller caller, String fileId,
                               ContentFileService.DeletePolicy allowDelete) {
        String tenant = caller.effectiveTenant();
        ContentItemEntity item = requiredFormFile(tenant, fileId);
        if (!caller.system()
                && !caller.effectiveUser().equals(item.getCreatedBy())) {
            throw ContentException.forbidden(
                    "Only the user who uploaded this file can delete it");
        }
        if (!caller.system()) {
            if (allowDelete == ContentFileService.DeletePolicy.NONE) {
                throw ContentException.forbidden(
                        "Deleting files is not allowed for this field");
            }
            if (allowDelete == ContentFileService.DeletePolicy.NEW_ONLY
                    && item.getSubmittedAt() != null) {
                throw ContentException.forbidden(
                        "Only newly uploaded files can be deleted");
            }
        }
        deleteRows(chain(tenant, item));
        audit(caller, "delete", item);
    }

    @Transactional(readOnly = true)
    public byte[] formFileBytes(String tenant, String fileId) {
        return readBytes(requiredFormFile(tenant, fileId));
    }

    /** Latest files attached to a task (any origin), newest first. */
    @Transactional(readOnly = true)
    public List<ContentItemEntity> listTaskDocuments(String tenant, String taskId) {
        List<ContentItemEntity> files = new ArrayList<>(repository
                .findByTenantIdAndTaskId(tenant, taskId).stream()
                .filter(item -> !item.isFolder())
                .toList());
        // Documents only on root instance: root case documents are
        // visible from child tasks [docs].
        String caseId = documentScopePolicy.caseIdOf(
                ContentConstants.SCOPE_TASK, taskId);
        if (caseId != null && documentScopePolicy.configForCase(tenant, caseId)
                .documentsOnlyOnRootInstance()) {
            String rootId = documentScopePolicy.rootCaseId(caseId);
            if (rootId != null) {
                repository.findByTenantIdAndScopeTypeAndScopeIdAndSpecialTrue(
                                tenant, ContentConstants.SCOPE_CMMN, rootId)
                        .stream().findFirst().ifPresent(rootFolder ->
                                files.addAll(subtreeLatestFiles(tenant, rootFolder)));
            }
        }
        List<ContentItemEntity> latest = latestPerChain(files);
        latest.sort(Comparator.comparing(ContentItemEntity::getCreatedAt)
                .reversed());
        return latest;
    }

    /**
     * Bytes of a task document by content id or legacy attachment id.
     * Legacy URL attachments have no bytes: 404 contentNotAvailable.
     */
    @Transactional(readOnly = true)
    public byte[] taskDocumentBytes(String tenant, String taskId, String documentId) {
        ContentItemEntity item = repository.findByIdAndTenantId(documentId, tenant)
                .or(() -> repository.findByTenantIdAndLegacyId(tenant, documentId))
                .orElseThrow(() -> ContentException.notFound(
                        "Document " + documentId + " not found"));
        if (!taskId.equals(item.getTaskId()) || item.isFolder()) {
            throw ContentException.notFound("Document " + documentId + " not found");
        }
        return readBytes(latest(tenant, item));
    }

    public Map<String, Object> itemViewFor(ContentCaller caller,
                                           ContentItemEntity item) {
        var ctx = permissionService.context(caller);
        return view(ctx, caller, item);
    }

    /** Item view by id in the caller's tenant (step 4 api contract). */
    public Map<String, Object> itemViewFor(ContentCaller caller, String itemId) {
        return itemViewFor(caller,
                requiredItem(caller.effectiveTenant(), itemId));
    }

    // --- Internals -----------------------------------------------------------

    private Map<String, Object> view(ContentPermissionService.Context ctx,
                                     ContentCaller caller,
                                     ContentItemEntity item) {
        return viewMapper.itemView(ctx, item,
                definitionService.namesById(caller.effectiveTenant()),
                definitionService.keysById(caller.effectiveTenant()));
    }

    private List<Map<String, Object>> sortedViews(
            ContentPermissionService.Context ctx, ContentCaller caller,
            List<ContentItemEntity> items, String sort, String order) {
        List<ContentItemEntity> sorted = new ArrayList<>(items);
        Comparator<ContentItemEntity> byField = "name".equals(sort)
                ? Comparator.comparing(ContentItemEntity::getName,
                        String.CASE_INSENSITIVE_ORDER)
                : Comparator.comparing(ContentItemEntity::getLastModifiedAt,
                        Comparator.nullsLast(Comparator.naturalOrder()));
        if ("desc".equalsIgnoreCase(order == null ? "" : order)
                || (order == null && !"name".equals(sort))) {
            byField = byField.reversed();
        }
        // Folders first, then the requested sort (own-decision).
        sorted.sort(Comparator.comparing(ContentItemEntity::isFolder).reversed()
                .thenComparing(byField)
                .thenComparing(ContentItemEntity::getId));
        Map<String, String> names =
                definitionService.namesById(caller.effectiveTenant());
        Map<String, String> keys =
                definitionService.keysById(caller.effectiveTenant());
        return sorted.stream()
                .map(item -> viewMapper.itemView(ctx, item, names, keys))
                .toList();
    }

    private ContentItemEntity requiredItem(String tenant, String id) {
        if (id == null || id.isBlank()) {
            throw ContentException.notFound("Content item not found");
        }
        return repository.findByIdAndTenantId(id, tenant)
                .orElseThrow(() -> ContentException.notFound(
                        "Content item " + id + " not found"));
    }

    private ContentItemEntity requiredFolder(String tenant, String folderId) {
        ContentItemEntity folder = requiredItem(tenant, folderId);
        if (!folder.isFolder()) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "Content item " + folderId + " is not a folder");
        }
        return folder;
    }

    /** Folder the caller may create in; Top/Work roots are read-only. */
    private ContentItemEntity requiredWritableFolder(
            ContentPermissionService.Context ctx, ContentCaller caller,
            String parentFolderId) {
        if (parentFolderId == null || parentFolderId.isBlank()
                || ContentConstants.TOP_ID.equals(parentFolderId)) {
            throw new ContentException(ContentConstants.ERR_FORBIDDEN, 403,
                    ContentConstants.PROBLEM_READ_ONLY_FOLDER,
                    "Cannot create directly in Top");
        }
        ContentItemEntity parent = requiredFolder(caller.effectiveTenant(),
                parentFolderId);
        if (permissionService.isWorkRoot(parent)) {
            throw new ContentException(ContentConstants.ERR_FORBIDDEN, 403,
                    ContentConstants.PROBLEM_READ_ONLY_FOLDER,
                    "Cannot create directly in Work");
        }
        requirePermission(ctx, parent, ContentConstants.PERM_CREATE);
        return parent;
    }

    private void requirePermission(ContentPermissionService.Context ctx,
                                   ContentItemEntity item, String permission) {
        if (!permissionService.can(ctx, item, permission)) {
            throw ContentException.forbidden(
                    "Permission " + permission + " is required");
        }
    }

    private void requireEditable(ContentPermissionService.Context ctx,
                                 ContentItemEntity item) {
        if (item.isFolder() && item.isSpecial()) {
            throw specialFolder(item);
        }
        requirePermission(ctx, item, ContentConstants.PERM_EDIT);
    }

    private ContentException specialFolder(ContentItemEntity item) {
        return new ContentException(ContentConstants.ERR_FORBIDDEN, 403,
                ContentConstants.PROBLEM_SPECIAL_FOLDER,
                "Special folder content item " + item.getId()
                        + " can't be changed or deleted");
    }

    private ContentException scopeNotFound(String scopeType, String scopeId) {
        return new ContentException(ContentConstants.ERR_NOT_FOUND, 404,
                ContentConstants.PROBLEM_SCOPE_NOT_FOUND,
                "No " + scopeType + " found for id " + scopeId);
    }

    private String chainKey(ContentItemEntity item) {
        return item.getVersionParentId() == null
                ? item.getId() : item.getVersionParentId();
    }

    private List<ContentItemEntity> chain(String tenant, ContentItemEntity item) {
        List<ContentItemEntity> rows = repository
                .findByTenantIdAndVersionParentIdOrderByVersionDesc(
                        tenant, chainKey(item));
        return rows.isEmpty() ? List.of(item) : rows;
    }

    private ContentItemEntity latest(String tenant, ContentItemEntity item) {
        List<ContentItemEntity> rows = chain(tenant, item);
        return rows.get(0);
    }

    private List<ContentItemEntity> latestPerChain(List<ContentItemEntity> rows) {
        Map<String, ContentItemEntity> byChain = new LinkedHashMap<>();
        for (ContentItemEntity row : rows) {
            byChain.merge(chainKey(row), row,
                    (a, b) -> a.getVersion() >= b.getVersion() ? a : b);
        }
        return new ArrayList<>(byChain.values());
    }

    private List<ContentItemEntity> directChildren(String tenant, String folderId) {
        List<ContentItemEntity> children =
                repository.findByTenantIdAndParentFolderId(tenant, folderId);
        List<ContentItemEntity> folders = children.stream()
                .filter(ContentItemEntity::isFolder).toList();
        List<ContentItemEntity> files = latestPerChain(children.stream()
                .filter(item -> !item.isFolder()).toList());
        List<ContentItemEntity> result = new ArrayList<>(folders);
        result.addAll(files);
        return result;
    }

    private List<ContentItemEntity> subtreeRows(String tenant,
                                                ContentItemEntity root) {
        List<ContentItemEntity> rows = new ArrayList<>();
        List<ContentItemEntity> queue = new ArrayList<>(List.of(root));
        Set<String> seenFolders = new HashSet<>();
        while (!queue.isEmpty()) {
            ContentItemEntity folder = queue.remove(queue.size() - 1);
            if (!seenFolders.add(folder.getId())) {
                continue;
            }
            rows.add(folder);
            for (ContentItemEntity child : repository
                    .findByTenantIdAndParentFolderId(tenant, folder.getId())) {
                if (child.isFolder()) {
                    queue.add(child);
                } else {
                    rows.add(child);
                }
            }
        }
        return rows;
    }

    private Set<String> subtreeFolderIds(String tenant, ContentItemEntity root) {
        Set<String> ids = new HashSet<>();
        for (ContentItemEntity row : subtreeRows(tenant, root)) {
            if (row.isFolder()) {
                ids.add(row.getId());
            }
        }
        return ids;
    }

    private List<ContentItemEntity> subtreeLatestFiles(String tenant,
                                                       ContentItemEntity root) {
        List<ContentItemEntity> files = subtreeRows(tenant, root).stream()
                .filter(item -> !item.isFolder())
                .toList();
        return latestPerChain(files);
    }

    private boolean chainContains(List<ContentItemEntity> rows,
                                  ContentItemEntity item,
                                  ContentItemEntity row) {
        return chainKey(item).equals(chainKey(row));
    }

    private List<Map<String, Object>> folderPath(String tenant,
                                                 ContentItemEntity folder) {
        List<Map<String, Object>> path = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        ContentItemEntity current = folder;
        while (current != null && seen.add(current.getId())) {
            path.add(0, viewMapper.pathEntry(current.getId(), current.getName()));
            String parentId = current.getParentFolderId();
            current = parentId == null ? null
                    : repository.findByIdAndTenantId(parentId, tenant).orElse(null);
        }
        path.add(0, viewMapper.pathEntry(ContentConstants.TOP_ID,
                ContentConstants.TOP_NAME));
        return path;
    }

    private ScopeFields inheritScope(ContentItemEntity parent) {
        if (ContentConstants.SCOPE_USER.equals(parent.getScopeType())) {
            return new ScopeFields(ContentConstants.SCOPE_USER,
                    parent.getScopeId(), null, null);
        }
        if (parent.getScopeType() != null
                && ContentConstants.ENGINE_SCOPES.contains(parent.getScopeType())) {
            String taskId = ContentConstants.SCOPE_TASK.equals(parent.getScopeType())
                    ? parent.getScopeId() : parent.getTaskId();
            return new ScopeFields(parent.getScopeType(), parent.getScopeId(),
                    taskId, parent.getProcessInstanceId());
        }
        return new ScopeFields(null, null, null, null);
    }

    private void applyScope(ContentItemEntity row, ScopeFields scope) {
        row.setScopeType(scope.scopeType());
        row.setScopeId(scope.scopeId());
        row.setTaskId(scope.taskId());
        row.setProcessInstanceId(scope.processInstanceId());
    }

    private ContentItemEntity newFolder(String tenant, String name,
                                        String parentFolderId, boolean special,
                                        ScopeFields scope, String creator) {
        ContentItemEntity folder = baseItem(tenant, name,
                ContentConstants.MIME_FOLDER, 0, parentFolderId, scope,
                ContentConstants.ORIGIN_LIBRARY, creator);
        folder.setFolder(true);
        folder.setSpecial(special);
        return folder;
    }

    private ContentItemEntity newFile(String tenant, String name, String mimeType,
                                      long size, String parentFolderId,
                                      ScopeFields scope, String origin,
                                      String creator) {
        ContentItemEntity item = baseItem(tenant, name, mimeType, size,
                parentFolderId, scope, origin, creator);
        item.setFolder(false);
        item.setSpecial(false);
        return item;
    }

    private ContentItemEntity baseItem(String tenant, String name, String mimeType,
                                       long size, String parentFolderId,
                                       ScopeFields scope, String origin,
                                       String creator) {
        ContentItemEntity item = new ContentItemEntity();
        item.setId(UUID.randomUUID().toString());
        item.setTenantId(tenant);
        item.setName(name);
        item.setMimeType(mimeType);
        item.setSize(size);
        item.setParentFolderId(parentFolderId);
        applyScope(item, scope);
        item.setMetadataJson("{}");
        item.setVersion(1);
        item.setVersionParentId(item.getId());
        item.setOrigin(origin);
        Instant now = Instant.now();
        item.setCreatedBy(creator);
        item.setCreatedAt(now);
        item.setLastModifiedBy(creator);
        item.setLastModifiedAt(now);
        return item;
    }

    private void touch(ContentItemEntity row, ContentCaller caller) {
        row.setLastModifiedBy(caller.effectiveUser());
        row.setLastModifiedAt(Instant.now());
    }

    private String storeBytes(String itemId, String extension, byte[] bytes,
                              String mimeType) {
        String storageName = itemId + (extension == null ? "" : "." + extension);
        try {
            storage.put(storageName, new ByteArrayInputStream(bytes),
                    bytes.length, mimeType);
        } catch (IOException e) {
            throw new ContentException(ContentConstants.ERR_INVALID, 500,
                    ContentConstants.PROBLEM_CONTENT_NOT_AVAILABLE,
                    "File cannot be stored: " + e.getMessage());
        }
        return storageName;
    }

    private byte[] readBytes(ContentItemEntity item) {
        if (item.getStorageName() == null) {
            throw new ContentException(ContentConstants.ERR_NOT_FOUND, 404,
                    ContentConstants.PROBLEM_CONTENT_NOT_AVAILABLE,
                    "Content item " + item.getId() + " has no file data");
        }
        try {
            InputStream in = storage.open(item.getStorageName()).orElse(null);
            if (in == null) {
                throw new ContentException(ContentConstants.ERR_NOT_FOUND, 404,
                        ContentConstants.PROBLEM_CONTENT_NOT_AVAILABLE,
                        "Content item " + item.getId() + " has no file data");
            }
            try (in) {
                return in.readAllBytes();
            }
        } catch (IOException e) {
            throw new ContentException(ContentConstants.ERR_INVALID, 500,
                    ContentConstants.PROBLEM_CONTENT_NOT_AVAILABLE,
                    "File cannot be read: " + e.getMessage());
        }
    }

    private void requireSize(byte[] bytes) {
        if (bytes != null && bytes.length > maxSizeBytes) {
            throw new ContentException(ContentConstants.ERR_INVALID, 413,
                    ContentConstants.PROBLEM_FILE_TOO_LARGE,
                    "File exceeds the maximum size of " + maxSizeBytes + " bytes");
        }
    }

    private String requiredName(String name) {
        String clean = fileTypeDetector.sanitizeName(name);
        if (clean == null) {
            throw ContentException.invalid(ContentConstants.ERR_INVALID,
                    "name is required");
        }
        return clean.length() > 255 ? clean.substring(0, 255) : clean;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }

    private void audit(ContentCaller caller, String action,
                       ContentItemEntity item) {
        var event = AuditTrail.AuditEvent.user(
                caller.effectiveTenant(), AuditDefaults.CONTENT, action,
                caller.system() ? null : caller.effectiveUser(),
                "contentItem", item.getId(), AuditDefaults.SUCCESS,
                item.getName());
        // Document on a case/process/task also lands on that
        // instance's scoped trail (one timeline per instance); a
        // task-scoped document resolves up to its case/process.
        String[] scope = trailScope(item);
        if (scope != null) {
            // Task-scoped document: the task id may live only in
            // scopeId (taskId column empty); without it the event
            // is invisible on the task trail (wave1b adv-1).
            String subScope = item.getTaskId() != null
                    ? item.getTaskId()
                    : ContentConstants.SCOPE_TASK.equals(
                            item.getScopeType())
                            ? item.getScopeId() : null;
            event = event.withScope(scope[0], scope[1],
                    subScope, "document", action);
        }
        auditService.record(event);
    }

    /** {scopeType, scopeId} for the audit trail, or null. */
    private String[] trailScope(ContentItemEntity item) {
        if (item.getScopeType() == null || item.getScopeId() == null
                || !ContentConstants.ENGINE_SCOPES.contains(
                        item.getScopeType())) {
            return null;
        }
        if (!ContentConstants.SCOPE_TASK.equals(item.getScopeType())) {
            return new String[] {item.getScopeType(), item.getScopeId()};
        }
        if (item.getProcessInstanceId() != null) {
            return new String[] {ContentConstants.SCOPE_BPMN,
                    item.getProcessInstanceId()};
        }
        try {
            var task = taskService.createTaskQuery()
                    .taskId(item.getScopeId()).singleResult();
            if (task != null && task.getScopeId() != null) {
                return new String[] {ContentConstants.SCOPE_CMMN,
                        task.getScopeId()};
            }
            if (task != null && task.getProcessInstanceId() != null) {
                return new String[] {ContentConstants.SCOPE_BPMN,
                        task.getProcessInstanceId()};
            }
        } catch (RuntimeException ignored) {
            // fall through to the task scope itself
        }
        return new String[] {item.getScopeType(), item.getScopeId()};
    }

    private Set<String> parseExtensions(String extensions) {
        Set<String> result = new HashSet<>();
        for (String extension : extensions.split(",")) {
            String clean = extension.trim().toLowerCase(Locale.ROOT)
                    .replaceFirst("^\\.", "");
            if (!clean.isBlank()) {
                result.add(clean);
            }
        }
        return Set.copyOf(result);
    }
}
