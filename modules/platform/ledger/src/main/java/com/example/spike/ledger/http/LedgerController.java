package com.example.spike.ledger.http;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.spike.kernel.http.ApiHeaders;
import com.example.spike.ledger.api.LedgerApi.AccountCmd;
import com.example.spike.ledger.api.LedgerApi.AccountView;
import com.example.spike.ledger.api.LedgerApi.Actor;
import com.example.spike.ledger.api.LedgerApi.BalanceRow;
import com.example.spike.ledger.api.LedgerApi.BookCmd;
import com.example.spike.ledger.api.LedgerApi.BookView;
import com.example.spike.ledger.api.LedgerApi.ChainVerifyView;
import com.example.spike.ledger.api.LedgerApi.CloseRunCmd;
import com.example.spike.ledger.api.LedgerApi.CloseRunView;
import com.example.spike.ledger.api.LedgerApi.DimensionReportView;
import com.example.spike.ledger.api.LedgerApi.ExecuteDueCmd;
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
import com.example.spike.ledger.api.LedgerApi.TemplatePackApplyCmd;
import com.example.spike.ledger.api.LedgerApi.TemplatePackView;
import com.example.spike.ledger.api.LedgerApi.TemplateView;
import com.example.spike.ledger.api.LedgerApi.TrialBalanceView;
import com.example.spike.ledger.api.LedgerService;

