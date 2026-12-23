/**
 * Shared HTTP seam: header identity and access contract, error handling, JSON error controller and transport, behind web.api.
 *
 * <p>Not responsible for: Business logic; login and IdP (identity). This is a sink and never calls back into other platform modules.
 *
 * <p>Tier: platform (index group: Tích hợp & kênh). Depends on kernel only; most platform and surface modules consume web.api.
 */
package com.example.spike.web;
