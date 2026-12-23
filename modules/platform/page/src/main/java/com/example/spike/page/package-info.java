/**
 * Page definitions, page validation and datatable datasource resolution behind page.api.
 *
 * <p>Not responsible for: Form schema (form, consumed through form.api), work rows (work, through WorkDatasourcePort), workspace-app mounting (workspaceapp, through PageAccessPort), design registry (design, through ModelRegistryPort).
 *
 * <p>Tier: platform (ArchitectureRatchetTest TIER map; cluster DAG
 * content &lt; form &lt; page &lt; work). Adjacent modules: form through form.api only; work through page.api WorkDatasourcePort adapter.
 */
package com.example.spike.page;