/**
 * Bề mặt HTTP ledger. Không endpoint sửa/xoá journal, không ghi
 * số dư trực tiếp; element/action ghi qua journal/template.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class LedgerController {

    private final LedgerService service;
    private final LedgerActorFactory actors;

    public LedgerController(LedgerService service,
                            LedgerActorFactory actors) {
        this.service = service;
        this.actors = actors;
    }

    private Actor actor(String user, String tenant, String groups) {
        return actors.actor(user, tenant, groups);
    }

    @PostMapping(ApiPaths.BOOKS)
    public BookView createBook(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody BookCmd cmd) {
        return service.createBook(actor(user, tenant, groups), cmd);
    }

    @GetMapping(ApiPaths.BOOKS)
    public List<BookView> books(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.books(actor(user, tenant, groups));
    }

    @PutMapping(ApiPaths.ACCOUNTS)
    public AccountView upsertAccount(
            @PathVariable String bookKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody AccountCmd cmd) {
        return service.upsertAccount(actor(user, tenant, groups), bookKey,
                cmd);
    }

    @GetMapping(ApiPaths.ACCOUNTS)
    public List<AccountView> accounts(
            @PathVariable String bookKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.accounts(actor(user, tenant, groups), bookKey);
    }

    @PutMapping(ApiPaths.DIMENSIONS)
    public DimensionView upsertDimension(
            @PathVariable String bookKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody DimensionCmd cmd) {
        return service.upsertDimension(actor(user, tenant, groups), bookKey,
                cmd);
    }

    @GetMapping(ApiPaths.DIMENSIONS)
    public List<DimensionView> dimensions(
            @PathVariable String bookKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.dimensions(actor(user, tenant, groups), bookKey);
    }

    @PutMapping(ApiPaths.DIMENSION_VALUES)
    public DimensionValueView upsertDimensionValue(
            @PathVariable String bookKey,
            @PathVariable String dimensionKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody DimensionValueCmd cmd) {
        DimensionValueCmd withKey = new DimensionValueCmd(dimensionKey,
                cmd.valueKey(), cmd.name(), cmd.active());
        return service.upsertDimensionValue(actor(user, tenant, groups),
                bookKey, withKey);
    }

    @GetMapping(ApiPaths.DIMENSION_VALUES)
    public List<DimensionValueView> dimensionValues(
            @PathVariable String bookKey,
            @PathVariable String dimensionKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.dimensionValues(actor(user, tenant, groups), bookKey,
                dimensionKey);
    }

    @PostMapping(ApiPaths.PERIODS)
    public PeriodView createPeriod(
            @PathVariable String bookKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody PeriodCmd cmd) {
        return service.createPeriod(actor(user, tenant, groups), bookKey,
                cmd);
    }

    @GetMapping(ApiPaths.PERIODS)
    public List<PeriodView> periods(
            @PathVariable String bookKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.periods(actor(user, tenant, groups), bookKey);
    }

    @PostMapping(ApiPaths.PERIOD_TRANSITION)
    public PeriodView transitionPeriod(
            @PathVariable String bookKey,
            @PathVariable String periodKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody PeriodTransitionCmd cmd) {
        return service.transitionPeriod(actor(user, tenant, groups),
                bookKey, periodKey, cmd);
    }

    @GetMapping(ApiPaths.PERIOD_EVENTS)
    public List<PeriodEventView> periodEvents(
            @PathVariable String bookKey,
            @PathVariable String periodKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.periodEvents(actor(user, tenant, groups), bookKey,
                periodKey);
    }

    @PutMapping(ApiPaths.TEMPLATES)
    public TemplateView upsertTemplate(
            @PathVariable String bookKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody TemplateCmd cmd) {
        return service.upsertTemplate(actor(user, tenant, groups), bookKey,
                cmd);
    }

    @GetMapping(ApiPaths.TEMPLATES)
    public List<TemplateView> templates(
            @PathVariable String bookKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.templates(actor(user, tenant, groups), bookKey);
    }

    @PostMapping(ApiPaths.JOURNALS)
    public JournalView postJournal(
            @PathVariable String bookKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody PostJournalCmd cmd) {
        return service.postJournal(actor(user, tenant, groups), bookKey,
                cmd);
    }

    @GetMapping(ApiPaths.JOURNALS)
    public List<JournalView> journals(
            @PathVariable String bookKey,
            @RequestParam(required = false) String accountKey,
            @RequestParam(required = false) String sourceType,
            @RequestParam(required = false) String sourceId,
            @RequestParam(required = false) Long beforeSeq,
            @RequestParam(required = false, defaultValue = "50") int limit,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.journals(actor(user, tenant, groups), bookKey,
                accountKey, sourceType, sourceId, beforeSeq, limit);
    }

    @GetMapping(ApiPaths.JOURNAL)
    public JournalView journal(
            @PathVariable String bookKey,
            @PathVariable UUID journalId,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.journal(actor(user, tenant, groups), bookKey,
                journalId);
    }

    @PostMapping(ApiPaths.JOURNAL_REVERSE)
    public JournalView reverseJournal(
            @PathVariable String bookKey,
            @PathVariable UUID journalId,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody ReverseJournalCmd cmd) {
        return service.reverseJournal(actor(user, tenant, groups), bookKey,
                journalId, cmd);
    }

    @PostMapping(ApiPaths.TEMPLATE_POST)
    public JournalView postFromTemplate(
            @PathVariable String bookKey,
            @PathVariable String templateKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody PostFromTemplateCmd cmd) {
        return service.postFromTemplate(actor(user, tenant, groups),
                bookKey, templateKey, cmd);
    }

    @GetMapping(ApiPaths.BALANCES)
    public List<BalanceRow> balances(
            @PathVariable String bookKey,
            @RequestParam(required = false) LocalDate asOfDate,
            @RequestParam(required = false) Long asOfSeq,
            @RequestParam(required = false) String dimension,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.balances(actor(user, tenant, groups), bookKey,
                asOfDate, asOfSeq, parseDimensionFilter(dimension));
    }

    @GetMapping(ApiPaths.TRIAL_BALANCE)
    public TrialBalanceView trialBalance(
            @PathVariable String bookKey,
            @RequestParam(required = false) LocalDate asOfDate,
            @RequestParam(required = false) Long asOfSeq,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.trialBalance(actor(user, tenant, groups), bookKey,
                asOfDate, asOfSeq);
    }

    @PostMapping(ApiPaths.RECONCILIATION)
    public ReconciliationRunView reconcile(
            @PathVariable String bookKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody ReconcileCmd cmd) {
        return service.reconcile(actor(user, tenant, groups), bookKey, cmd);
    }

    @GetMapping(ApiPaths.CHAIN_VERIFY)
    public ChainVerifyView verifyChain(
            @PathVariable String bookKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.verifyChain(actor(user, tenant, groups), bookKey);
    }

    @PostMapping(ApiPaths.CLOSE_RUNS)
    public CloseRunView scheduleClose(
            @PathVariable String bookKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody CloseRunCmd cmd) {
        return service.scheduleClose(actor(user, tenant, groups), bookKey,
                cmd);
    }

    @GetMapping(ApiPaths.CLOSE_RUNS)
    public List<CloseRunView> closeRuns(
            @PathVariable String bookKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.closeRuns(actor(user, tenant, groups), bookKey);
    }

    @PostMapping(ApiPaths.CLOSE_RUN_EXECUTE)
    public CloseRunView executeClose(
            @PathVariable String bookKey,
            @PathVariable String runKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.executeClose(actor(user, tenant, groups), bookKey,
                runKey);
    }

    @PostMapping(ApiPaths.CLOSE_RUNS_EXECUTE_DUE)
    public List<CloseRunView> executeDueCloses(
            @PathVariable String bookKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody(required = false) ExecuteDueCmd cmd) {
        return service.executeDueCloses(actor(user, tenant, groups),
                bookKey, cmd == null ? null : cmd.now());
    }

    @GetMapping(ApiPaths.DIMENSION_REPORT)
    public DimensionReportView dimensionReport(
            @PathVariable String bookKey,
            @RequestParam String dimensionKey,
            @RequestParam(required = false) LocalDate asOfDate,
            @RequestParam(required = false) String periodKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        return service.dimensionReport(actor(user, tenant, groups), bookKey,
                dimensionKey, asOfDate, periodKey);
    }

    @PostMapping(ApiPaths.TEMPLATE_PACK_APPLY)
    public TemplatePackView applyTemplatePack(
            @PathVariable String packKey,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups,
            @RequestBody TemplatePackApplyCmd cmd) {
        return service.applyTemplatePack(actor(user, tenant, groups),
                packKey, cmd);
    }

    /** dimension=key:value,key2:value2 (khoá đã validate ở service). */
    static Map<String, String> parseDimensionFilter(String dimension) {
        if (dimension == null || dimension.isBlank()) {
            return Map.of();
        }
        Map<String, String> filter = new LinkedHashMap<>();
        for (String part : dimension.split(",")) {
            int colon = part.indexOf(':');
            if (colon <= 0 || colon == part.length() - 1) {
                throw com.example.spike.ledger.api.LedgerException
                        .validation("Lọc dimension không hợp lệ");
            }
            filter.put(part.substring(0, colon).trim(),
                    part.substring(colon + 1).trim());
        }
        return filter;
    }
}
