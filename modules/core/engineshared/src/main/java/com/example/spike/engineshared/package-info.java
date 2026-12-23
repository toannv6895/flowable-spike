/**
 * Shared engine infrastructure: definition read/write, task and model-type compilers, expression support, the sr:reference vocabulary and ports for platform modules, behind engineshared.api.
 *
 * <p>Not responsible for: Notation-specific logic (bpmn/cmmn/dmn) and platform capabilities; the seed runner and two entities/repositories here are named persistence debt.
 *
 * <p>Tier: core (index group: Engine chuẩn). Depends on kernel only; core, platform and surface modules consume engineshared.api.
 */
package com.example.spike.engineshared;
