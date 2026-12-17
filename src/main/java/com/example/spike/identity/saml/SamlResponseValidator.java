package com.example.spike.identity.saml;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Validates an ACS POST SAMLResponse and maps it to a {@link SamlIdentity}.
 * Rejects, in order: malformed/oversized XML (XXE-hardened parse), non-
 * Success status, wrong Destination/Issuer, encrypted or multiple
 * assertions, unsigned assertions (a valid enveloped signature on the
 * Assertion or on the enclosing Response, verified against the configured
 * IdP certificate only, is required), expired/not-yet-valid Conditions,
 * wrong Audience, wrong SubjectConfirmation Recipient/expiry, unknown
 * InResponseTo (when configured), and replayed assertion IDs.
 */
@Component
public class SamlResponseValidator {

    private final SamlProperties properties;
    private final SamlCredentialLoader credentialLoader;
    private final SamlXmlSignature xmlSignature;
    private final SamlAttributeMapper attributeMapper;
    private final SamlReplayCache replayCache;
    private final Clock clock;
    private SamlAssertionDecryptor decryptor;

    @Autowired(required = false)
    void setDecryptor(SamlAssertionDecryptor decryptor) {
        this.decryptor = decryptor;
    }

    @Autowired
    public SamlResponseValidator(SamlProperties properties,
                                 SamlCredentialLoader credentialLoader,
                                 SamlXmlSignature xmlSignature,
                                 SamlAttributeMapper attributeMapper,
                                 SamlReplayCache replayCache) {
        this(properties, credentialLoader, xmlSignature, attributeMapper,
                replayCache, Clock.systemUTC());
    }

    public SamlResponseValidator(SamlProperties properties,
                                 SamlCredentialLoader credentialLoader,
                                 SamlXmlSignature xmlSignature,
                                 SamlAttributeMapper attributeMapper,
                                 SamlReplayCache replayCache,
                                 Clock clock) {
        this.properties = properties;
        this.credentialLoader = credentialLoader;
        this.xmlSignature = xmlSignature;
        this.attributeMapper = attributeMapper;
        this.replayCache = replayCache;
        this.clock = clock;
    }

    /** Validates the Base64 POST-binding SAMLResponse form value. */
    public SamlIdentity validate(String samlResponseBase64) {
        byte[] xml = SamlXml.decodeBase64(samlResponseBase64,
                properties.getMaxResponseBytes());
        // A few IdPs DEFLATE even on POST; accept that only when the plain
        // bytes are not XML at all.
        if (!looksLikeXml(xml)) {
            xml = SamlXml.inflateBase64(samlResponseBase64,
                    properties.getMaxResponseBytes());
        }
        return validateXml(xml);
    }

    public SamlIdentity validateXml(byte[] xml) {
        Instant now = clock.instant();
        Document document = SamlXml.parse(xml);
        Element response = document.getDocumentElement();
        if (!SamlConstants.NS_PROTOCOL.equals(response.getNamespaceURI())
                || !"Response".equals(response.getLocalName())) {
            throw malformed("Root element is not samlp:Response");
        }
        checkStatus(response);
        checkDestination(response);
        checkIssuer(response, "Response");
        String inResponseTo = SamlXml.attr(response, "InResponseTo");
        checkInResponseTo(inResponseTo, now);

        List<Element> encrypted = SamlXml.children(response,
                SamlConstants.NS_ASSERTION, "EncryptedAssertion");
        List<Element> assertions = SamlXml.children(response,
                SamlConstants.NS_ASSERTION, "Assertion");
        Element assertion;
        boolean wasEncrypted = false;
        if (!encrypted.isEmpty()) {
            if (encrypted.size() != 1 || !assertions.isEmpty()) {
                throw malformed("Expected exactly one EncryptedAssertion");
            }
            SamlAssertionDecryptor dec = decryptor != null ? decryptor
                    : new SamlAssertionDecryptor(properties, credentialLoader);
            byte[] plain = dec.decrypt(encrypted.get(0));
            Document inner = SamlXml.parse(plain);
            assertion = inner.getDocumentElement();
            if (!SamlConstants.NS_ASSERTION.equals(
                    assertion.getNamespaceURI())
                    || !"Assertion".equals(assertion.getLocalName())) {
                throw malformed("Decrypted content is not an Assertion");
            }
            wasEncrypted = true;
        } else {
            if (properties.isRequireEncryptedAssertion()) {
                throw new SamlException(
                        SamlConstants.ERR_ENCRYPTED_UNSUPPORTED, 401,
                        "Encrypted SAML assertion is required for this SP");
            }
            if (assertions.size() != 1) {
                throw malformed("Expected exactly one Assertion, got "
                        + assertions.size());
            }
            assertion = assertions.get(0);
        }
        checkIssuer(assertion, "Assertion");

        // Signature: on the Assertion itself, or on the Response covering
        // it. Unsigned (neither) is rejected; an invalid one throws inside.
        var idpCertificates = credentialLoader.loadIdpCertificates(properties);
        boolean assertionSigned = xmlSignature.validateEnveloped(
                assertion, idpCertificates, now);
        boolean responseSigned = xmlSignature.validateEnveloped(
                response, idpCertificates, now);
        // Encrypted assertion: inner signature (sign-then-encrypt) or
        // outer Response signature (encrypt-then-sign) either suffices,
        // both verified against configured IdP certs above.
        if (!assertionSigned && !responseSigned) {
            throw new SamlException(SamlConstants.ERR_UNSIGNED, 401,
                    "SAML assertion/response is unsigned; signed assertions "
                            + "are required");
        }

        Instant validUntil = checkConditions(assertion, now);
        Subject subject = checkSubject(assertion, inResponseTo, now);
        String sessionIndex = sessionIndex(assertion);

        SamlIdentity identity = attributeMapper.map(assertion, subject.nameId(),
                subject.nameIdFormat(), sessionIndex);

        if (!replayCache.consumeAssertion(
                SamlXml.attr(assertion, "ID"), validUntil, now)) {
            throw new SamlException(SamlConstants.ERR_REPLAY, 401,
                    "SAML assertion was already consumed (replay)");
        }
        if (inResponseTo != null) {
            replayCache.consumeIssuedRequest(inResponseTo, now);
        }
        return identity;
    }

