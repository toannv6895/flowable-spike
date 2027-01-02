-- Q5 (2027-01-02): pause relay theo tenant + dedup audit da instance.
--
-- 1) event_relay_pause: trang thai pause ben vung theo tenant.
-- Relay claim loai tru tenant dang pause; tenant khac chay tiep.
-- Message cua tenant pause nam nguyen PENDING, resume gui tiep.
-- DB state (khong in-memory) de da instance cung thay va song qua
-- restart; updated_by/reason de audit ai pause vi sao.
create table event_relay_pause (
    tenant_id  text primary key,
    paused     boolean not null default false,
    updated_by text,
    reason     text,
    updated_at timestamptz not null default now()
);

-- 2) Dedup audit: truoc day chi co stripe lock trong mot instance
-- (EventRuntimeService.withDedupLock) + check RECEIVED/SENT theo
-- (tenant, channel, dedup_key) — da instance race co the gui trung.
-- Partial unique index mirror dung check do: FAILED/REJECTED khong
-- chan retry cung dedup key, chi mot RECEIVED/SENT cho moi khoa.
-- Khu trung lich su truoc khi tao index: giu row som nhat moi khoa,
-- row trung sau chuyen DUPLICATE (khong xoa audit).
update event_instance_audit a
   set status = 'DUPLICATE'
 where a.dedup_key is not null
   and a.status in ('RECEIVED', 'SENT')
   and exists (
       select 1 from event_instance_audit b
        where b.tenant_id = a.tenant_id
          and b.channel_key is not distinct from a.channel_key
          and b.dedup_key = a.dedup_key
          and b.status in ('RECEIVED', 'SENT')
          and b.id < a.id
   );

create unique index ux_event_audit_dedup
    on event_instance_audit (tenant_id, channel_key, dedup_key)
    where dedup_key is not null
      and status in ('RECEIVED', 'SENT');
