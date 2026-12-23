/**
 * Resolution of secret:// references through vault lookup and secret-bearing HTTP transport, behind secrets.api.
 *
 * <p>Not responsible for: Access policy (security), IdP configuration (identity).
 *
 * <p>Tier: platform (index group: Danh tính, bảo mật & kiểm toán). Platform sink with no internal dependencies; eventregistry, identity, notification and serviceregistry consume secrets.api.
 */
package com.example.spike.secrets;
