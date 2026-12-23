/**
 * Form definitions, schema validation, submission, attachment files and form datasources behind form.api.
 *
 * <p>Not responsible for: Page definitions (page, reached through PageDefinitionPort), work inbox/history (work, through TaskHistoryPort), design registry and security policies (design, through ModelRegistryPort/SecurityPolicyPort).
 *
 * <p>Tier: platform (ArchitectureRatchetTest TIER map; cluster DAG
 * content &lt; form &lt; page &lt; work). Adjacent modules: page and work through form.api only; content through content.api only.
 */
package com.example.spike.form;
