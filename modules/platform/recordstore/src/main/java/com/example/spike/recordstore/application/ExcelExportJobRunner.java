package com.example.spike.recordstore.application;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.CompiledAccess;
import com.example.spike.recordstore.api.ExcelJobView;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordExcelService.ExcelColumn;
import com.example.spike.recordstore.api.RecordExcelService.ExcelWorkbookInfo;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.infrastructure.JdbcExcelJobRepository;
import com.example.spike.recordstore.infrastructure.JdbcExcelJobRepository.ExcelJobRow;
import com.example.spike.recordstore.infrastructure.JdbcExcelJobRepository.ExportRow;
import com.example.spike.recordstore.infrastructure.PoiWorkbookWriter;

/**
 * Chạy job xuất Excel: authorize EXPORT tại thời điểm sinh file
 * (không dùng quyền lúc tạo job nếu chính sách đã đổi), quét hàng
 * theo predicate cổng + bộ lọc, ghi SXSSF streaming. Cùng đường
 * sinh file dùng cho tải lại khi policy version đã đổi — predicate
 * hiện tại luôn quyết định nội dung tải xuống (gd6-design §3.3).
 */
final class ExcelExportJobRunner {

    private static final Logger LOG = LoggerFactory
            .getLogger(ExcelExportJobRunner.class);

    private final ExcelSupport support;

    ExcelExportJobRunner(ExcelSupport support) {
        this.support = support;
    }

    /** Chạy một job đã lưu; lỗi nghiệp vụ ghi vào job, không ném. */
    void run(String tenantId, UUID jobId) {
        JdbcExcelJobRepository repository = support.repository();
        ExcelJobRow job = repository.find(tenantId, jobId)
                .orElse(null);
        if (job == null
                || !ExcelJobView.KIND_EXPORT.equals(job.kind())) {
            return;
        }
        repository.update(withStatus(job, ExcelJobView.RUNNING, null));
        try {
            ActorContext actor = actorOf(job);
            ExcelJobRow done = generate(actor, job);
            repository.update(done);
            LOG.info("audit excel-export tenant={} actor={} type={}"
                            + " job={} rows={} truncated={}"
                            + " policyVersion={}",
                    tenantId, job.actorId(), job.typeKey(), jobId,
                    done.rowCount(), done.truncated(),
                    done.policyVersion());
        } catch (RecordStoreException e) {
            repository.update(withStatus(job, ExcelJobView.FAILED,
                    e.getMessage()));
            LOG.info("audit excel-export-failed tenant={} actor={}"
                            + " type={} job={} errorCode={}",
                    tenantId, job.actorId(), job.typeKey(), jobId,
                    e.errorCode());
        } catch (RuntimeException e) {
            repository.update(withStatus(job, ExcelJobView.FAILED,
                    "Xuất Excel thất bại, thử lại sau"));
            LOG.warn("excel export job {} failed", jobId, e);
        }
    }

