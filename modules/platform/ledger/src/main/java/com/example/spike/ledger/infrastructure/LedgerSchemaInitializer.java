package com.example.spike.ledger.infrastructure;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Tạo bảng ledger khi Flyway không chạy (profile dev/default),
 * theo mẫu RbacSchemaInitializer: DDL idempotent tương đương
 * Flyway V68 + V72 (trừ trigger append-only chỉ PostgreSQL),
 * chỉ chạy khi {@code spring.flyway.enabled=false}.
 */
@Component
public class LedgerSchemaInitializer implements InitializingBean {

    static final String[] DDL = {
            "create table if not exists ledger_book ("
                    + "tenant_id varchar(255) not null,"
                    + " book_key varchar(128) not null,"
                    + " name varchar(512) not null,"
                    + " functional_currency varchar(3) not null"
                    + " default 'VND',"
                    + " last_seq bigint not null default 0,"
                    + " last_hash varchar(64),"
                    + " created_by varchar(255),"
                    + " created_at timestamp not null,"
                    + " primary key (tenant_id, book_key))",
            "create table if not exists ledger_account ("
                    + "tenant_id varchar(255) not null,"
                    + " book_key varchar(128) not null,"
                    + " account_key varchar(128) not null,"
                    + " name varchar(512) not null,"
                    + " normal_side varchar(8) not null,"
                    + " active boolean not null default true,"
                    + " primary key (tenant_id, book_key, account_key))",
            "create table if not exists ledger_dimension ("
                    + "tenant_id varchar(255) not null,"
                    + " book_key varchar(128) not null,"
                    + " dimension_key varchar(128) not null,"
                    + " name varchar(512) not null,"
                    + " required_on_post boolean not null default false,"
                    + " sensitive boolean not null default false,"
                    + " active boolean not null default true,"
                    + " primary key (tenant_id, book_key, dimension_key))",
            "create table if not exists ledger_dimension_value ("
                    + "tenant_id varchar(255) not null,"
                    + " book_key varchar(128) not null,"
                    + " dimension_key varchar(128) not null,"
                    + " value_key varchar(128) not null,"
                    + " name varchar(512) not null,"
                    + " active boolean not null default true,"
                    + " primary key (tenant_id, book_key, dimension_key,"
                    + " value_key))",
            "create table if not exists ledger_period ("
                    + "tenant_id varchar(255) not null,"
                    + " book_key varchar(128) not null,"
                    + " period_key varchar(128) not null,"
                    + " starts_on date not null, ends_on date not null,"
                    + " status varchar(16) not null,"
                    + " version bigint not null default 0,"
                    + " reopen_count int not null default 0,"
                    + " closed_by varchar(255), closed_at timestamp,"
                    + " locked_by varchar(255), locked_at timestamp,"
                    + " primary key (tenant_id, book_key, period_key))",
            "create table if not exists ledger_period_event ("
                    + "id varchar(36) primary key,"
                    + " tenant_id varchar(255) not null,"
                    + " book_key varchar(128) not null,"
                    + " period_key varchar(128) not null,"
                    + " from_status varchar(16) not null,"
                    + " to_status varchar(16) not null,"
                    + " actor_id varchar(255) not null,"
                    + " reason varchar(2000),"
                    + " created_at timestamp not null)",
            "create table if not exists ledger_template ("
                    + "tenant_id varchar(255) not null,"
                    + " book_key varchar(128) not null,"
                    + " template_key varchar(128) not null,"
                    + " name varchar(512) not null,"
                    + " active boolean not null default true,"
                    + " lines_text text not null,"
                    + " required_dimensions varchar(2000),"
                    + " primary key (tenant_id, book_key, template_key))",
            "create table if not exists ledger_journal ("
                    + "id varchar(36) primary key, seq bigint not null,"
                    + " tenant_id varchar(255) not null,"
                    + " book_key varchar(128) not null,"
                    + " kind varchar(16) not null,"
                    + " period_key varchar(128) not null,"
                    + " effective_date date not null,"
                    + " posting_date date not null,"
                    + " source_type varchar(128), source_id varchar(512),"
                    + " memo varchar(2000), reason varchar(2000),"
                    + " template_key varchar(128), reversal_of varchar(36),"
                    + " idempotency_key varchar(128) not null,"
                    + " payload_hash varchar(64) not null,"
                    + " prev_hash varchar(64), entry_hash varchar(64) not null,"
                    + " actor_id varchar(255) not null,"
                    + " created_at timestamp not null,"
                    + " constraint ux_ledger_journal_idempotency unique"
                    + " (tenant_id, book_key, idempotency_key),"
                    + " constraint ux_ledger_journal_seq unique"
                    + " (tenant_id, book_key, seq))",
            "create table if not exists ledger_journal_line ("
                    + "journal_id varchar(36) not null, line_no int not null,"
                    + " tenant_id varchar(255) not null,"
                    + " book_key varchar(128) not null,"
                    + " account_key varchar(128) not null,"
                    + " side varchar(8) not null,"
                    + " amount numeric(38,10) not null,"
                    + " currency varchar(3) not null,"
                    + " exchange_rate numeric(38,10),"
                    + " functional_amount numeric(38,10),"
                    + " dimensions_text varchar(4000), memo varchar(2000),"
                    + " primary key (journal_id, line_no))",
            "create table if not exists ledger_journal_line_dimension ("
                    + "tenant_id varchar(255) not null,"
                    + " book_key varchar(128) not null,"
                    + " journal_id varchar(36) not null,"
                    + " line_no int not null,"
                    + " dimension_key varchar(128) not null,"
                    + " value_key varchar(128) not null,"
                    + " primary key (journal_id, line_no, dimension_key))",
            "create table if not exists ledger_reconciliation_run ("
                    + "id varchar(36) primary key,"
                    + " tenant_id varchar(255) not null,"
                    + " book_key varchar(128) not null, as_of_date date,"
                    + " status varchar(16) not null,"
                    + " accounts_checked int not null,"
                    + " actor_id varchar(255) not null,"
                    + " created_at timestamp not null)",
            "create table if not exists ledger_reconciliation_finding ("
                    + "run_id varchar(36) not null,"
                    + " account_key varchar(128) not null,"
                    + " currency varchar(3) not null,"
                    + " expected numeric(38,10) not null,"
                    + " actual numeric(38,10) not null,"
                    + " diff numeric(38,10) not null,"
                    + " primary key (run_id, account_key, currency))",
            "create table if not exists ledger_close_run ("
                    + "tenant_id varchar(255) not null,"
                    + " book_key varchar(128) not null,"
                    + " run_key varchar(128) not null,"
                    + " period_key varchar(128) not null,"
                    + " scheduled_for timestamp,"
                    + " lock_after_close boolean not null default false,"
                    + " rules_text text not null,"
                    + " payload_hash varchar(64) not null,"
                    + " status varchar(16) not null,"
                    + " findings_text text,"
                    + " closing_journal_id varchar(36),"
                    + " created_by varchar(255) not null,"
                    + " created_at timestamp not null,"
                    + " executed_by varchar(255), executed_at timestamp,"
                    + " primary key (tenant_id, book_key, run_key))",
            "create index if not exists ix_ledger_close_run_due"
                    + " on ledger_close_run (tenant_id, book_key, status,"
                    + " scheduled_for)",
            "create index if not exists ix_ledger_journal_source"
                    + " on ledger_journal (tenant_id, book_key, source_type,"
                    + " source_id, seq)",
            "create index if not exists ix_ledger_line_account"
                    + " on ledger_journal_line (tenant_id, book_key,"
                    + " account_key, currency)",
            "create index if not exists ix_ledger_line_dimension"
                    + " on ledger_journal_line_dimension (tenant_id, book_key,"
                    + " dimension_key, value_key)",
    };

    private final JdbcTemplate jdbc;
    private final Environment environment;

    public LedgerSchemaInitializer(JdbcTemplate jdbc,
                                   Environment environment) {
        this.jdbc = jdbc;
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        boolean flyway = environment.getProperty(
                "spring.flyway.enabled", Boolean.class, false);
        if (flyway) {
            return;
        }
        for (String ddl : DDL) {
            jdbc.execute(ddl);
        }
    }

    /** Cho test dựng schema trực tiếp trên H2. */
    public static void createAll(JdbcTemplate jdbc) {
        for (String ddl : DDL) {
            jdbc.execute(ddl);
        }
    }
}
