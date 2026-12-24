/**
 * Unified audit trail write, read and search: per-tenant append-only hash chain, masked diff, retention/checkpoint, outbox, mirror, index projection and app-log capture, behind audit.api.
 *
 * <p>Not responsible for: Business history and housekeeping (history); the audit operator HTTP surface (hub).
 *
 * <p>Tier: platform (index group: Danh tính, bảo mật & kiểm toán). Depends on engineshared only; most platform and surface modules write and read through audit.api.
 */
package com.example.spike.audit;
