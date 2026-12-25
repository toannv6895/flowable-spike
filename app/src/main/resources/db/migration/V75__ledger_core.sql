-- P0 ledger (2026-12-25): sổ cái generic business-blind.
-- Journal nhiều chân cân bằng debit=credit theo currency (ép ở
-- domain + đối soát; DB giữ amount>0, unique idempotency/seq,
-- một reversal cho mỗi journal gốc, trigger append-only).
-- Số dư không lưu: luôn suy từ ledger_journal_line (as-of theo
-- effective_date/seq). Kỳ open/closed/locked, dimension generic,
-- hash chain theo (tenant, book) tương thích audit hash-chain.
-- Kiểm lại số V khi hợp nhất nếu branch song song đã lấy V68.

create table ledger_book (
    tenant_id  text not null,
    book_key   text not null,
    name       text not null,
    last_seq   bigint not null default 0,
    last_hash  varchar(64),
    created_by text,
    created_at timestamptz not null,
    primary key (tenant_id, book_key)
);

create table ledger_account (
    tenant_id   text not null,
    book_key    text not null,
    account_key text not null,
    name        text not null,
    normal_side text not null check (normal_side in ('DEBIT','CREDIT')),
    active      boolean not null default true,
    primary key (tenant_id, book_key, account_key)
);

create table ledger_dimension (
    tenant_id        text not null,
    book_key         text not null,
    dimension_key    text not null,
    name             text not null,
    required_on_post boolean not null default false,
    sensitive        boolean not null default false,
    active           boolean not null default true,
    primary key (tenant_id, book_key, dimension_key)
);

create table ledger_dimension_value (
    tenant_id     text not null,
    book_key      text not null,
    dimension_key text not null,
    value_key     text not null,
    name          text not null,
    active        boolean not null default true,
    primary key (tenant_id, book_key, dimension_key, value_key)
);

create table ledger_period (
    tenant_id    text not null,
    book_key     text not null,
    period_key   text not null,
    starts_on    date not null,
    ends_on      date not null,
    status       text not null check (status in ('OPEN','CLOSED','LOCKED')),
    version      bigint not null default 0,
    reopen_count int not null default 0,
    closed_by    text,
    closed_at    timestamptz,
    locked_by    text,
    locked_at    timestamptz,
    primary key (tenant_id, book_key, period_key),
    check (starts_on <= ends_on)
);

create table ledger_period_event (
    id          varchar(36) primary key,
    tenant_id   text not null,
    book_key    text not null,
    period_key  text not null,
    from_status text not null,
    to_status   text not null,
    actor_id    text not null,
    reason      text,
    created_at  timestamptz not null
);

create table ledger_template (
    tenant_id           text not null,
    book_key            text not null,
    template_key        text not null,
    name                text not null,
    active              boolean not null default true,
    lines_text          text not null,
    required_dimensions text,
    primary key (tenant_id, book_key, template_key)
);

create table ledger_journal (
    id              varchar(36) primary key,
    seq             bigint not null,
    tenant_id       text not null,
    book_key        text not null,
    kind            text not null check (kind in
                      ('NORMAL','REVERSAL','OPENING','ADJUSTMENT')),
    period_key      text not null,
    effective_date  date not null,
    posting_date    date not null,
    source_type     text,
    source_id       text,
    memo            text,
    reason          text,
    template_key    text,
    reversal_of     varchar(36),
    idempotency_key text not null,
    payload_hash    varchar(64) not null,
    prev_hash       varchar(64),
    entry_hash      varchar(64) not null,
    actor_id        text not null,
    created_at      timestamptz not null,
    constraint ux_ledger_journal_idempotency
        unique (tenant_id, book_key, idempotency_key),
    constraint ux_ledger_journal_seq unique (tenant_id, book_key, seq),
    check ((kind = 'REVERSAL') = (reversal_of is not null)),
    check (kind <> 'ADJUSTMENT'
           or (reason is not null and reason <> ''))
);

create unique index ux_ledger_journal_one_reversal
    on ledger_journal (reversal_of) where reversal_of is not null;
create index ix_ledger_journal_source
    on ledger_journal (tenant_id, book_key, source_type, source_id, seq);
create index ix_ledger_journal_effective
    on ledger_journal (tenant_id, book_key, effective_date, seq);

create table ledger_journal_line (
    journal_id      varchar(36) not null references ledger_journal(id),
    line_no         int not null,
    tenant_id       text not null,
    book_key        text not null,
    account_key     text not null,
    side            text not null check (side in ('DEBIT','CREDIT')),
    amount          numeric(38,10) not null check (amount > 0),
    currency        varchar(3) not null,
    dimensions_text text,
    memo            text,
    primary key (journal_id, line_no)
);
create index ix_ledger_line_account
    on ledger_journal_line (tenant_id, book_key, account_key, currency);

create table ledger_journal_line_dimension (
    tenant_id     text not null,
    book_key      text not null,
    journal_id    varchar(36) not null,
    line_no       int not null,
    dimension_key text not null,
    value_key     text not null,
    primary key (journal_id, line_no, dimension_key)
);
create index ix_ledger_line_dimension
    on ledger_journal_line_dimension
       (tenant_id, book_key, dimension_key, value_key);

create table ledger_reconciliation_run (
    id               varchar(36) primary key,
    tenant_id        text not null,
    book_key         text not null,
    as_of_date       date,
    status           text not null,
    accounts_checked int not null,
    actor_id         text not null,
    created_at       timestamptz not null
);

create table ledger_reconciliation_finding (
    run_id      varchar(36) not null
                references ledger_reconciliation_run(id),
    account_key text not null,
    currency    varchar(3) not null,
    expected    numeric(38,10) not null,
    actual      numeric(38,10) not null,
    diff        numeric(38,10) not null,
    primary key (run_id, account_key, currency)
);

-- Append-only ở DB: journal/dòng/sự kiện kỳ/đối soát không sửa/xoá;
-- sửa sai bằng reversal/adjustment mới.
create or replace function ledger_append_only()
    returns trigger language plpgsql as $$
begin
    raise exception '% is append-only: % denied', tg_table_name, tg_op
        using errcode = 'raise_exception';
end $$;

create trigger trg_ledger_journal_append_only
    before update or delete on ledger_journal
    for each row execute function ledger_append_only();
create trigger trg_ledger_journal_line_append_only
    before update or delete on ledger_journal_line
    for each row execute function ledger_append_only();
create trigger trg_ledger_line_dimension_append_only
    before update or delete on ledger_journal_line_dimension
    for each row execute function ledger_append_only();
create trigger trg_ledger_period_event_append_only
    before update or delete on ledger_period_event
    for each row execute function ledger_append_only();
create trigger trg_ledger_reconciliation_run_append_only
    before update or delete on ledger_reconciliation_run
    for each row execute function ledger_append_only();
create trigger trg_ledger_reconciliation_finding_append_only
    before update or delete on ledger_reconciliation_finding
    for each row execute function ledger_append_only();