    private record Subject(String nameId, String nameIdFormat) {
    }

    private void checkStatus(Element response) {
        Element status = SamlXml.child(response,
                SamlConstants.NS_PROTOCOL, "Status");
        Element statusCode = status == null ? null : SamlXml.child(status,
                SamlConstants.NS_PROTOCOL, "StatusCode");
        String value = SamlXml.attr(statusCode, "Value");
        if (!SamlConstants.STATUS_SUCCESS.equals(value)) {
            Element message = status == null ? null : SamlXml.child(status,
                    SamlConstants.NS_PROTOCOL, "StatusMessage");
            throw new SamlException(SamlConstants.ERR_STATUS_NOT_SUCCESS, 401,
                    "IdP returned non-Success status"
                            + (value == null ? "" : " " + value)
                            + (SamlXml.text(message) == null
                                    ? "" : ": " + SamlXml.text(message)));
        }
    }

    private void checkDestination(Element response) {
        String destination = SamlXml.attr(response, "Destination");
        if (destination != null
                && !destination.equals(trim(properties.getAcsUrl()))) {
            throw new SamlException(SamlConstants.ERR_DESTINATION, 401,
                    "SAML Destination does not match the ACS URL");
        }
    }

    private void checkIssuer(Element element, String what) {
        Element issuer = SamlXml.child(element,
                SamlConstants.NS_ASSERTION, "Issuer");
        String value = SamlXml.text(issuer);
        if (value == null
                || !value.equals(trim(properties.getIdpEntityId()))) {
            throw new SamlException(SamlConstants.ERR_ISSUER_MISMATCH, 401,
                    what + " Issuer does not match the configured IdP "
                            + "entity ID");
        }
    }

    private void checkInResponseTo(String inResponseTo, Instant now) {
        if (inResponseTo == null) {
            if (!properties.isAllowIdpInitiated()) {
                throw new SamlException(SamlConstants.ERR_IN_RESPONSE_TO, 401,
                        "IdP-initiated SSO is disabled for this SP");
            }
            return;
        }
        if (properties.isRequireKnownInResponseTo()
                && !replayCache.wasIssued(inResponseTo, now)) {
            throw new SamlException(SamlConstants.ERR_IN_RESPONSE_TO, 401,
                    "InResponseTo does not name an AuthnRequest issued "
                            + "by this SP");
        }
    }

    /** Conditions window + audience; returns the assertion expiry. */
    private Instant checkConditions(Element assertion, Instant now) {
        Element conditions = SamlXml.child(assertion,
                SamlConstants.NS_ASSERTION, "Conditions");
        if (conditions == null) {
            throw malformed("Assertion has no Conditions");
        }
        Duration skew = Duration.ofSeconds(
                Math.max(0, properties.getClockSkewSeconds()));
        Instant notBefore = SamlXml.parseInstant(
                SamlXml.attr(conditions, "NotBefore"));
        Instant notOnOrAfter = SamlXml.parseInstant(
                SamlXml.attr(conditions, "NotOnOrAfter"));
        if (notBefore != null && now.plus(skew).isBefore(notBefore)) {
            throw new SamlException(SamlConstants.ERR_NOT_YET_VALID, 401,
                    "SAML assertion is not yet valid");
        }
        if (notOnOrAfter != null && !now.minus(skew).isBefore(notOnOrAfter)) {
            throw new SamlException(SamlConstants.ERR_EXPIRED, 401,
                    "SAML assertion Conditions have expired");
        }
        List<Element> restrictions = SamlXml.children(conditions,
                SamlConstants.NS_ASSERTION, "AudienceRestriction");
        if (restrictions.isEmpty()) {
            if (properties.isRequireAudience()) {
                throw new SamlException(SamlConstants.ERR_AUDIENCE, 401,
                        "SAML assertion has no AudienceRestriction");
            }
        } else {
            String expected = properties.effectiveAudience();
            boolean matches = restrictions.stream()
                    .flatMap(r -> SamlXml.children(r,
                            SamlConstants.NS_ASSERTION, "Audience").stream())
                    .anyMatch(a -> expected != null
                            && expected.equals(SamlXml.text(a)));
            if (!matches) {
                throw new SamlException(SamlConstants.ERR_AUDIENCE, 401,
                        "SAML audience does not match this SP");
            }
        }
        return notOnOrAfter;
    }

