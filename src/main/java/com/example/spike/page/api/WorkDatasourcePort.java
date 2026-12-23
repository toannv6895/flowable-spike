package com.example.spike.page.api;

import java.util.Map;
import java.util.Set;

/**
 * Driven port (step 4): page datatables read work tasks/cases/
 * processes without depending on work. Only the owning module (page)
 * and the adapter module (work) may reference this port;
 * ArchitectureRatchetTest enforces the allowlist. Rows keep the exact
 * map shape the work services return; tenant/user/groups are passed
 * raw and normalised by the work services, as before. There is no
 * page-access gate inside this port — the page controller gate runs
 * before page data resolves.
 */
public interface WorkDatasourcePort {

    Map<String, Object> tasks(String tenantId, String userId,
                              Set<String> groups);

    Map<String, Object> caseInstances(String tenantId);

    Map<String, Object> processInstances(String tenantId);
}
