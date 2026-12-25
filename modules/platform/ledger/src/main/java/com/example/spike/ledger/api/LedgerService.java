package com.example.spike.ledger.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.ledger.api.LedgerApi.Actor;
import com.example.spike.ledger.api.LedgerApi.AccountCmd;
import com.example.spike.ledger.api.LedgerApi.AccountView;
import com.example.spike.ledger.api.LedgerApi.BalanceRow;
import com.example.spike.ledger.api.LedgerApi.BookCmd;
import com.example.spike.ledger.api.LedgerApi.BookView;
import com.example.spike.ledger.api.LedgerApi.CloseRunCmd;
import com.example.spike.ledger.api.LedgerApi.ChainVerifyView;
import com.example.spike.ledger.api.LedgerApi.CloseRunCmd;
import com.example.spike.ledger.api.LedgerApi.CloseRunView;
import com.example.spike.ledger.api.LedgerApi.DimensionReportView;
import com.example.spike.ledger.api.LedgerApi.TemplatePackApplyCmd;
import com.example.spike.ledger.api.LedgerApi.TemplatePackView;
import com.example.spike.ledger.api.LedgerApi.DimensionCmd;
import com.example.spike.ledger.api.LedgerApi.DimensionValueCmd;
import com.example.spike.ledger.api.LedgerApi.DimensionValueView;
import com.example.spike.ledger.api.LedgerApi.DimensionView;
import com.example.spike.ledger.api.LedgerApi.JournalView;
import com.example.spike.ledger.api.LedgerApi.PeriodCmd;
import com.example.spike.ledger.api.LedgerApi.PeriodEventView;
import com.example.spike.ledger.api.LedgerApi.PeriodTransitionCmd;
import com.example.spike.ledger.api.LedgerApi.PeriodView;
import com.example.spike.ledger.api.LedgerApi.PostFromTemplateCmd;
import com.example.spike.ledger.api.LedgerApi.PostJournalCmd;
import com.example.spike.ledger.api.LedgerApi.ReconcileCmd;
import com.example.spike.ledger.api.LedgerApi.ReconciliationRunView;
import com.example.spike.ledger.api.LedgerApi.ReverseJournalCmd;
import com.example.spike.ledger.api.LedgerApi.TemplateCmd;
import com.example.spike.ledger.api.LedgerApi.TemplateView;
import com.example.spike.ledger.api.LedgerApi.TrialBalanceView;

/**
 * Cửa công khai duy nhất của module ledger cho module khác và lớp
 * http của chính module. Mọi lệnh mang {@link Actor} tường minh;
 * tenant lấy từ actor, không từ payload. Không có lệnh sửa/xoá
 * journal hay ghi số dư trực tiếp.
 */
public interface LedgerService {

    BookView createBook(Actor actor, BookCmd cmd);

    List<BookView> books(Actor actor);

    AccountView upsertAccount(Actor actor, String bookKey,
                              AccountCmd cmd);

    List<AccountView> accounts(Actor actor, String bookKey);

    DimensionView upsertDimension(Actor actor, String bookKey,
                                  DimensionCmd cmd);

    List<DimensionView> dimensions(Actor actor, String bookKey);

    DimensionValueView upsertDimensionValue(Actor actor, String bookKey,
                                            DimensionValueCmd cmd);

    List<DimensionValueView> dimensionValues(Actor actor, String bookKey,
                                             String dimensionKey);

    PeriodView createPeriod(Actor actor, String bookKey, PeriodCmd cmd);

    List<PeriodView> periods(Actor actor, String bookKey);

    PeriodView transitionPeriod(Actor actor, String bookKey,
                                String periodKey,
                                PeriodTransitionCmd cmd);

    List<PeriodEventView> periodEvents(Actor actor, String bookKey,
                                       String periodKey);

    TemplateView upsertTemplate(Actor actor, String bookKey,
                                TemplateCmd cmd);

    List<TemplateView> templates(Actor actor, String bookKey);

    JournalView postJournal(Actor actor, String bookKey,
                            PostJournalCmd cmd);

    JournalView postFromTemplate(Actor actor, String bookKey,
                                 String templateKey,
                                 PostFromTemplateCmd cmd);

    JournalView reverseJournal(Actor actor, String bookKey, UUID journalId,
                               ReverseJournalCmd cmd);

    JournalView journal(Actor actor, String bookKey, UUID journalId);

    List<JournalView> journals(Actor actor, String bookKey,
                               String accountKey, String sourceType,
                               String sourceId, Long beforeSeq, int limit);

    List<BalanceRow> balances(Actor actor, String bookKey,
                              LocalDate asOfDate, Long asOfSeq,
                              Map<String, String> dimensionFilter);

    TrialBalanceView trialBalance(Actor actor, String bookKey,
                                  LocalDate asOfDate, Long asOfSeq);

    ReconciliationRunView reconcile(Actor actor, String bookKey,
                                    ReconcileCmd cmd);

    ChainVerifyView verifyChain(Actor actor, String bookKey);

    // --- đóng kỳ / báo cáo dimension / gói template ---

    /** Lập lịch đóng kỳ idempotent theo runKey. */
    CloseRunView scheduleClose(Actor actor, String bookKey,
                               CloseRunCmd cmd);

    List<CloseRunView> closeRuns(Actor actor, String bookKey);

    /**
     * Chạy một lần đóng kỳ: fail-closed (kiểm không đạt = FAILED
     * kèm findings, kỳ giữ OPEN, không journal kết chuyển).
     * Chạy lại run COMPLETED trả kết quả cũ, không ghi trùng.
     */
    CloseRunView executeClose(Actor actor, String bookKey, String runKey);

    /** Chạy mọi run SCHEDULED tới hạn tại {@code now} (idempotent). */
    List<CloseRunView> executeDueCloses(Actor actor, String bookKey,
                                        Instant now);

    DimensionReportView dimensionReport(Actor actor, String bookKey,
                                        String dimensionKey,
                                        LocalDate asOfDate,
                                        String periodKey);

    /** Áp gói template (vd tt133-tt99) vào sách, idempotent. */
    TemplatePackView applyTemplatePack(Actor actor, String packKey,
                                       TemplatePackApplyCmd cmd);
}