    private Subject checkSubject(Element assertion, String inResponseTo,
                                 Instant now) {
        Element subject = SamlXml.child(assertion,
                SamlConstants.NS_ASSERTION, "Subject");
        Element nameIdElement = subject == null ? null : SamlXml.child(
                subject, SamlConstants.NS_ASSERTION, "NameID");
        String nameId = SamlXml.text(nameIdElement);
        String nameIdFormat = SamlXml.attr(nameIdElement, "Format");
        if (nameIdFormat != null && !properties
                .effectiveAllowedNameIdFormats().contains(nameIdFormat)) {
            throw new SamlException(SamlConstants.ERR_MALFORMED, 401,
                    "SAML NameID format not allowed: " + nameIdFormat);
        }
        if (SamlConstants.NAMEID_TRANSIENT.equals(nameIdFormat)
                && (properties.getUserAttribute() == null
                        || properties.getUserAttribute().isBlank())) {
            // Transient NameID is per-session random: user identity
            // must come from a mapped attribute, never the NameID.
            throw new SamlException(SamlConstants.ERR_MALFORMED, 401,
                    "Transient NameID requires "
                    + "spike.identity.saml.user-attribute mapping");
        }

        List<Element> confirmations = subject == null ? List.of()
                : SamlXml.children(subject, SamlConstants.NS_ASSERTION,
                        "SubjectConfirmation");
        Element bearer = confirmations.stream()
                .filter(c -> SamlConstants.CONFIRMATION_BEARER.equals(
                        SamlXml.attr(c, "Method")))
                .findFirst().orElse(null);
        if (bearer == null) {
            throw malformed("Assertion has no bearer SubjectConfirmation");
        }
        Element data = SamlXml.child(bearer, SamlConstants.NS_ASSERTION,
                "SubjectConfirmationData");
        if (data == null) {
            if (properties.isRequireRecipient()) {
                throw new SamlException(SamlConstants.ERR_RECIPIENT, 401,
                        "Assertion has no SubjectConfirmationData");
            }
            return new Subject(nameId, nameIdFormat);
        }
        String recipient = SamlXml.attr(data, "Recipient");
        if (recipient == null) {
            if (properties.isRequireRecipient()) {
                throw new SamlException(SamlConstants.ERR_RECIPIENT, 401,
                        "SubjectConfirmationData has no Recipient");
            }
        } else if (!recipient.equals(trim(properties.getAcsUrl()))) {
            throw new SamlException(SamlConstants.ERR_RECIPIENT, 401,
                    "SAML Recipient does not match the ACS URL");
        }
        Duration skew = Duration.ofSeconds(
                Math.max(0, properties.getClockSkewSeconds()));
        Instant notOnOrAfter = SamlXml.parseInstant(
                SamlXml.attr(data, "NotOnOrAfter"));
        if (notOnOrAfter != null && !now.minus(skew).isBefore(notOnOrAfter)) {
            throw new SamlException(SamlConstants.ERR_EXPIRED, 401,
                    "SAML SubjectConfirmationData has expired");
        }
        Instant notBefore = SamlXml.parseInstant(
                SamlXml.attr(data, "NotBefore"));
        if (notBefore != null && now.plus(skew).isBefore(notBefore)) {
            throw new SamlException(SamlConstants.ERR_NOT_YET_VALID, 401,
                    "SAML SubjectConfirmationData is not yet valid");
        }
        String dataInResponseTo = SamlXml.attr(data, "InResponseTo");
        if (dataInResponseTo != null && inResponseTo != null
                && !dataInResponseTo.equals(inResponseTo)) {
            throw new SamlException(SamlConstants.ERR_IN_RESPONSE_TO, 401,
                    "SubjectConfirmationData InResponseTo mismatch");
        }
        return new Subject(nameId, nameIdFormat);
    }

    private String sessionIndex(Element assertion) {
        Element authnStatement = SamlXml.child(assertion,
                SamlConstants.NS_ASSERTION, "AuthnStatement");
        return SamlXml.attr(authnStatement, "SessionIndex");
    }

    private boolean looksLikeXml(byte[] bytes) {
        for (byte b : bytes) {
            if (b == ' ' || b == '\n' || b == '\r' || b == '\t'
                    || (b & 0xFF) == 0xEF || (b & 0xFF) == 0xBB
                    || (b & 0xFF) == 0xBF) {
                continue;
            }
            return b == '<';
        }
        return false;
    }

    private SamlException malformed(String message) {
        return new SamlException(SamlConstants.ERR_MALFORMED, 400, message);
    }

    private String trim(String value) {
        return value == null ? null : value.trim();
    }
}
