package com.example.spike.recordmodel.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryException;
import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.recordmodel.api.CompatibilityReport;
import com.example.spike.recordmodel.api.DefinitionIssue;
import com.example.spike.recordmodel.api.DefinitionValidator;
import com.example.spike.recordmodel.api.ErrorCodes;
import com.example.spike.recordmodel.api.InstanceCountPort;
import com.example.spike.recordmodel.api.RecordDefinitionService;
import com.example.spike.recordmodel.api.RecordModelException;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.RecordTypeDefinition.DefinitionStatus;
import com.example.spike.recordmodel.domain.CanonicalDefinition;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Vòng đời định nghĩa: draft → validate → publish đóng băng.
 *
 * <p>Publish là điểm đóng băng bất biến: nội dung đã publish không sửa
 * được nữa (sửa draft tạo version mới), {@code contentHash} SHA-256
 * trên JSON chuẩn hoá được kiểm lại mỗi lần đọc bản published/retired
 * để phát hiện sửa ngoài hệ thống. Thay đổi breaking khi loại đã có
 * instance bị từ chối kèm danh sách + số instance; không đếm được
 * instance cũng từ chối (fail-closed, cổng E5).
 */
@Service
public class RecordDefinitionServiceImpl implements RecordDefinitionService {

    /** Kết quả validate đầy đủ cho lớp http: issue + tương thích. */
    public record ValidationResult(List<DefinitionIssue> issues,
                                   CompatibilityReport compatibility) {
    }

    private final RecordDefinitionRepository repository;
    private final DefinitionValidator validator;
    private final DataDictionaryService dictionaryService;
    private final InstanceCountPort instanceCounter;
    private final Clock clock;

    @Autowired
    public RecordDefinitionServiceImpl(RecordDefinitionRepository repository,
                                       DefinitionValidator validator,
                                       DataDictionaryService dictionaryService,
                                       InstanceCountPort instanceCounter) {
        this(repository, validator, dictionaryService, instanceCounter,
                Clock.systemUTC());
    }

    RecordDefinitionServiceImpl(RecordDefinitionRepository repository,
                                DefinitionValidator validator,
                                DataDictionaryService dictionaryService,
                                InstanceCountPort instanceCounter,
                                Clock clock) {
        this.repository = repository;
        this.validator = validator;
        this.dictionaryService = dictionaryService;
        this.instanceCounter = instanceCounter;
        this.clock = clock;
    }

    @Transactional
    @Override
    public RecordTypeDefinition saveDraft(String tenantId, String userId,
                                          RecordTypeDefinition draft) {
        requireActor(tenantId, userId);
        if (draft == null || draft.typeKey() == null || draft.typeKey().isBlank()) {
            throw invalid("Định nghĩa draft phải có typeKey");
        }
        if (draft.tenantId() != null && !draft.tenantId().isBlank()
                && !draft.tenantId().equals(tenantId)) {
            throw invalid("tenantId trong nội dung không khớp tenant của người gọi");
        }
        String typeKey = draft.typeKey().trim();
        int version = repository.findDraft(tenantId, typeKey)
                .map(RecordTypeDefinition::version)
                .orElseGet(() -> repository.maxVersion(tenantId, typeKey) + 1);
        RecordTypeDefinition normalized = normalize(draft, tenantId, typeKey,
                version, DefinitionStatus.DRAFT, null);
        try {
            return repository.upsertDraft(normalized, userId, Instant.now(clock));
        } catch (DuplicateKeyException e) {
            throw conflict("Draft của loại " + typeKey
                    + " vừa bị thao tác khác thay đổi, nạp lại rồi lưu tiếp");
        }
    }

    @Override
    public Optional<RecordTypeDefinition> draft(String tenantId, String typeKey) {
        requireTenant(tenantId);
        return repository.findDraft(tenantId, typeKey);
    }

    @Override
    public Optional<RecordTypeDefinition> published(String tenantId, String typeKey) {
        requireTenant(tenantId);
        return repository.findPublished(tenantId, typeKey)
                .map(this::verifyFrozen);
    }

