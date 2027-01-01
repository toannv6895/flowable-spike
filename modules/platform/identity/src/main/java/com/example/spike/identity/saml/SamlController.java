package com.example.spike.identity.saml;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.identity.application.BffSessionService;
import com.example.spike.audit.api.AuditDefaults;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.example.spike.audit.api.AuditTrail;

/**
 * SAML 2.0 Service Provider endpoints. ALL of these must be permit-all in
 * the security filter chain (the browser arrives unauthenticated, the IdP
 * posts the assertion): {@code /api/identity/saml/**} — metadata, login,
 * acs, logout, slo. See docs/identity-saml-status.md.
 *
 * <ul>
 *   <li>GET metadata — SP EntityDescriptor XML for the IdP admin.</li>
 *   <li>GET login — SP-initiated SSO: 302 to the IdP with a Redirect-
 *       binding AuthnRequest (DEFLATE+Base64, RelayState = local return
 *       path).</li>
 *   <li>POST acs — validates the SAMLResponse (signature against the
 *       configured IdP cert, Conditions, audience, recipient, replay),
 *       creates the shared BFF session
 *       ({@code BffSessionService.create(user, tenant, groups, name,
 *       email, sessionIndex, "saml")}), sets the session cookie and
 *       redirects to RelayState.</li>
 *   <li>GET logout — SP-initiated Single Logout: destroys the local BFF
 *       session and 302s a LogoutRequest to the IdP SLO endpoint.</li>
 *   <li>GET/POST slo — IdP-initiated LogoutRequest (destroys matching
 *       BFF sessions, answers LogoutResponse) and LogoutResponse
 *       (finishes SP-initiated logout locally). Best effort: the local
 *       cookie is always cleared.</li>
 * </ul>
 */
@RestController
@RequestMapping(SamlConstants.BASE_PATH)
public class SamlController {

    private static final Logger LOG =
            LoggerFactory.getLogger(SamlController.class);

    private final SamlProperties properties;
    private final SamlMetadataService metadataService;
    private final SamlRequestFactory requestFactory;
    private final SamlRedirectBinding redirectBinding;
    private final SamlResponseValidator responseValidator;
    private final SamlLogoutParser logoutParser;
    private final BffSessionService bffSessions;
    private final AuditTrail audit;
    private org.springframework.beans.factory.ObjectProvider<
            com.example.spike.org.api.OrgProfileSync> profiles;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setProfiles(org.springframework.beans.factory.ObjectProvider<
            com.example.spike.org.api.OrgProfileSync> profiles) {
        this.profiles = profiles;
    }

    public SamlController(SamlProperties properties,
                          SamlMetadataService metadataService,
                          SamlRequestFactory requestFactory,
                          SamlRedirectBinding redirectBinding,
                          SamlResponseValidator responseValidator,
                          SamlLogoutParser logoutParser,
                          BffSessionService bffSessions) {
        this(properties, metadataService, requestFactory, redirectBinding,
                responseValidator, logoutParser, bffSessions, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SamlController(SamlProperties properties,
                          SamlMetadataService metadataService,
                          SamlRequestFactory requestFactory,
                          SamlRedirectBinding redirectBinding,
                          SamlResponseValidator responseValidator,
                          SamlLogoutParser logoutParser,
                          BffSessionService bffSessions,
                          AuditTrail audit) {
        this.properties = properties;
        this.metadataService = metadataService;
        this.requestFactory = requestFactory;
        this.redirectBinding = redirectBinding;
        this.responseValidator = responseValidator;
        this.logoutParser = logoutParser;
        this.bffSessions = bffSessions;
        this.audit = audit;
    }

    @GetMapping(value = "/metadata",
            produces = "application/samlmetadata+xml")
    public ResponseEntity<String> metadata() {
        requireEnabled();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        "application/samlmetadata+xml;charset=UTF-8"))
                .body(metadataService.metadataXml());
    }

    @GetMapping("/login")
    public ResponseEntity<Void> login(
            @RequestParam(required = false) String relayState,
            @RequestParam(required = false) String returnTo) {
        requireEnabled();
        String target = safeLocalPath(
                relayState != null ? relayState : returnTo,
                properties.getPostLoginUrl());
        String url = redirectBinding.buildRedirectUrl(
                properties.getIdpSsoUrl().trim(),
                requestFactory.authnRequest(), target, false);
        return redirect(url, null);
    }

