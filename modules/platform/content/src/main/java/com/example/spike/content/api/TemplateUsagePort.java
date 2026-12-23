package com.example.spike.content.api;

/**
 * Driven port (step 4): content asks whether any design model in the
 * tenant references a template key, without depending on design. Only
 * the owning module (content) and the adapter module (design) may
 * reference this port; ArchitectureRatchetTest enforces the allowlist.
 * The boolean is only the design-side 0/1 contribution to the template
 * usage count (the generated-document side adds its own 0/1, total at
 * most 2); matching keeps the substring semantics and repository order
 * of the scan it replaces, exact tenant.
 */
public interface TemplateUsagePort {

    boolean anyDesignModelReferences(String tenantId, String templateKey);
}
