-- Rich-text comment bodies: body_html holds server-sanitized HTML
-- (allowlist p/br/strong/em/u/ul/ol/li/a, a[href] http/https only).
-- body stays the plain-text extract that mention parsing, search and
-- notification excerpts read. Nullable on purpose: existing and
-- plain-text comments keep body_html = null, no backfill.
alter table collab_comment
    add column body_html varchar(20000);
alter table collab_comment_history
    add column body_html varchar(20000);