    @PostMapping(value = "/acs",
            consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Void> acs(
            @RequestParam(SamlConstants.PARAM_SAML_RESPONSE) String samlResponse,
            @RequestParam(value = SamlConstants.PARAM_RELAY_STATE,
                    required = false) String relayState) {
        requireEnabled();
        SamlIdentity identity = responseValidator.validate(samlResponse);
        jitProvision(identity);
        BffSessionService.CreatedSession created = bffSessions.create(
                identity.userId(), identity.tenantId(), identity.groups(),
                identity.name(), identity.email(), identity.sessionIndex(),
                SamlConstants.AUTH_SOURCE);
        if (identity.nameId() != null
                && !identity.nameId().equals(identity.userId())) {
            // Keep the NameID as the session subject so SLO
            // (destroyBySidOrSubject / LogoutRequest NameID) matches it
            // even when the user id came from a mapped attribute.
            bffSessions.bindSubject(created.sessionId(), identity.nameId());
        }
        LOG.info("SAML login: user={} tenant={} groups={}",
                identity.userId(), identity.tenantId(), identity.groups());
        if (audit != null) audit.record(
                com.example.spike.audit.api.AuditTrail.AuditEvent.user(
                        identity.tenantId(), AuditDefaults.LOGIN,
                        "saml.login", identity.userId(), "session", null,
                        AuditDefaults.SUCCESS,
                        "groups=" + identity.groups().size())
                        .withContext(
                                new com.example.spike.audit.api
                                        .AuditTrail.Context("identity",
                                                "identity/login",
                                                created.sessionId(), null,
                                                null, true)));
        String target = safeLocalPath(relayState, properties.getPostLoginUrl());
        return redirect(target, bffSessions.sessionCookieHeader(created));
    }

    /**
     * JIT provisioning (optional, spike.identity.saml.jit-enabled):
     * create/update the org UserProfile from the assertion. When JIT
     * is off, unknown/inactive users are rejected at ACS.
     */
    private void jitProvision(SamlIdentity identity) {
        if (profiles == null) return;
        var repo = profiles.getIfAvailable();
        if (repo == null) return;
        var existing = repo.profileByUserId(
                identity.tenantId(), identity.userId());
        if (!properties.isJitEnabled()) {
            if (existing.isEmpty() || !existing.get().active()) {
                throw new SamlException(SamlConstants.ERR_MALFORMED, 403,
                        "SAML JIT is disabled and user is not provisioned: "
                        + identity.userId());
            }
            return;
        }
        var profile = existing.orElseGet(() ->
                com.example.spike.org.api.OrgProfileSync.ProfileData
                        .newProfile(identity.tenantId(), identity.userId()))
                .withDisplayName(identity.name() != null
                        ? identity.name() : identity.userId())
                .withExternalId(identity.nameId())
                .withSource("saml")
                .withActive(true)
                .withLastSyncAt(java.time.Instant.now());
        if (identity.email() != null) {
            profile = profile.withEmail(identity.email());
        }
        repo.saveProfile(profile);
    }

    @GetMapping("/logout")
    public ResponseEntity<Void> logout(
            @RequestParam(required = false) String relayState,
            @RequestParam(required = false) String nameId,
            @RequestParam(required = false) String sessionIndex,
            @RequestHeader(value = HttpHeaders.COOKIE, required = false)
            String cookieHeader) {
        requireEnabled();
        String resolvedNameId = blankToNull(nameId);
        String resolvedSessionIndex = blankToNull(sessionIndex);
        String sessionId = bffSessions.sessionIdFromCookieHeader(cookieHeader);
        var session = bffSessions.find(sessionId);
        if (session.isPresent()) {
            if (resolvedNameId == null) {
                resolvedNameId = session.get().getSubject();
            }
            if (resolvedSessionIndex == null) {
                resolvedSessionIndex = session.get().getSid();
            }
        }
        if (sessionId != null) {
            bffSessions.destroy(sessionId);
            if (audit != null) audit.record(session.map(x -> x.getTenant()).orElse(null),
                    AuditDefaults.LOGOUT, "saml.logout",
                    session.map(x -> x.getUser()).orElse(null), "session",
                    null, AuditDefaults.SUCCESS, null);
        }
        String target = safeLocalPath(relayState,
                properties.getPostLogoutUrl());
        String idpSloUrl = blankToNull(properties.getIdpSloUrl());
        if (idpSloUrl != null && resolvedNameId != null) {
            String url = redirectBinding.buildRedirectUrl(idpSloUrl,
                    requestFactory.logoutRequest(resolvedNameId,
                            properties.getNameIdFormat(),
                            resolvedSessionIndex),
                    target, false);
            return redirect(url, bffSessions.clearCookieHeader());
        }
        return redirect(target, bffSessions.clearCookieHeader());
    }

    @GetMapping("/slo")
    public ResponseEntity<?> sloGet(
            @RequestParam(value = SamlConstants.PARAM_SAML_REQUEST,
                    required = false) String samlRequest,
            @RequestParam(value = SamlConstants.PARAM_SAML_RESPONSE,
                    required = false) String samlResponse,
            @RequestParam(value = SamlConstants.PARAM_RELAY_STATE,
                    required = false) String relayState,
            HttpServletRequest request) {
        requireEnabled();
        boolean querySigned = redirectBinding.verifyQuerySignature(
                request.getQueryString());
        if (samlRequest != null) {
            byte[] xml = SamlXml.inflateBase64(samlRequest,
                    properties.getMaxResponseBytes());
            return handleLogoutRequest(xml, querySigned, relayState, false);
        }
        if (samlResponse != null) {
            byte[] xml = SamlXml.inflateBase64(samlResponse,
                    properties.getMaxResponseBytes());
            return handleLogoutResponse(xml, querySigned, relayState);
        }
        throw new SamlException(SamlConstants.ERR_MALFORMED, 400,
                "SLO endpoint requires SAMLRequest or SAMLResponse");
    }

    @PostMapping(value = "/slo",
            consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<?> sloPost(
            @RequestParam(value = SamlConstants.PARAM_SAML_REQUEST,
                    required = false) String samlRequest,
            @RequestParam(value = SamlConstants.PARAM_SAML_RESPONSE,
                    required = false) String samlResponse,
            @RequestParam(value = SamlConstants.PARAM_RELAY_STATE,
                    required = false) String relayState) {
        requireEnabled();
        if (samlRequest != null) {
            byte[] xml = SamlXml.decodeBase64(samlRequest,
                    properties.getMaxResponseBytes());
            return handleLogoutRequest(xml, false, relayState, true);
        }
        if (samlResponse != null) {
            byte[] xml = SamlXml.decodeBase64(samlResponse,
                    properties.getMaxResponseBytes());
            return handleLogoutResponse(xml, false, relayState);
        }
        throw new SamlException(SamlConstants.ERR_MALFORMED, 400,
                "SLO endpoint requires SAMLRequest or SAMLResponse");
    }

    private ResponseEntity<?> handleLogoutRequest(byte[] xml,
                                                  boolean querySigned,
                                                  String relayState,
                                                  boolean postBinding) {
        SamlLogoutParser.LogoutRequest logout =
                logoutParser.parseRequest(xml, querySigned);
        int destroyed = 0;
        if (logout.sessionIndexes().isEmpty()) {
            destroyed += bffSessions.destroyBySidOrSubject(
                    null, logout.nameId());
        } else {
            for (String sessionIndex : logout.sessionIndexes()) {
                destroyed += bffSessions.destroyBySidOrSubject(
                        sessionIndex, logout.nameId());
            }
        }
        LOG.info("SAML SLO LogoutRequest: nameId={} sessionsDestroyed={} "
                + "signed={}", logout.nameId(), destroyed,
                logout.signatureValid());
        String idpSloUrl = blankToNull(properties.getIdpSloUrl());
        String logoutResponse = requestFactory.logoutResponse(logout.id());
        if (idpSloUrl == null) {
            return redirect(safeLocalPath(relayState,
                    properties.getPostLogoutUrl()),
                    bffSessions.clearCookieHeader());
        }
        if (postBinding) {
            return ResponseEntity.ok()
                    .contentType(MediaType.TEXT_HTML)
                    // R96: CSP rieng cho form auto-submit SLO
                    // (inline onload + POST sang IdP); CSP API
                    // mac dinh khoa chat khong ap cho response nay.
                    .header("Content-Security-Policy",
                            "default-src 'none'; "
                            + "script-src 'unsafe-inline'; "
                            + "form-action https:; "
                            + "frame-ancestors 'none'; "
                            + "base-uri 'none'")
                    .header(HttpHeaders.SET_COOKIE,
                            bffSessions.clearCookieHeader())
                    .body(postBindingForm(idpSloUrl, logoutResponse,
                            relayState));
        }
        String url = redirectBinding.buildRedirectUrl(idpSloUrl,
                logoutResponse, relayState, true);
        return redirect(url, bffSessions.clearCookieHeader());
    }

    private ResponseEntity<?> handleLogoutResponse(byte[] xml,
                                                   boolean querySigned,
                                                   String relayState) {
        SamlLogoutParser.LogoutResponse logout =
                logoutParser.parseResponse(xml, querySigned);
        LOG.info("SAML SLO LogoutResponse: success={} signed={}",
                logout.success(), logout.signatureValid());
        return redirect(safeLocalPath(relayState,
                properties.getPostLogoutUrl()),
                bffSessions.clearCookieHeader());
    }

    /** Auto-submit form answering a POST-binding LogoutRequest. */
    private String postBindingForm(String action, String messageXml,
                                   String relayState) {
        String encoded = Base64.getEncoder().encodeToString(
                messageXml.getBytes(StandardCharsets.UTF_8));
        StringBuilder html = new StringBuilder()
                .append("<!DOCTYPE html><html><body onload=\"")
                .append("document.forms[0].submit()\">")
                .append("<form method=\"post\" action=\"")
                .append(SamlXml.escape(action)).append("\">")
                .append("<input type=\"hidden\" name=\"SAMLResponse\" value=\"")
                .append(SamlXml.escape(encoded)).append("\"/>");
        if (relayState != null && !relayState.isBlank()) {
            html.append("<input type=\"hidden\" name=\"RelayState\" value=\"")
                    .append(SamlXml.escape(relayState)).append("\"/>");
        }
        return html.append("</form></body></html>").toString();
    }

    private ResponseEntity<Void> redirect(String location,
                                          String setCookie) {
        ResponseEntity.BodyBuilder builder = ResponseEntity
                .status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, location);
        if (setCookie != null) {
            builder.header(HttpHeaders.SET_COOKIE, setCookie);
        }
        return builder.build();
    }

    /**
     * RelayState is attacker-controlled: only local absolute paths are
     * honoured (no scheme, no protocol-relative //host, no backslashes),
     * anything else falls back to the configured post-login/logout URL.
     */
    static String safeLocalPath(String candidate, String fallback) {
        String safeFallback = fallback == null || fallback.isBlank()
                ? "/" : fallback.trim();
        if (candidate == null || candidate.isBlank()
                || candidate.length() > 2048) {
            return safeFallback;
        }
        String value = candidate.trim();
        if (!value.startsWith("/") || value.startsWith("//")
                || value.contains("\\")
                || value.chars().anyMatch(c -> c < 0x20 || c == 0x7F)) {
            return safeFallback;
        }
        return value;
    }

    private void requireEnabled() {
        if (!properties.isEnabled()) {
            throw new SamlException(SamlConstants.ERR_DISABLED, 503,
                    "SAML SP is disabled "
                            + "(spike.identity.saml.enabled=false)");
        }
        var missing = properties.missingRequired();
        if (!missing.isEmpty()) {
            throw new SamlException(SamlConstants.ERR_NOT_CONFIGURED, 503,
                    "SAML SP is not configured: "
                            + String.join(", ", missing));
        }
    }

    @ExceptionHandler(SamlException.class)
    public ResponseEntity<Map<String, Object>> handleSaml(SamlException e) {
        LOG.warn("SAML request rejected: {} {}", e.getErrorCode(),
                e.getMessage());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("errorCode", e.getErrorCode());
        body.put("message", e.getMessage());
        return ResponseEntity.status(e.getStatus()).body(body);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
