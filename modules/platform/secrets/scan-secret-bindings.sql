-- P0 residual secret-scope migration scan (READ ONLY).
-- Lists every tenant-authored secret reference that needs an
-- operator binding before prod enforcement, with the destination
-- declared in the definition. Never prints secret values; a
-- NON_CANONICAL ref (env//vault//aws//azure path, #field, dot)
-- must be renamed to secret://<name> in the definition first.
-- PostgreSQL. Adjust JSON paths if definition shapes change.

-- Service Registry: auth secretRef -> service-auth @ baseUrl,
-- clientSecretRef -> service-oauth2 @ tokenUrl/tokenExchangeUrl.
SELECT tenant_id,
       'service-auth' AS purpose,
       definition_json::jsonb #>> '{auth,secretRef}' AS ref,
       definition_json::jsonb ->> 'baseUrl' AS declared_destination,
       service_key AS definition_key
FROM sr_service_definition
WHERE definition_json::jsonb #>> '{auth,secretRef}' IS NOT NULL
UNION ALL
SELECT tenant_id, 'service-oauth2',
       definition_json::jsonb #>> '{auth,clientSecretRef}',
       COALESCE(definition_json::jsonb #>> '{auth,tokenExchangeUrl}',
                definition_json::jsonb #>> '{auth,tokenUrl}'),
       service_key
FROM sr_service_definition
WHERE definition_json::jsonb #>> '{auth,clientSecretRef}' IS NOT NULL
UNION ALL
-- Channels: authSecretRef inbound (no destination) / outbound
-- (options.url); external option refs need host review by hand.
SELECT tenant_id,
       CASE WHEN definition_json::jsonb ->> 'direction' = 'inbound'
            THEN 'channel-inbound' ELSE 'channel-outbound' END,
       definition_json::jsonb ->> 'authSecretRef',
       definition_json::jsonb #>> '{options,url}',
       channel_key
FROM channel_definition
WHERE definition_json::jsonb ->> 'authSecretRef' IS NOT NULL
UNION ALL
SELECT tenant_id, 'channel-external',
       opt.value, definition_json::jsonb #>> '{options,endpoint}',
       channel_key
FROM channel_definition,
     LATERAL jsonb_each_text(
         COALESCE(definition_json::jsonb -> 'options', '{}'::jsonb)) opt
WHERE opt.key LIKE '%SecretRef'
UNION ALL
-- Identity provider DB config: clientSecretRef -> identity-oidc
-- @ tokenUri (or discovery issuer host when tokenUri is absent).
SELECT tenant_id, 'identity-oidc',
       active_json::jsonb ->> 'clientSecretRef',
       COALESCE(active_json::jsonb ->> 'tokenUri',
                active_json::jsonb ->> 'issuerUri'),
       'identity-provider'
FROM identity_provider_config
WHERE active_json IS NOT NULL
  AND active_json::jsonb ->> 'clientSecretRef' IS NOT NULL
UNION ALL
-- Governance gitSecretRef -> governance-git @ remote host
-- (resolve not wired yet; grammar + binding still required).
SELECT tenant_id, 'governance-git', git_secret_ref, git_remote_url,
       workspace_key || '/' || app_key
FROM gov_policy
WHERE git_secret_ref IS NOT NULL
ORDER BY 1, 2, 5;
