package com.example.spike.identity.saml;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * HTTP Redirect binding: DEFLATE+Base64 message in the query string, with
 * the optional query-string signature
 * ({@code SAMLRequest=..&RelayState=..&SigAlg=..}, values URL-encoded
 * exactly as sent) for outbound signing and inbound verification.
 */
@Component
public class SamlRedirectBinding {

    private final SamlProperties properties;
    private final SamlCredentialLoader credentialLoader;

    public SamlRedirectBinding(SamlProperties properties,
                               SamlCredentialLoader credentialLoader) {
        this.properties = properties;
        this.credentialLoader = credentialLoader;
    }

    /**
     * Builds the redirect URL carrying {@code messageXml} as SAMLRequest
     * (or SAMLResponse when {@code response} is true), signed when
     * sign-requests is on and an SP private key is configured.
     */
    public String buildRedirectUrl(String endpoint, String messageXml,
                                   String relayState, boolean response) {
        String param = response ? SamlConstants.PARAM_SAML_RESPONSE
                : SamlConstants.PARAM_SAML_REQUEST;
        StringBuilder query = new StringBuilder();
        query.append(param).append('=')
                .append(encode(SamlXml.deflateBase64(messageXml)));
        if (relayState != null && !relayState.isBlank()) {
            query.append('&').append(SamlConstants.PARAM_RELAY_STATE)
                    .append('=').append(encode(relayState));
        }
        PrivateKey signingKey = properties.isSignRequests()
                ? credentialLoader.loadSpPrivateKey(properties) : null;
        if (signingKey != null) {
            String sigAlg = "EC".equals(signingKey.getAlgorithm())
                    ? SamlConstants.SIG_ECDSA_SHA256
                    : SamlConstants.SIG_RSA_SHA256;
            query.append('&').append(SamlConstants.PARAM_SIG_ALG)
                    .append('=').append(encode(sigAlg));
            String signature = sign(query.toString(), signingKey, sigAlg);
            query.append('&').append(SamlConstants.PARAM_SIGNATURE)
                    .append('=').append(encode(signature));
        }
        return endpoint + (endpoint.contains("?") ? "&" : "?") + query;
    }

    /**
     * Verifies an inbound Redirect-binding query signature against the
     * configured IdP certificates, using the raw (still URL-encoded)
     * parameter values exactly as received.
     *
     * @return true when a signature was present and valid, false when the
     *         message was unsigned
     * @throws SamlException when a signature is present but invalid or
     *         uses a disallowed algorithm
     */
    public boolean verifyQuerySignature(String rawQueryString) {
        Map<String, String> raw = parseRawQuery(rawQueryString);
        String signatureValue = raw.get(SamlConstants.PARAM_SIGNATURE);
        String sigAlgValue = raw.get(SamlConstants.PARAM_SIG_ALG);
        if (signatureValue == null && sigAlgValue == null) {
            return false;
        }
        if (signatureValue == null || sigAlgValue == null) {
            throw invalid("Redirect-binding signature is incomplete");
        }
        String messageParam = raw.containsKey(SamlConstants.PARAM_SAML_REQUEST)
                ? SamlConstants.PARAM_SAML_REQUEST
                : SamlConstants.PARAM_SAML_RESPONSE;
        if (!raw.containsKey(messageParam)) {
            throw invalid("Redirect-binding message parameter missing");
        }
        String sigAlg = URLDecoder.decode(sigAlgValue, StandardCharsets.UTF_8);
        String jcaAlgorithm = jcaAlgorithm(sigAlg);
        if (jcaAlgorithm == null) {
            throw invalid("Disallowed SigAlg: " + sigAlg);
        }
        StringBuilder signed = new StringBuilder();
        signed.append(messageParam).append('=').append(raw.get(messageParam));
        if (raw.containsKey(SamlConstants.PARAM_RELAY_STATE)) {
            signed.append('&').append(SamlConstants.PARAM_RELAY_STATE)
                    .append('=').append(raw.get(SamlConstants.PARAM_RELAY_STATE));
        }
        signed.append('&').append(SamlConstants.PARAM_SIG_ALG)
                .append('=').append(sigAlgValue);
        byte[] signatureBytes = SamlXml.decodeBase64(
                URLDecoder.decode(signatureValue, StandardCharsets.UTF_8),
                properties.getMaxResponseBytes());
        for (X509Certificate cert
                : credentialLoader.loadIdpCertificates(properties)) {
            try {
                Signature verifier = Signature.getInstance(jcaAlgorithm);
                verifier.initVerify(cert.getPublicKey());
                verifier.update(signed.toString()
                        .getBytes(StandardCharsets.UTF_8));
                if (verifier.verify(signatureBytes)) {
                    return true;
                }
            } catch (Exception ignored) {
                // try the next configured cert (rotation)
            }
        }
        throw invalid("Redirect-binding signature does not validate "
                + "against the configured IdP certificate");
    }

    static Map<String, String> parseRawQuery(String rawQueryString) {
        Map<String, String> params = new LinkedHashMap<>();
        if (rawQueryString == null || rawQueryString.isBlank()) {
            return params;
        }
        for (String pair : rawQueryString.split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0) {
                params.put(pair.substring(0, equals),
                        pair.substring(equals + 1));
            }
        }
        return params;
    }

    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private String sign(String content, PrivateKey key, String sigAlg) {
        try {
            Signature signer = Signature.getInstance(jcaAlgorithm(sigAlg));
            signer.initSign(key);
            signer.update(content.getBytes(StandardCharsets.UTF_8));
            return java.util.Base64.getEncoder().encodeToString(signer.sign());
        } catch (Exception e) {
            throw new SamlException(SamlConstants.ERR_SIGNATURE_INVALID, 500,
                    "Cannot sign SAML redirect-binding message", e);
        }
    }

    private String jcaAlgorithm(String sigAlg) {
        return switch (sigAlg) {
            case SamlConstants.SIG_RSA_SHA256 -> "SHA256withRSA";
            case SamlConstants.SIG_RSA_SHA384 -> "SHA384withRSA";
            case SamlConstants.SIG_RSA_SHA512 -> "SHA512withRSA";
            case SamlConstants.SIG_ECDSA_SHA256 -> "SHA256withECDSA";
            default -> null;
        };
    }

    private SamlException invalid(String message) {
        return new SamlException(
                SamlConstants.ERR_SIGNATURE_INVALID, 401, message);
    }

    /** Configured IdP certs, exposed for logout signature checks. */
    List<X509Certificate> idpCertificates() {
        return credentialLoader.loadIdpCertificates(properties);
    }
}
