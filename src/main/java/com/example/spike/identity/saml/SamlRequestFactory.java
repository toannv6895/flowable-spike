package com.example.spike.identity.saml;

import java.time.Clock;
import java.time.Instant;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Builds outbound SAML protocol messages: AuthnRequest (SP-initiated SSO),
 * LogoutRequest (SP-initiated SLO) and LogoutResponse (answer to an
 * IdP-initiated LogoutRequest). Transport (Redirect binding encoding and
 * optional query signing) is {@link SamlRedirectBinding}.
 */
@Component
public class SamlRequestFactory {

    private final SamlProperties properties;
    private final SamlReplayCache replayCache;
    private final Clock clock;

    @Autowired
    public SamlRequestFactory(SamlProperties properties,
                              SamlReplayCache replayCache) {
        this(properties, replayCache, Clock.systemUTC());
    }

    public SamlRequestFactory(SamlProperties properties,
                              SamlReplayCache replayCache, Clock clock) {
        this.properties = properties;
        this.replayCache = replayCache;
        this.clock = clock;
    }

    /** AuthnRequest XML; the request ID is remembered for InResponseTo. */
    public String authnRequest() {
        String id = SamlXml.newId();
        replayCache.rememberIssuedRequest(id, clock.instant());
        StringBuilder xml = new StringBuilder();
        xml.append("<samlp:AuthnRequest")
                .append(" xmlns:samlp=\"").append(SamlConstants.NS_PROTOCOL)
                .append("\" xmlns:saml=\"").append(SamlConstants.NS_ASSERTION)
                .append("\" ID=\"").append(id).append("\" Version=\"2.0\"")
                .append(" IssueInstant=\"")
                .append(SamlXml.instant(clock.instant())).append("\"")
                .append(" Destination=\"")
                .append(SamlXml.escape(trim(properties.getIdpSsoUrl())))
                .append("\" ProtocolBinding=\"")
                .append(SamlConstants.BINDING_HTTP_POST).append("\"")
                .append(" AssertionConsumerServiceURL=\"")
                .append(SamlXml.escape(trim(properties.getAcsUrl())))
                .append("\">")
                .append("<saml:Issuer>")
                .append(SamlXml.escape(trim(properties.getSpEntityId())))
                .append("</saml:Issuer>")
                .append("<samlp:NameIDPolicy Format=\"")
                .append(SamlXml.escape(nameIdFormat()))
                .append("\" AllowCreate=\"true\"/>");
        String authnContext = trim(properties.getAuthnContextClassRef());
        if (authnContext != null) {
            xml.append("<samlp:RequestedAuthnContext Comparison=\"minimum\">")
                    .append("<saml:AuthnContextClassRef>")
                    .append(SamlXml.escape(authnContext))
                    .append("</saml:AuthnContextClassRef>")
                    .append("</samlp:RequestedAuthnContext>");
        }
        xml.append("</samlp:AuthnRequest>");
        return xml.toString();
    }

    /** LogoutRequest XML for SP-initiated Single Logout. */
    public String logoutRequest(String nameId, String nameIdFormat,
                                String sessionIndex) {
        StringBuilder xml = new StringBuilder();
        xml.append("<samlp:LogoutRequest")
                .append(" xmlns:samlp=\"").append(SamlConstants.NS_PROTOCOL)
                .append("\" xmlns:saml=\"").append(SamlConstants.NS_ASSERTION)
                .append("\" ID=\"").append(SamlXml.newId())
                .append("\" Version=\"2.0\" IssueInstant=\"")
                .append(SamlXml.instant(clock.instant())).append("\"")
                .append(" Destination=\"")
                .append(SamlXml.escape(trim(properties.getIdpSloUrl())))
                .append("\">")
                .append("<saml:Issuer>")
                .append(SamlXml.escape(trim(properties.getSpEntityId())))
                .append("</saml:Issuer>")
                .append("<saml:NameID");
        if (nameIdFormat != null && !nameIdFormat.isBlank()) {
            xml.append(" Format=\"").append(SamlXml.escape(nameIdFormat))
                    .append("\"");
        }
        xml.append(">").append(SamlXml.escape(nameId)).append("</saml:NameID>");
        if (sessionIndex != null && !sessionIndex.isBlank()) {
            xml.append("<samlp:SessionIndex>")
                    .append(SamlXml.escape(sessionIndex))
                    .append("</samlp:SessionIndex>");
        }
        xml.append("</samlp:LogoutRequest>");
        return xml.toString();
    }

    /** LogoutResponse XML answering an IdP-initiated LogoutRequest. */
    public String logoutResponse(String inResponseTo) {
        StringBuilder xml = new StringBuilder();
        xml.append("<samlp:LogoutResponse")
                .append(" xmlns:samlp=\"").append(SamlConstants.NS_PROTOCOL)
                .append("\" xmlns:saml=\"").append(SamlConstants.NS_ASSERTION)
                .append("\" ID=\"").append(SamlXml.newId())
                .append("\" Version=\"2.0\" IssueInstant=\"")
                .append(SamlXml.instant(clock.instant())).append("\"");
        if (inResponseTo != null && !inResponseTo.isBlank()) {
            xml.append(" InResponseTo=\"")
                    .append(SamlXml.escape(inResponseTo)).append("\"");
        }
        String destination = trim(properties.getIdpSloUrl());
        if (destination != null) {
            xml.append(" Destination=\"").append(SamlXml.escape(destination))
                    .append("\"");
        }
        xml.append("><saml:Issuer>")
                .append(SamlXml.escape(trim(properties.getSpEntityId())))
                .append("</saml:Issuer>")
                .append("<samlp:Status><samlp:StatusCode Value=\"")
                .append(SamlConstants.STATUS_SUCCESS)
                .append("\"/></samlp:Status></samlp:LogoutResponse>");
        return xml.toString();
    }

    private String nameIdFormat() {
        String format = trim(properties.getNameIdFormat());
        return format == null ? SamlConstants.NAMEID_EMAIL : format;
    }

    private String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