    @Override
    public Optional<RecordTypeDefinition> publishedVersion(String tenantId,
                                                           String typeKey,
                                                           int version) {
        requireTenant(tenantId);
        return repository.findVersion(tenantId, typeKey, version)
                .map(this::verifyFrozen);
    }

    @Override
    public List<RecordTypeDefinition> versions(String tenantId, String typeKey) {
        requireTenant(tenantId);
        return repository.findVersions(tenantId, typeKey).stream()
                .map(this::verifyFrozen)
                .toList();
    }

    /** Định nghĩa hiện hành từng loại (draft ưu tiên) cho danh sách ở http. */
    @Override
    public List<RecordTypeDefinition> listCurrent(String tenantId) {
        requireTenant(tenantId);
        List<RecordTypeDefinition> result = new ArrayList<>();
        for (String typeKey : repository.findTypeKeys(tenantId)) {
            Optional<RecordTypeDefinition> current = repository
                    .findDraft(tenantId, typeKey)
                    .or(() -> repository.findPublished(tenantId, typeKey));
            current.ifPresent(result::add);
        }
        return result;
    }

    @Override
    public CompatibilityReport validate(String tenantId, String typeKey) {
        return validateDetailed(tenantId, typeKey).compatibility();
    }

    public ValidationResult validateDetailed(String tenantId, String typeKey) {
        requireTenant(tenantId);
        RecordTypeDefinition draft = requireDraft(tenantId, typeKey);
        DataDictionaryDefinition dictionary = resolveDictionary(draft);
        List<DefinitionIssue> issues = validator.validate(draft, dictionary);
        RecordTypeDefinition previous = repository
                .findPublished(tenantId, typeKey).orElse(null);
        long instanceCount = countInstancesOrUnknown(tenantId, typeKey);
        CompatibilityReport report =
                validator.compatibility(draft, previous, instanceCount);
        List<String> warnings = new ArrayList<>(report.warnings());
        issues.stream()
                .filter(issue -> issue.severity() == DefinitionIssue.Severity.WARNING)
                .forEach(issue -> warnings.add(issue.message()));
        if (instanceCount < 0 && !report.breakingChanges().isEmpty()) {
            warnings.add("Chưa đếm được instance hiện có: publish thay đổi "
                    + "breaking sẽ bị từ chối cho tới khi đếm được");
        }
        CompatibilityReport merged = new CompatibilityReport(report.compatible(),
                report.additiveChanges(), report.breakingChanges(), warnings,
                instanceCount);
        return new ValidationResult(issues, merged);
    }

    @Transactional
    @Override
    public RecordTypeDefinition publish(String tenantId, String userId,
                                        String typeKey) {
        requireActor(tenantId, userId);
        RecordTypeDefinition draft = requireDraft(tenantId, typeKey);
        DataDictionaryDefinition dictionary = resolveDictionary(draft);
        List<DefinitionIssue> issues = validator.validate(draft, dictionary);
        List<String> errors = issues.stream()
                .filter(issue -> issue.severity() == DefinitionIssue.Severity.ERROR)
                .map(DefinitionIssue::message)
                .toList();
        if (!errors.isEmpty()) {
            throw new RecordModelException(ErrorCodes.DEFINITION_INVALID, 400,
                    "Định nghĩa loại " + typeKey + " chưa publish được: "
                            + errors.size() + " lỗi cần sửa", errors);
        }
        RecordTypeDefinition previous = repository
                .findPublished(tenantId, typeKey).orElse(null);
        long instanceCount = countInstancesOrUnknown(tenantId, typeKey);
        CompatibilityReport report =
                validator.compatibility(draft, previous, instanceCount);
        if (!report.breakingChanges().isEmpty()) {
            if (instanceCount < 0) {
                throw new RecordModelException(
                        ErrorCodes.INSTANCE_COUNT_UNAVAILABLE, 503,
                        "Chưa đếm được instance của loại " + typeKey
                                + " nên không publish thay đổi breaking được",
                        report.breakingChanges());
            }
            if (instanceCount > 0) {
                throw new RecordModelException(
                        ErrorCodes.DEFINITION_BREAKING_CHANGE, 409,
                        "Loại " + typeKey + " đã có " + instanceCount
                                + " bản ghi: thay đổi breaking bị từ chối, "
                                + "cần chuyển đổi dữ liệu tường minh trước",
                        report.breakingChanges());
            }
        }
        String hash = CanonicalDefinition.contentHash(draft);
        RecordTypeDefinition published = normalize(draft, tenantId, typeKey,
                draft.version(), DefinitionStatus.PUBLISHED, hash);
        boolean frozen;
        try {
            frozen = repository.markPublished(published, userId, Instant.now(clock));
        } catch (DuplicateKeyException e) {
            throw conflict("Version " + draft.version() + " của loại " + typeKey
                    + " vừa bị thao tác khác publish");
        }
        if (!frozen) {
            throw conflict("Draft của loại " + typeKey
                    + " không còn ở trạng thái draft, nạp lại rồi publish tiếp");
        }
        return published;
    }

