/**
 * Content store: folder tree, version chains, document definitions, templates, renditions and the form/task file capability behind content.api.
 *
 * <p>Not responsible for: Form definition authoring (form), page authoring (page), work inbox (work), design registry (design, reached through TemplateUsagePort).
 *
 * <p>Tier: platform (ArchitectureRatchetTest TIER map; cluster DAG
 * content &lt; form &lt; page &lt; work). Adjacent modules: form and work through content.api only; driven ports MetadataFormPort/LegacyFormFilePort (adapter form) and TemplateUsagePort (adapter design).
 */
package com.example.spike.content;
