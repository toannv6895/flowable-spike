package com.example.spike.recordstore.application;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.DataAccessGate;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.ExcelErrorCodes;
import com.example.spike.recordstore.api.ExcelExportRequest;
import com.example.spike.recordstore.api.ExcelImportPreview;
import com.example.spike.recordstore.api.ExcelImportResult;
import com.example.spike.recordstore.api.ExcelJobView;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordExcelService;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.infrastructure.JdbcExcelJobRepository;
import com.example.spike.recordstore.infrastructure.JdbcExcelJobRepository.ExcelJobRow;
import com.example.spike.recordstore.infrastructure.PoiWorkbookWriter;

/**
 * Thi hành bề mặt Excel (GĐ6 đội C): mẫu nhập theo quyền ghi, job
 * xuất qua cổng EXPORT, tải lại kiểm quyền/predicate hiện tại,
 * nhập preview→confirm qua {@link ExcelImportService}. Chỉ chạy
 * profile postgres như kho bản ghi; profile khác controller trả
 * 503 rõ ràng thay vì giả lập.
 */
@Service
@Profile("postgres")
public class RecordExcelServiceImpl implements RecordExcelService {

    private static final Logger LOG = LoggerFactory
            .getLogger(RecordExcelServiceImpl.class);

    private final ExcelSupport support;
    private final ExcelExportJobRunner runner;
    private final ExcelImportService importer;
    private final ExecutorService executor =
            Executors.newFixedThreadPool(2, runnable -> {
                Thread thread = new Thread(runnable,
                        "record-excel-export");
                thread.setDaemon(true);
                return thread;
            });

    @Autowired
    public RecordExcelServiceImpl(DataSource dataSource,
                                  RecordStore store,
                                  ObjectProvider<DataAccessGate> gate) {
        this(new JdbcExcelJobRepository(dataSource), store,
                gate.getIfAvailable());
    }

    RecordExcelServiceImpl(JdbcExcelJobRepository repository,
                           RecordStore store, DataAccessGate gate) {
        this.support = new ExcelSupport(repository, gate);
        this.runner = new ExcelExportJobRunner(support);
        this.importer = new ExcelImportService(support, store);
        if (!support.hasGate()) {
            LOG.warn("DataAccessGate absent: Excel surface stays"
                    + " closed (GD5 off)");
        }
    }

    @Override
    public void writeWorkbook(OutputStream out,
                              List<ExcelColumn> columns,
                              Iterator<List<Object>> rows,
                              ExcelWorkbookInfo info) {
        PoiWorkbookWriter.writeWorkbook(out, columns, rows, info);
    }

