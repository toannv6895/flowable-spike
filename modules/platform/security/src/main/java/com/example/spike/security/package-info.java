/**
 * ABAC evaluation and resources, management access control, model content guard, security policies and the RBAC core (permission registry, versioned roles, assignments, shadow differential), behind security.api.
 *
 * <p>Not responsible for: Login and sessions (identity), secret storage and resolution (secrets), header identity (web).
 *
 * <p>Tier: platform (index group: Danh tính, bảo mật & kiểm toán). Consumes assignment, engineshared, kernel, org and web through their api packages; many platform modules consume security.api.
 */
package com.example.spike.security;
