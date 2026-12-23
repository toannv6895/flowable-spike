package com.example.spike.identity.saml;

import java.time.Clock;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Parses inbound Single Logout messages (IdP-initiated LogoutRequest,
 * LogoutResponse answering our SP-initiated request) from either binding.
 * Best-effort by design: the local session cookie is always cleared by the
 * controller; signature/issuer problems are reported here so the
 * controller can still finish logout locally without trusting the message
 * for anything beyond ending the session it names.
 */
@Component
public class SamlLogoutParser {

    private final SamlProperties properties;
    private final SamlCredentialLoader credentialLoader;
    private final SamlXmlSignature xmlSignature;
    private final Clock clock;

    @Autowired
    public SamlLogoutParser(SamlProperties properties,
                            SamlCredentialLoader credentialLoader,
                            SamlXmlSignature xmlSignature) {
        this(properties, credentialLoader, xmlSignature, Clock.systemUTC());
    }

    public SamlLogoutParser(SamlProperties properties,
                            SamlCredentialLoader credentialLoader,
                            SamlXmlSignature xmlSignature, Clock clock) {
        this.properties = properties;
        this.credentialLoader = credentialLoader;
        this.xmlSignature = xmlSignature;
        this.clock = clock;
    }

    public record LogoutRequest(String id, String nameId,
                                List<String> sessionIndexes,
                                boolean signatureValid) {
    }

    public record LogoutResponse(String id, String inResponseTo,
                                 boolean success, boolean signatureValid) {
    }

    /**
     * @param xml          decoded message bytes
     * @param querySigned  Redirect-binding query signature already verified
     *                     by {@link SamlRedirectBinding} (false = unsigned)
     */
    public LogoutRequest parseRequest(byte[] xml, boolean querySigned) {
        Element root = root(xml, "LogoutRequest");
        checkIssuer(root);
        boolean envelopedSigned = xmlSignature.validateEnveloped(root,
                credentialLoader.loadIdpCertificates(properties),
                clock.instant());
        boolean signed = querySigned || envelopedSigned;
        if (!signed && properties.isRequireSignedLogoutRequests()) {
            throw new SamlException(SamlConstants.ERR_UNSIGNED, 401,
                    "Unsigned LogoutRequest rejected "
                            + "(require-signed-logout-requests=true)");
        }
        Element nameId = SamlXml.child(root,
                SamlConstants.NS_ASSERTION, "NameID");
        List<String> sessionIndexes = SamlXml.children(root,
                        SamlConstants.NS_PROTOCOL, "SessionIndex").stream()
                .map(SamlXml::text).filter(v -> v != null).toList();
        return new LogoutRequest(SamlXml.attr(root, "ID"),
                SamlXml.text(nameId), sessionIndexes, signed);
    }

    public LogoutResponse parseResponse(byte[] xml, boolean querySigned) {
        Element root = root(xml, "LogoutResponse");
        checkIssuer(root);
        boolean envelopedSigned = xmlSignature.validateEnveloped(root,
                credentialLoader.loadIdpCertificates(properties),
                clock.instant());
        Element status = SamlXml.child(root,
                SamlConstants.NS_PROTOCOL, "Status");
        Element statusCode = status == null ? null : SamlXml.child(status,
                SamlConstants.NS_PROTOCOL, "StatusCode");
        boolean success = SamlConstants.STATUS_SUCCESS.equals(
                SamlXml.attr(statusCode, "Value"));
        return new LogoutResponse(SamlXml.attr(root, "ID"),
                SamlXml.attr(root, "InResponseTo"), success,
                querySigned || envelopedSigned);
    }

    private Element root(byte[] xml, String localName) {
        Document document = SamlXml.parse(xml);
        Element root = document.getDocumentElement();
        if (!SamlConstants.NS_PROTOCOL.equals(root.getNamespaceURI())
                || !localName.equals(root.getLocalName())) {
            throw new SamlException(SamlConstants.ERR_MALFORMED, 400,
                    "Root element is not samlp:" + localName);
        }
        return root;
    }

    private void checkIssuer(Element root) {
        Element issuer = SamlXml.child(root,
                SamlConstants.NS_ASSERTION, "Issuer");
        String value = SamlXml.text(issuer);
        if (value == null || !value.equals(trim(properties.getIdpEntityId()))) {
            throw new SamlException(SamlConstants.ERR_ISSUER_MISMATCH, 401,
                    "Logout message Issuer does not match the configured "
                            + "IdP entity ID");
        }
    }

    private String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