    @Override
    public byte[] template(ActorContext actor, String typeKey,
                           String locale, String mode) {
        String lang = ExcelSupport.normalizeLocale(locale);
        boolean en = "en".equals(lang);
        String effectiveMode = normalizeMode(mode);
        ExcelSupport.TypeContext context = support.typeContext(actor,
                typeKey);
        CompiledAccess access = support.authorize(actor,
                context.definition(),
                ExcelImportPreview.MODE_UPDATE.equals(effectiveMode)
                        ? Operation.UPDATE : Operation.CREATE);
        List<FieldDef> fields = support.writableFields(context, access);
        List<PoiWorkbookWriter.TemplateSheet> sheets = new ArrayList<>();
        List<List<String>> guide = new ArrayList<>();
        guide.add(List.of(en ? "Sheet" : "Trang",
                en ? "Column" : "Cột", en ? "Field" : "Trường",
                en ? "Type" : "Kiểu", en ? "Required" : "Bắt buộc",
                en ? "Note" : "Ghi chú"));
        String dataSheet = en ? "Data" : "Dữ liệu";
        sheets.add(templateSheet(dataSheet, fields, lang, true));
        guide.add(List.of(dataSheet, "businessKey", "businessKey",
                en ? "Text" : "Chữ",
                ExcelImportPreview.MODE_UPDATE.equals(effectiveMode)
                        ? (en ? "Required" : "Bắt buộc")
                        : (en ? "Optional" : "Không bắt buộc"),
                en ? "Business key; update mode matches on it"
                        : "Khoá nghiệp vụ; chế độ cập nhật khớp theo"
                                + " khoá này"));
        for (FieldDef field : fields) {
            guide.add(guideRow(dataSheet, field, lang));
        }
        // Trang dòng con: chỉ khi actor ghi được loại con; thiếu
        // quyền thì không chào trang con (không lộ schema loại con).
        for (FieldDef field : context.definition().safeFields()) {
            if (field.effectiveKind() != FieldKind.CHILD_COLLECTION
                    || field.child() == null) {
                continue;
            }
            try {
                ExcelSupport.TypeContext childContext = support
                        .typeContext(actor, field.child().childTypeKey());
                CompiledAccess childAccess = support.authorize(actor,
                        childContext.definition(), Operation.CREATE);
                List<FieldDef> childFields = support.writableFields(
                        childContext, childAccess);
                String sheetName = field.name();
                List<String> headers = new ArrayList<>(
                        List.of("parentBusinessKey", "businessKey"));
                headers.addAll(headersOf(childFields, lang));
                sheets.add(new PoiWorkbookWriter.TemplateSheet(
                        sheetName, headers, List.of()));
                guide.add(List.of(sheetName, "parentBusinessKey",
                        "parentBusinessKey", en ? "Text" : "Chữ",
                        en ? "Required" : "Bắt buộc",
                        en ? "Business key of the parent row"
                                : "Khoá nghiệp vụ của dòng cha"));
                for (FieldDef childField : childFields) {
                    guide.add(guideRow(sheetName, childField, lang));
                }
            } catch (RecordStoreException e) {
                LOG.info("excel template skips child sheet type={}"
                                + " field={} errorCode={}",
                        typeKey, field.name(), e.errorCode());
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PoiWorkbookWriter.writeTemplate(out, sheets, guide, lang);
        LOG.info("audit excel-template tenant={} actor={} type={}"
                        + " mode={} columns={}",
                actor.tenantId(), actor.userId(), typeKey,
                effectiveMode, fields.size());
        return out.toByteArray();
    }

    @Override
    public ExcelJobView createExportJob(ActorContext actor,
                                        String typeKey,
                                        ExcelExportRequest request) {
        ExcelExportRequest effective = request == null
                ? new ExcelExportRequest(List.of(), null, "vi", null)
                : request;
        String lang = ExcelSupport.normalizeLocale(effective.locale());
        ExcelSupport.TypeContext context = support.typeContext(actor,
                typeKey);
        CompiledAccess access = support.authorize(actor,
                context.definition(), Operation.EXPORT);
        List<FieldDef> fields = support.exportFields(context, access,
                effective.columns());
        // Biên dịch bộ lọc ngay để lỗi trường ẩn/hợp kiểu trả đồng
        // bộ, không chôn trong job nền.
        new ExcelFilterCompiler(support, actor).compile(context,
                access, effective.filter());
        int limit = effective.limit() == null || effective.limit() <= 0
                ? ExcelLimits.MAX_EXPORT_ROWS
                : Math.min(effective.limit(),
                        ExcelLimits.MAX_EXPORT_ROWS);
        UUID jobId = UUID.randomUUID();
        Instant now = Instant.now();
        ExcelJobRow job = new ExcelJobRow(jobId, actor.tenantId(),
                typeKey, ExcelJobView.KIND_EXPORT, ExcelJobView.QUEUED,
                actor.userId(), List.copyOf(actor.groups()), lang, null,
                fields.stream().map(FieldDef::name).toList(),
                ExcelFilterJson.write(effective.filter()),
                ExcelFilterCompiler.describe(effective.filter()),
                ExcelExportJobRunner.fileName(typeKey), null, null,
                limit, 0, 0, false, access.policyVersion(), null,
                null,
                now, null, null);
        support.repository().insert(job);
        if (limit <= ExcelLimits.SYNC_EXPORT_ROWS) {
            runner.run(actor.tenantId(), jobId);
        } else {
            executor.execute(() -> runner.run(actor.tenantId(), jobId));
        }
        return view(requireJob(actor, typeKey, jobId));
    }

    @Override
    public ExcelJobView job(ActorContext actor, String typeKey,
                            UUID jobId) {
        return view(requireJob(actor, typeKey, jobId));
    }

    @Override
    public ExcelDownload download(ActorContext actor, String typeKey,
                                  UUID jobId) {
        ExcelJobRow job = requireJob(actor, typeKey, jobId);
        if (!ExcelJobView.KIND_EXPORT.equals(job.kind())) {
            throw ExcelSupport.notFoundJob();
        }
        if (!ExcelJobView.DONE.equals(job.status())) {
            throw new RecordStoreException(
                    ExcelErrorCodes.JOB_NOT_READY,
                    ExcelJobView.FAILED.equals(job.status())
                            ? "Job xuất đã thất bại: "
                                    + nullToEmpty(job.errorMessage())
                            : "Job xuất chưa xong, thử tải lại sau");
        }
        if (job.expiresAt() != null
                && job.expiresAt().isBefore(Instant.now())) {
            support.repository().clearExpiredFile(actor.tenantId(),
                    jobId);
            throw new RecordStoreException(
                    ExcelErrorCodes.JOB_NOT_READY,
                    "File xuất đã hết hạn giữ, tạo job xuất mới");
        }
        // Kiểm lại quyền EXPORT + cột + predicate hiện tại: thu hồi
        // quyền thì link chết; policy đổi version thì sinh lại file
        // theo predicate hiện tại thay vì trả file cũ.
        ExcelSupport.TypeContext context = support.typeContext(actor,
                typeKey);
        CompiledAccess access = support.authorize(actor,
                context.definition(), Operation.EXPORT);
        support.exportFields(context, access, job.columns());
        ExcelJobRow current = job;
        if (access.policyVersion() != job.policyVersion()
                || job.fileBytes() == null) {
            current = runner.generate(actor, job);
            support.repository().update(current);
        }
        LOG.info("audit excel-download tenant={} actor={} type={}"
                        + " job={} rows={} policyVersion={}",
                actor.tenantId(), actor.userId(), typeKey, jobId,
                current.rowCount(), current.policyVersion());
        return new ExcelDownload(current.fileBytes(),
                current.fileName(), current.rowCount(),
                current.truncated(), current.policyVersion());
    }

    @Override
    public ExcelImportPreview previewImport(ActorContext actor,
                                            String typeKey, String mode,
                                            String fileName,
                                            byte[] content) {
        return importer.preview(actor, typeKey, normalizeMode(mode),
                fileName, content);
    }

    @Override
    public ExcelImportResult confirmImport(ActorContext actor,
                                           String typeKey,
                                           UUID previewId,
                                           String fileHash) {
        return importer.confirm(actor, typeKey, previewId, fileHash);
    }

    /** Job thuộc tenant + loại + actor tạo hoặc admin; khác = 404. */
    ExcelJobRow requireJob(ActorContext actor, String typeKey,
                           UUID jobId) {
        ExcelJobRow job = support.repository()
                .find(actor.tenantId(), jobId)
                .orElseThrow(ExcelSupport::notFoundJob);
        if (!job.typeKey().equals(typeKey)
                || (!job.actorId().equals(actor.userId())
                        && !ExcelSupport.isAdmin(actor))) {
            throw ExcelSupport.notFoundJob();
        }
        return job;
    }

    static ExcelJobView view(ExcelJobRow job) {
        int rows = ExcelJobView.DONE.equals(job.status())
                || ExcelJobView.CONFIRMED.equals(job.status())
                ? job.rowCount() : 0;
        return new ExcelJobView(job.id(), job.typeKey(), job.kind(),
                job.status(), rows, job.truncated(),
                job.policyVersion(), job.errorMessage(),
                job.createdAt(), job.finishedAt());
    }

    static String normalizeMode(String mode) {
        if (mode == null || mode.isBlank()
                || ExcelImportPreview.MODE_CREATE.equalsIgnoreCase(
                        mode.trim())) {
            return ExcelImportPreview.MODE_CREATE;
        }
        if (ExcelImportPreview.MODE_UPDATE.equalsIgnoreCase(
                mode.trim())) {
            return ExcelImportPreview.MODE_UPDATE;
        }
        throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                "Chế độ nhập phải là create hoặc update");
    }

    private PoiWorkbookWriter.TemplateSheet templateSheet(
            String name, List<FieldDef> fields, String lang,
            boolean withBusinessKey) {
        List<String> headers = new ArrayList<>();
        if (withBusinessKey) {
            headers.add("businessKey");
        }
        headers.addAll(headersOf(fields, lang));
        return new PoiWorkbookWriter.TemplateSheet(name, headers,
                List.of());
    }

    /** Nhãn cột; nhãn trùng nhau thì dùng tên trường cho rõ. */
    static List<String> headersOf(List<FieldDef> fields, String lang) {
        Set<String> seen = new HashSet<>();
        Set<String> duplicates = new HashSet<>();
        for (FieldDef field : fields) {
            String label = ExcelSupport.label(field, lang);
            if (!seen.add(label)) {
                duplicates.add(label);
            }
        }
        List<String> headers = new ArrayList<>();
        for (FieldDef field : fields) {
            String label = ExcelSupport.label(field, lang);
            headers.add(duplicates.contains(label) ? field.name()
                    : label);
        }
        return headers;
    }

    private List<String> guideRow(String sheet, FieldDef field,
                                  String lang) {
        boolean en = "en".equals(lang);
        return List.of(sheet, ExcelSupport.label(field, lang),
                field.name(), ExcelSupport.kindLabel(field, lang),
                field.required() ? (en ? "Required" : "Bắt buộc")
                        : (en ? "Optional" : "Không bắt buộc"),
                field.effectiveKind() == FieldKind.REFERENCE
                        ? (en ? "Business key or id of target record"
                                : "Khoá nghiệp vụ hoặc mã bản ghi đích")
                        : "");
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
