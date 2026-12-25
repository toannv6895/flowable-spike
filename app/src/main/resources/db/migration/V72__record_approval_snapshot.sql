-- P0 approval snapshot/SoD: yêu cầu duyệt đóng băng nội dung + hash,
-- phiếu theo seat (quorum/uỷ quyền), uỷ quyền có thời hạn/phạm vi.
-- Snapshot không có đường update; open_key duy nhất cho yêu cầu đang
-- mở của (tenant, binding, record), null khi đã đóng.
create table record_approval_request (
    id                  text primary key,
    tenant_id           text not null,
    binding_key         text not null,
    record_id           text not null,
    type_key            text not null,
    snapshot_version    integer not null,
    snapshot_hash       text not null,
    snapshot_json       text not null,
    record_row_version  bigint not null,
    maker_id            text,
    submitter_id        text,
    approvers_json      text not null,
    quorum_mode         text not null,
    quorum_required     integer not null,
    state               text not null check (state in ('OPEN', 'CLOSED')),
    outcome             text,
    due_at              timestamp,
    expires_at          timestamp,
    escalated_at        timestamp,
    open_key            text,
    created_at          timestamp not null,
    decided_at          timestamp,
    decided_by          text
);

create unique index uq_record_approval_request_open
    on record_approval_request (open_key);

create index ix_record_approval_request_record
    on record_approval_request (tenant_id, binding_key, record_id);

create table record_approval_vote (
    id              text primary key,
    request_id      text not null,
    tenant_id       text not null,
    seat_user       text not null,
    voter_user      text not null,
    on_behalf_of    text,
    decision        text not null,
    note            text,
    idempotency_key text,
    snapshot_hash   text,
    created_at      timestamp not null
);

create unique index uq_record_approval_vote_seat
    on record_approval_vote (request_id, seat_user);

create unique index uq_record_approval_vote_idem
    on record_approval_vote (tenant_id, idempotency_key);

create table record_approval_delegation (
    id          text primary key,
    tenant_id   text not null,
    delegator   text not null,
    delegate    text not null,
    binding_key text,
    valid_from  timestamp not null,
    valid_to    timestamp not null,
    reason      text,
    created_by  text not null,
    revoked_at  timestamp,
    created_at  timestamp not null
);

create index ix_record_approval_delegation_delegate
    on record_approval_delegation (tenant_id, delegate);