    /**
     * Dictionary theo dictionaryKey của định nghĩa; không khai thì null,
     * khai mà không tìm thấy thì null để validator báo lỗi tường minh
     * thay vì ném 404 của module dictionary.
     */
    public DataDictionaryDefinition resolveDictionary(RecordTypeDefinition definition) {
        if (definition.dictionaryKey() == null
                || definition.dictionaryKey().isBlank()) {
            return null;
        }
        try {
            return dictionaryService.getRequired(definition.tenantId(),
                    definition.dictionaryKey().trim());
        } catch (DataDictionaryException e) {
            return null;
        }
    }

    private long countInstancesOrUnknown(String tenantId, String typeKey) {
        try {
            return instanceCounter.countInstances(tenantId, typeKey);
        } catch (RecordModelException e) {
            if (ErrorCodes.INSTANCE_COUNT_UNAVAILABLE.equals(e.errorCode())) {
                return -1;
            }
            throw e;
        }
    }

    private RecordTypeDefinition requireDraft(String tenantId, String typeKey) {
        return repository.findDraft(tenantId, typeKey)
                .orElseThrow(() -> new RecordModelException(
                        ErrorCodes.DEFINITION_NOT_FOUND, 404,
                        "Không có draft của loại " + typeKey + " trong tenant này"));
    }

    /** Bản đã đóng băng mà hash lệch là bị sửa ngoài hệ thống: không phục vụ. */
    private RecordTypeDefinition verifyFrozen(RecordTypeDefinition definition) {
        if (definition.status() == DefinitionStatus.DRAFT) {
            return definition;
        }
        String expected = CanonicalDefinition.contentHash(definition);
        if (definition.contentHash() == null
                || !definition.contentHash().equals(expected)) {
            throw new RecordModelException(ErrorCodes.DEFINITION_INVALID, 500,
                    "Định nghĩa loại " + definition.typeKey() + " version "
                            + definition.version()
                            + " không khớp content hash đã đóng băng");
        }
        return definition;
    }

    private RecordTypeDefinition normalize(RecordTypeDefinition source,
                                           String tenantId, String typeKey,
                                           int version, DefinitionStatus status,
                                           String contentHash) {
        return new RecordTypeDefinition(tenantId, typeKey, version, status,
                blankToNull(source.dictionaryKey()),
                source.safeFields(),
                source.safeAllowedGroups(),
                blankToNull(source.initialStatus()),
                contentHash,
                source.safeLabels(),
                source.safeTransitions(),
                source.safeConstraints(), source.safeLockedStatuses());
    }

    private void requireActor(String tenantId, String userId) {
        requireTenant(tenantId);
        if (userId == null || userId.isBlank()) {
            throw new RecordModelException(ErrorCodes.DEFINITION_FORBIDDEN, 403,
                    "Thiếu danh tính người dùng: thao tác định nghĩa bị từ chối");
        }
    }

    private void requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new RecordModelException(ErrorCodes.DEFINITION_FORBIDDEN, 403,
                    "Thiếu tenant: thao tác định nghĩa bị từ chối");
        }
    }

    private RecordModelException invalid(String message) {
        return new RecordModelException(ErrorCodes.DEFINITION_INVALID, 400, message);
    }

    private RecordModelException conflict(String message) {
        return new RecordModelException(ErrorCodes.DEFINITION_CONFLICT, 409, message);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
