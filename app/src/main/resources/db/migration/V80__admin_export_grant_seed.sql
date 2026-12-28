-- QA28-F-1 own-decision 2026-12-28: group admin alone no longer
-- grants EXPORT (DefaultDataAccessGate). Seed an explicit,
-- revocable EXPORT grant for group admin on every record type
-- already present in the current published/draft record-data
-- policy, so existing tenant admins keep exporting what they
-- could export before -- now through a visible grant that can
-- be revoked with immediate effect. Types created after this
-- migration get no implicit grant. Skipped when the result
-- would exceed the 512-grant parse cap (fail-closed, admin
-- then grants EXPORT explicitly per type). content_hash is
-- cleared because the seed changes the frozen content; the
-- next publish recomputes it.
-- NOTE integrator: V80 also used by sequence/extractor branches;
-- renumber on merge order.
with target as (
    select id, grants_json
    from data_access_policy
    where policy_key = 'record-data'
      and status in ('published', 'draft')
),
types as (
    select t.id, g ->> 'typeKey' as type_key
    from target t
    cross join lateral jsonb_array_elements(t.grants_json) g
    where g ->> 'typeKey' is not null
    group by t.id, g ->> 'typeKey'
),
missing as (
    select ty.id, ty.type_key
    from types ty
    join target t on t.id = ty.id
    where not exists (
        select 1
        from jsonb_array_elements(t.grants_json) g
        where g ->> 'typeKey' = ty.type_key
          and g #>> '{subject,kind}' = 'group'
          and g #>> '{subject,key}' = 'admin'
          and g -> 'operations' ? 'export'
    )
),
seeded as (
    select m.id,
           jsonb_agg(jsonb_build_object(
               'subject', jsonb_build_object(
                   'kind', 'group', 'key', 'admin'),
               'typeKey', m.type_key,
               'operations', jsonb_build_array('export'),
               'rowPredicate', null,
               'fields', jsonb_build_object(
                   'default', 'read',
                   'overrides', '{}'::jsonb),
               'actions', jsonb_build_array(),
               'source', null)) as extra
    from missing m
    group by m.id
)
update data_access_policy p
set grants_json = p.grants_json || s.extra,
    content_hash = null,
    updated_by = 'qa28fix-sec-seed',
    updated_at = now()
from seeded s
where p.id = s.id
  and jsonb_array_length(p.grants_json)
      + jsonb_array_length(s.extra) <= 512;
