package com.example.spike.identity.access;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.identity.domain.ErrorCodes;
import com.example.spike.identity.domain.IdentityException;
import com.example.spike.identity.saml.SamlConstants;
import com.example.spike.identity.saml.SamlProperties;
import com.example.spike.identity.saml.SamlXml;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.w3c.dom.Element;

/**
 * SAML admin depth (Batch4): IdP metadata import (entityID, SSO/SLO
 * endpoints, signing certs, NameID formats), preset defaults
 * (ADFS/Okta/WSO2/Entra/Keycloak), cert rotation report (fingerprints
 * + expiry of every configured/imported cert) and runtime apply of an
 * imported config (in-memory properties; persist via env/secret for
 * restart durability — stated honestly in the response).
 */
@Service
public class SamlAdminService {
    public static final Map<String, Map<String, String>> PRESETS = Map.of(
            "adfs", Map.of("nameIdFormat", SamlConstants.NAMEID_PERSISTENT,
                    "userAttribute",
                    "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/nameidentifier",
                    "groupsAttribute",
                    "http://schemas.microsoft.com/ws/2008/06/identity/claims/groups"),
            "okta", Map.of("nameIdFormat", SamlConstants.NAMEID_EMAIL,
                    "userAttribute", "email", "groupsAttribute", "groups"),
            "wso2", Map.of("nameIdFormat", SamlConstants.NAMEID_EMAIL,
                    "userAttribute",
                    "http://wso2.org/claims/emailaddress",
                    "groupsAttribute", "http://wso2.org/claims/role"),
            "entra", Map.of("nameIdFormat", SamlConstants.NAMEID_PERSISTENT,
                    "userAttribute",
                    "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/nameidentifier",
                    "groupsAttribute",
                    "http://schemas.microsoft.com/ws/2008/06/identity/claims/groups"),
            "keycloak", Map.of("nameIdFormat", SamlConstants.NAMEID_EMAIL,
                    "userAttribute", "email", "groupsAttribute", "groups"),
            "generic", Map.of("nameIdFormat", SamlConstants.NAMEID_EMAIL));

    private final SamlImportedConfigRepository configs;
    private final SamlProperties properties;

    public SamlAdminService(SamlImportedConfigRepository configs,
            SamlProperties properties) {
        this.configs = configs; this.properties = properties;
    }

    public Map<String, Object> presets() {
        Map<String, Object> out = new LinkedHashMap<>();
        PRESETS.forEach((k, v) -> out.put(k, v));
        return out;
    }

    /** Parses IdP metadata XML; preview only, nothing applied. */
    public Map<String, Object> parseMetadata(String xml) {
        if (xml == null || xml.isBlank()) {
            throw new IdentityException(ErrorCodes.VALIDATION, 400,
                    "metadata XML is required");
        }
        var doc = SamlXml.parse(xml.getBytes(StandardCharsets.UTF_8));
        Element root = doc.getDocumentElement();
        Element descriptor = "EntityDescriptor".equals(root.getLocalName())
                ? root : SamlXml.descendants(root,
                        SamlConstants.NS_METADATA, "EntityDescriptor")
                        .stream().findFirst().orElse(root);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("entityId", SamlXml.attr(descriptor, "entityID"));
        String validUntil = SamlXml.attr(descriptor, "validUntil");
        out.put("validUntil", validUntil);
        Element idp = SamlXml.descendants(descriptor,
                SamlConstants.NS_METADATA, "IDPSSODescriptor")
                .stream().findFirst().orElse(null);
        if (idp == null) {
            throw new IdentityException(ErrorCodes.VALIDATION, 400,
                    "Metadata has no IDPSSODescriptor");
        }
        out.put("ssoUrl", endpoint(idp, "SingleSignOnService"));
        out.put("sloUrl", endpoint(idp, "SingleLogoutService"));
        List<String> formats = SamlXml.children(idp,
                SamlConstants.NS_METADATA, "NameIDFormat").stream()
                .map(SamlXml::text).filter(v -> v != null).toList();
        out.put("nameIdFormats", formats);
        List<Map<String, Object>> certs = new ArrayList<>();
        List<String> pems = new ArrayList<>();
        for (Element key : SamlXml.children(idp,
                SamlConstants.NS_METADATA, "KeyDescriptor")) {
            String use = SamlXml.attr(key, "use");
            if (use != null && !"signing".equals(use)) continue;
            for (Element certEl : SamlXml.descendants(key,
                    "http://www.w3.org/2000/09/xmldsig#", "X509Certificate")) {
                String b64 = SamlXml.text(certEl);
                if (b64 == null) continue;
                b64 = b64.replaceAll("\\s", "");
                pems.add("-----BEGIN CERTIFICATE-----\n" + b64
                        + "\n-----END CERTIFICATE-----");
                certs.add(certInfo(b64));
            }
        }
        out.put("certificates", certs);
        out.put("certificateCount", certs.size());
        out.put("_pems", pems);
        return out;
    }

