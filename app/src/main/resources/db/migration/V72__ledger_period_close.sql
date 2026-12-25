-- Lát dọc đóng kỳ kế toán (2026-12-25), trên P0 ledger V68.
-- Functional currency theo sách; chân journal mang tỷ giá + số
-- quy đổi functional (căn cứ cân bằng debit=credit); lần đóng kỳ
-- lập lịch idempotent theo run_key. Số V72 chọn tránh V68-V71 đã
-- có trên main/branch song song; kiểm lại khi hợp nhất.

alter table ledger_book
    add column functional_currency varchar(3) not null default 'VND';

alter table ledger_journal_line
    add column exchange_rate numeric(38,10),
    add column functional_amount numeric(38,10);

-- Journal cũ ghi theo currency gốc: số functional = số gốc.
update ledger_journal_line
    set functional_amount = amount
    where functional_amount is null;

create table ledger_close_run (
    tenant_id         text not null,
    book_key          text not null,
    run_key           text not null,
    period_key        text not null,
    scheduled_for     timestamptz,
    lock_after_close  boolean not null default false,
    rules_text        text not null,
    payload_hash      varchar(64) not null,
    status            text not null
        check (status in ('SCHEDULED','COMPLETED','FAILED','CANCELLED')),
    findings_text     text,
    closing_journal_id text,
    created_by        text not null,
    created_at        timestamptz not null,
    executed_by       text,
    executed_at       timestamptz,
    primary key (tenant_id, book_key, run_key)
);

create index ix_ledger_close_run_due
    on ledger_close_run (tenant_id, book_key, status, scheduled_for);
