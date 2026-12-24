-- Login theo host (lat hep control plane, own-decision
-- 2026-12-24): pending login gan tenant + environment de callback
-- doi code dung client da phat hanh, khong roi ve client mac dinh
-- cua tenant. Additive, hang cu null = login theo profile tenant.
alter table oidc_pending_login add column environment_key varchar(64);
