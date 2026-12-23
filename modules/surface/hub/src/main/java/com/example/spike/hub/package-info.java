/**
 * Hub is the operations surface: instance/job/content/identity
 * administration and, since step 6a, the audit operator surface
 * (unified audit list/export, scoped audit trail, audit search,
 * index status/rebuild and app-logs under {@code /api/audit/**}
 * and {@code /api/hub/**}). Audit writing/reading/search itself
 * lives behind the {@code audit.api} contracts; hub owns only the
 * operator authorization composition and HTTP surface.
 */
package com.example.spike.hub;
