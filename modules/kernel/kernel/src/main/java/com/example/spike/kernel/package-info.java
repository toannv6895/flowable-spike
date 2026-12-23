/**
 * Shared vocabulary only: tenant/user context, ApiException, header constants and the paging contract.
 *
 * <p>Not responsible for: Business policy or state; the access-forms gate lives in web.api, not here.
 *
 * <p>Tier: kernel (index group: Nền dùng chung). Internal fan-out is zero; framework allowlist is spring-context + jackson-databind only (design section 4). Consumers import kernel vocabulary directly.
 */
package com.example.spike.kernel;
