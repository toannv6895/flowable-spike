/**
 * Work inbox, task/case/process runtime views, task documents and sample seeding. No work.api contract yet: WorkTasks/WorkInstances are deferred until hub/inspect consumers arrive (step 6).
 *
 * <p>Not responsible for: Form authoring/submission (form, consumed through form.api), content storage (content, through content.api), page definitions (page, through the WorkDatasourcePort adapter).
 *
 * <p>Tier: surface (ArchitectureRatchetTest TIER map; cluster DAG
 * content &lt; form &lt; page &lt; work). Adjacent modules: form and content through their api only; page through page.api only.
 */
package com.example.spike.work;