    /**
     * Sinh file theo quyền/predicate hiện tại của actor. Cột đã
     * khai trong job được kiểm lại: cột vừa bị ẩn/thu hồi thì lỗi
     * nêu cột, không xuất lặng thiếu cột.
     */
    ExcelJobRow generate(ActorContext actor, ExcelJobRow job) {
        ExcelSupport.TypeContext context = support.typeContext(actor,
                job.typeKey());
        CompiledAccess access = support.authorize(actor,
                context.definition(), Operation.EXPORT);
        List<FieldDef> fields = support.exportFields(context, access,
                job.columns());
        RecordQuery.FilterNode filter = ExcelFilterJson.read(
                job.filterJson());
        ExcelFilterCompiler.Compiled compiled = new ExcelFilterCompiler(
                support, actor).compile(context, access, filter);
        int cap = job.exportLimit() > 0
                ? Math.min(job.exportLimit(),
                        ExcelLimits.MAX_EXPORT_ROWS)
                : ExcelLimits.MAX_EXPORT_ROWS;
        List<ExcelColumn> columns = new ArrayList<>();
        String locale = ExcelSupport.normalizeLocale(job.locale());
        boolean en = "en".equals(locale);
        columns.add(new ExcelColumn("id", en ? "Record id" : "Mã bản ghi",
                com.example.spike.recordstore.api.RecordExcelService
                        .ExcelCellKind.TEXT));
        columns.add(new ExcelColumn("status",
                en ? "Status" : "Trạng thái",
                com.example.spike.recordstore.api.RecordExcelService
                        .ExcelCellKind.TEXT));
        columns.add(new ExcelColumn("businessKey",
                en ? "Business key" : "Khoá nghiệp vụ",
                com.example.spike.recordstore.api.RecordExcelService
                        .ExcelCellKind.TEXT));
        for (FieldDef field : fields) {
            columns.add(new ExcelColumn(field.name(),
                    ExcelSupport.label(field, locale),
                    ExcelSupport.cellKind(field)));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Instant now = Instant.now();
        ExcelWorkbookInfo info = new ExcelWorkbookInfo(
                ExcelSupport.typeLabel(context.definition(), locale),
                ExcelSupport.typeLabel(context.definition(), locale),
                actor.userId(), now, job.filterDescription(), null,
                (long) access.policyVersion(), locale);
        int[] emitted = {0};
        boolean[] truncated = {false};
        support.repository().withExportRows(actor.tenantId(),
                job.typeKey(), access.sqlPredicate(), access.params(),
                compiled.sql(), compiled.params(), cap, scan -> {
                    Iterator<List<Object>> rows = new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            return scan.hasNext();
                        }

                        @Override
                        public List<Object> next() {
                            ExportRow row = scan.next();
                            List<Object> values = new ArrayList<>(
                                    columns.size());
                            values.add(row.id().toString());
                            values.add(row.status());
                            values.add(row.businessKey());
                            for (FieldDef field : fields) {
                                values.add(row.data()
                                        .get(field.name()));
                            }
                            return values;
                        }
                    };
                    PoiWorkbookWriter.writeWorkbook(out, columns, rows,
                            info);
                    emitted[0] = scan.emitted();
                    truncated[0] = scan.truncated();
                    return null;
                });
        byte[] content = out.toByteArray();
        return new ExcelJobRow(job.id(), job.tenantId(), job.typeKey(),
                job.kind(), ExcelJobView.DONE, job.actorId(),
                job.actorGroups(), job.locale(), job.mode(),
                fields.stream().map(FieldDef::name).toList(),
                job.filterJson(), job.filterDescription(),
                fileName(job.typeKey()), ExcelSupport.sha256(content),
                content, job.exportLimit(), emitted[0], 0,
                truncated[0],
                access.policyVersion(), null, job.resultJson(),
                job.createdAt(), now,
                now.plus(ExcelLimits.EXPORT_FILE_TTL_DAYS,
                        ChronoUnit.DAYS));
    }

    static ActorContext actorOf(ExcelJobRow job) {
        return new ActorContext(job.tenantId(), job.actorId(),
                Set.copyOf(job.actorGroups()),
                ActorContext.Source.API);
    }

    static String fileName(String typeKey) {
        return typeKey.replaceAll("[^A-Za-z0-9_.-]", "_")
                + "-export.xlsx";
    }

    private static ExcelJobRow withStatus(ExcelJobRow job,
                                          String status,
                                          String errorMessage) {
        return new ExcelJobRow(job.id(), job.tenantId(), job.typeKey(),
                job.kind(), status, job.actorId(), job.actorGroups(),
                job.locale(), job.mode(), job.columns(),
                job.filterJson(), job.filterDescription(),
                job.fileName(), job.fileHash(), job.fileBytes(),
                job.exportLimit(), job.rowCount(), job.errorCount(),
                job.truncated(),
                job.policyVersion(), errorMessage, job.resultJson(),
                job.createdAt(),
                ExcelJobView.FAILED.equals(status) ? Instant.now()
                        : job.finishedAt(),
                job.expiresAt());
    }
}
