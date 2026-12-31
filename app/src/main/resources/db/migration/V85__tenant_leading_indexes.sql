-- Robert L73: tenant-leading indexes. Census on real PostgreSQL
-- (273 tables, 200 with tenant_id): 32 tables had no index whose
-- first column is tenant_id, so every tenant-scoped query seq-
-- scanned (form_submission proven: Seq Scan, 50000 rows removed
-- by filter, for the L72 audit-list query). IF NOT EXISTS keeps
-- the migration idempotent; renumber on merge if V85 collides
-- (formpage lane also carries a V84).

CREATE INDEX IF NOT EXISTS idx_form_submission_tenant_form_id
    ON form_submission (tenant_id, form_key, id DESC);
CREATE INDEX IF NOT EXISTS idx_data_graph_snapshot_tenant_id ON data_graph_snapshot (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_do_audit_log_tenant_id ON do_audit_log (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_do_instance_tenant_id ON do_instance (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_do_reference_link_tenant_id ON do_reference_link (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_event_instance_audit_tenant_id ON event_instance_audit (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_external_call_journal_audit_tenant_id ON external_call_journal_audit (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_gov_approval_tenant_id ON gov_approval (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_identity_app_role_permission_tenant_id ON identity_app_role_permission (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_identity_bearer_denylist_tenant_id ON identity_bearer_denylist (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_identity_department_org_unit_tenant_id ON identity_department_org_unit (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_identity_deprovision_incident_tenant_id ON identity_deprovision_incident (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_identity_deprovision_policy_tenant_id ON identity_deprovision_policy (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_identity_saml_imported_config_tenant_id ON identity_saml_imported_config (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_identity_step_up_policy_tenant_id ON identity_step_up_policy (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_identity_sync_schedule_tenant_id ON identity_sync_schedule (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_ledger_period_event_tenant_id ON ledger_period_event (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_ledger_reconciliation_run_tenant_id ON ledger_reconciliation_run (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_notification_approval_link_tenant_id ON notification_approval_link (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_org_user_availability_tenant_id ON org_user_availability (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_record_projection_admin_run_tenant_id ON record_projection_admin_run (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_record_reconciliation_run_tenant_id ON record_reconciliation_run (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_sched_audit_tenant_id ON sched_audit (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_sla_audit_event_tenant_id ON sla_audit_event (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_sla_pending_signal_tenant_id ON sla_pending_signal (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_sla_signal_effect_tenant_id ON sla_signal_effect (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_sr_execution_log_tenant_id ON sr_execution_log (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_work_task_history_tenant_id ON work_task_history (tenant_id, id);
CREATE INDEX IF NOT EXISTS idx_external_call_request_body_tenant_journal ON external_call_request_body (tenant_id, journal_id);
CREATE INDEX IF NOT EXISTS idx_form_file_tenant_file ON form_file (tenant_id, file_id);
CREATE INDEX IF NOT EXISTS idx_oidc_pending_login_tenant_state ON oidc_pending_login (tenant_id, state_hash);
CREATE INDEX IF NOT EXISTS idx_sched_effect_tenant_idem ON sched_effect (tenant_id, idempotency_key);