    private String endpoint(Element idp, String local) {
        String redirect = null;
        String post = null;
        for (Element e : SamlXml.children(idp, SamlConstants.NS_METADATA,
                local)) {
            String binding = SamlXml.attr(e, "Binding");
            String location = SamlXml.attr(e, "Location");
            if (binding != null && binding.contains("Redirect")) {
                redirect = location;
            } else if (binding != null && binding.contains("POST")) {
                post = location;
            } else if (redirect == null) {
                redirect = location;
            }
        }
        return redirect != null ? redirect : post;
    }

    private Map<String, Object> certInfo(String b64) {
        Map<String, Object> v = new LinkedHashMap<>();
        try {
            byte[] der = Base64.getDecoder().decode(b64);
            X509Certificate cert = (X509Certificate) CertificateFactory
                    .getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(der));
            v.put("subject", cert.getSubjectX500Principal().getName());
            v.put("notBefore", cert.getNotBefore().toInstant().toString());
            v.put("notAfter", cert.getNotAfter().toInstant().toString());
            v.put("expired", cert.getNotAfter().toInstant()
                    .isBefore(Instant.now()));
            v.put("fingerprintSha256", HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(der)));
        } catch (Exception e) {
            v.put("error", "unparseable certificate");
        }
        return v;
    }

    @Transactional
    @SuppressWarnings("unchecked")
    public Map<String, Object> importMetadata(String tenant, String preset,
            String xml, boolean apply) {
        Map<String, Object> parsed = parseMetadata(xml);
        List<String> pems = (List<String>) parsed.remove("_pems");
        String t = AppAccessService.tenant(tenant);
        SamlImportedConfig config = configs.findByTenantId(t)
                .orElseGet(SamlImportedConfig::new);
        config.setTenantId(t);
        config.setPreset(preset == null ? "generic" : preset.trim());
        config.setEntityId((String) parsed.get("entityId"));
        config.setSsoUrl((String) parsed.get("ssoUrl"));
        config.setSloUrl((String) parsed.get("sloUrl"));
        config.setNameIdFormats(String.join(",",
                (List<String>) parsed.get("nameIdFormats")));
        config.setCertificatesPem(String.join("\n", pems));
        List<String> fps = ((List<Map<String, Object>>) parsed
                .get("certificates")).stream()
                .map(c -> String.valueOf(c.get("fingerprintSha256")))
                .toList();
        config.setCertFingerprints(String.join(",", fps));
        String validUntil = (String) parsed.get("validUntil");
        config.setValidUntil(validUntil == null ? null
                : SamlXml.parseInstant(validUntil));
        config.touch();
        configs.save(config);
        parsed.put("tenantId", t);
        parsed.put("preset", config.getPreset());
        parsed.put("presetDefaults",
                PRESETS.getOrDefault(config.getPreset(), Map.of()));
        parsed.put("applied", false);
        if (apply) {
            // Runtime apply: properties are the live config object.
            // Cert PEMs are public material; loader accepts inline PEM
            // for certificates (never for private keys).
            properties.setIdpEntityId(config.getEntityId());
            properties.setIdpSsoUrl(config.getSsoUrl());
            properties.setIdpSloUrl(config.getSloUrl());
            properties.setIdpCertificates(pems);
            properties.setPreset(config.getPreset());
            parsed.put("applied", true);
            parsed.put("applyNote", "In-memory only; persist entityId/"
                    + "URLs/certs via env/secret:// for restart durability");
        }
        return parsed;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> imported(String tenant) {
        var config = configs.findByTenantId(
                AppAccessService.tenant(tenant)).orElse(null);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", properties.isEnabled());
        out.put("preset", properties.getPreset());
        out.put("jitEnabled", properties.isJitEnabled());
        out.put("requireEncryptedAssertion",
                properties.isRequireEncryptedAssertion());
        out.put("allowedNameIdFormats",
                properties.effectiveAllowedNameIdFormats());
        out.put("configuredCertCount",
                properties.allIdpCertificates().size());
        if (config != null) {
            out.put("importedEntityId", config.getEntityId());
            out.put("importedSsoUrl", config.getSsoUrl());
            out.put("importedSloUrl", config.getSloUrl());
            out.put("certFingerprints", config.getCertFingerprints());
            out.put("validUntil", config.getValidUntil() == null ? null
                    : config.getValidUntil().toString());
        }
        return out;
    }
}
