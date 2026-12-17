package com.example.spike.identity.saml;

import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * SP metadata (EntityDescriptor) for the IdP administrator: entity ID,
 * ACS (POST binding), SLO (Redirect + POST bindings), NameID format,
 * WantAssertionsSigned, and the SP signing/encryption certificate when
 * configured. Signed enveloped when an SP private key is configured.
 */
@Component
public class SamlMetadataService {

    private final SamlProperties properties;
    private final SamlCredentialLoader credentialLoader;
    private final SamlXmlSignature xmlSignature;
    private final Clock clock;

    @Autowired
    public SamlMetadataService(SamlProperties properties,
                               SamlCredentialLoader credentialLoader,
                               SamlXmlSignature xmlSignature) {
        this(properties, credentialLoader, xmlSignature, Clock.systemUTC());
    }

    public SamlMetadataService(SamlProperties properties,
                               SamlCredentialLoader credentialLoader,
                               SamlXmlSignature xmlSignature, Clock clock) {
        this.properties = properties;
        this.credentialLoader = credentialLoader;
        this.xmlSignature = xmlSignature;
        this.clock = clock;
    }

    public String metadataXml() {
        X509Certificate spCertificate =
                credentialLoader.loadSpCertificate(properties);
        StringBuilder xml = new StringBuilder();
        xml.append("<md:EntityDescriptor")
                .append(" xmlns:md=\"").append(SamlConstants.NS_METADATA)
                .append("\" xmlns:ds=\"").append(SamlConstants.NS_DS)
                .append("\" ID=\"").append(SamlXml.newId()).append("\"")
                .append(" entityID=\"")
                .append(SamlXml.escape(trim(properties.getSpEntityId())))
                .append("\" validUntil=\"")
                .append(SamlXml.instant(clock.instant().plus(Duration.ofDays(7))))
                .append("\" cacheDuration=\"PT24H\">")
                .append("<md:SPSSODescriptor")
                .append(" AuthnRequestsSigned=\"")
                .append(properties.isSignRequests()).append("\"")
                .append(" WantAssertionsSigned=\"true\"")
                .append(" protocolSupportEnumeration=\"")
                .append(SamlConstants.NS_PROTOCOL).append("\">");
        if (spCertificate != null) {
            String certBase64 = Base64.getMimeEncoder(64,
                    "\n".getBytes(StandardCharsets.UTF_8))
                    .encodeToString(encoded(spCertificate));
            for (String use : new String[] {"signing", "encryption"}) {
                xml.append("<md:KeyDescriptor use=\"").append(use).append("\">")
                        .append("<ds:KeyInfo><ds:X509Data><ds:X509Certificate>")
                        .append(certBase64)
                        .append("</ds:X509Certificate></ds:X509Data></ds:KeyInfo>")
                        .append("</md:KeyDescriptor>");
            }
        }
        String sloUrl = properties.effectiveSloUrl();
        if (sloUrl != null) {
            xml.append("<md:SingleLogoutService Binding=\"")
                    .append(SamlConstants.BINDING_HTTP_REDIRECT)
                    .append("\" Location=\"").append(SamlXml.escape(sloUrl))
                    .append("\"/>")
                    .append("<md:SingleLogoutService Binding=\"")
                    .append(SamlConstants.BINDING_HTTP_POST)
                    .append("\" Location=\"").append(SamlXml.escape(sloUrl))
                    .append("\"/>");
        }
        xml.append("<md:NameIDFormat>")
                .append(SamlXml.escape(nameIdFormat()))
                .append("</md:NameIDFormat>")
                .append("<md:AssertionConsumerService Binding=\"")
                .append(SamlConstants.BINDING_HTTP_POST)
                .append("\" Location=\"")
                .append(SamlXml.escape(trim(properties.getAcsUrl())))
                .append("\" index=\"0\" isDefault=\"true\"/>")
                .append("</md:SPSSODescriptor></md:EntityDescriptor>");

        PrivateKey privateKey = credentialLoader.loadSpPrivateKey(properties);
        if (privateKey == null) {
            return xml.toString();
        }
        Document document = SamlXml.parse(
                xml.toString().getBytes(StandardCharsets.UTF_8));
        Element root = document.getDocumentElement();
        xmlSignature.signEnveloped(document, root, privateKey, spCertificate);
        return SamlXml.serialize(document);
    }

    private byte[] encoded(X509Certificate certificate) {
        try {
            return certificate.getEncoded();
        } catch (Exception e) {
            throw new SamlException(SamlConstants.ERR_NOT_CONFIGURED, 503,
                    "Cannot encode SP certificate for metadata", e);
        }
    }

    private String nameIdFormat() {
        String format = trim(properties.getNameIdFormat());
        return format == null ? SamlConstants.NAMEID_EMAIL : format;
    }

    private String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
