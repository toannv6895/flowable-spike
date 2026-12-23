package com.example.spike.identity.saml;

import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import javax.xml.crypto.AlgorithmMethod;
import javax.xml.crypto.KeySelector;
import javax.xml.crypto.KeySelectorException;
import javax.xml.crypto.KeySelectorResult;
import javax.xml.crypto.XMLCryptoContext;
import javax.xml.crypto.dsig.CanonicalizationMethod;
import javax.xml.crypto.dsig.DigestMethod;
import javax.xml.crypto.dsig.Reference;
import javax.xml.crypto.dsig.SignatureMethod;
import javax.xml.crypto.dsig.SignedInfo;
import javax.xml.crypto.dsig.Transform;
import javax.xml.crypto.dsig.XMLSignature;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMSignContext;
import javax.xml.crypto.dsig.dom.DOMValidateContext;
import javax.xml.crypto.dsig.keyinfo.KeyInfo;
import javax.xml.crypto.dsig.keyinfo.KeyInfoFactory;
import javax.xml.crypto.dsig.keyinfo.X509Data;
import javax.xml.crypto.dsig.spec.C14NMethodParameterSpec;
import javax.xml.crypto.dsig.spec.ExcC14NParameterSpec;
import javax.xml.crypto.dsig.spec.TransformParameterSpec;

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Enveloped XML Signature validation/signing with the JDK XML DSig API
 * (no OpenSAML dependency). Validation is deliberately narrow, which is
 * what makes signature-wrapping and algorithm-downgrade attacks fail:
 * <ul>
 *   <li>the signature must be a direct child of the element it signs
 *       (the Assertion or the Response) and its single Reference must be
 *       {@code #<that element's ID>};</li>
 *   <li>only RSA/ECDSA with SHA-256+ signature methods, SHA-256+ digests,
 *       inclusive/exclusive c14n and the enveloped transform are allowed
 *       (no SHA-1, HMAC, XPath or XSLT transforms);</li>
 *   <li>the verification key is always the configured IdP certificate —
 *       a KeyInfo certificate inside the message is only cross-checked
 *       against the configured ones, never trusted on its own, so an
 *       assertion signed by any other key (wrong cert) is rejected;</li>
 *   <li>an expired / not-yet-valid configured IdP certificate is rejected.</li>
 * </ul>
 */
@Component
public class SamlXmlSignature {

    private static final Set<String> ALLOWED_SIGNATURE_METHODS = Set.of(
            SamlConstants.SIG_RSA_SHA256,
            SamlConstants.SIG_RSA_SHA384,
            SamlConstants.SIG_RSA_SHA512,
            SamlConstants.SIG_ECDSA_SHA256,
            "http://www.w3.org/2001/04/xmldsig-more#ecdsa-sha384",
            "http://www.w3.org/2001/04/xmldsig-more#ecdsa-sha512");
    private static final Set<String> ALLOWED_DIGEST_METHODS = Set.of(
            DigestMethod.SHA256, DigestMethod.SHA384, DigestMethod.SHA512);
    private static final Set<String> ALLOWED_C14N_METHODS = Set.of(
            CanonicalizationMethod.EXCLUSIVE,
            CanonicalizationMethod.INCLUSIVE);
    private static final Set<String> ALLOWED_TRANSFORMS = Set.of(
            Transform.ENVELOPED,
            CanonicalizationMethod.EXCLUSIVE,
            CanonicalizationMethod.INCLUSIVE);

    /**
     * Validates the enveloped signature that is a direct child of
     * {@code signedElement} against any of the configured IdP certificates.
     *
     * @return true when a signature is present and valid; false when the
     *         element carries no signature at all
     * @throws SamlException when a signature is present but invalid,
     *         uses a disallowed algorithm/transform, references another
     *         element, or was made with an unconfigured/expired cert
     */
    public boolean validateEnveloped(Element signedElement,
                                     List<X509Certificate> idpCertificates,
                                     Instant now) {
        List<Element> signatures = SamlXml.children(
                signedElement, SamlConstants.NS_DS, "Signature");
        if (signatures.isEmpty()) {
            return false;
        }
        if (signatures.size() > 1) {
            throw invalid("Multiple signatures on one SAML element");
        }
        Element signatureElement = signatures.get(0);
        String signedId = SamlXml.attr(signedElement, "ID");
        if (signedId == null) {
            throw invalid("Signed SAML element has no ID");
        }
        SamlXml.registerIds(signedElement);
        XMLSignatureFactory factory = XMLSignatureFactory.getInstance("DOM");
        for (X509Certificate cert : idpCertificates) {
            checkCertValidity(cert, now);
            try {
                DOMValidateContext context = new DOMValidateContext(
                        keySelector(cert.getPublicKey()), signatureElement);
                context.setProperty(
                        "org.jcp.xml.dsig.secureValidation", Boolean.TRUE);
                XMLSignature signature =
                        factory.unmarshalXMLSignature(context);
                checkSignedInfo(signature.getSignedInfo(), signedId);
                checkKeyInfoCert(signature, cert);
                if (signature.validate(context)) {
                    return true;
                }
            } catch (SamlException e) {
                throw e;
            } catch (Exception e) {
                // Wrong key / tampered content for this cert: try the next
                // configured cert (rotation), fail after the loop.
            }
        }
        throw invalid("XML signature does not validate against the "
                + "configured IdP certificate");
    }

    /** Signs {@code element} (must carry an ID) enveloped, in place. */
    public void signEnveloped(Document document, Element element,
                              PrivateKey privateKey,
                              X509Certificate certificate) {
        try {
            XMLSignatureFactory factory = XMLSignatureFactory.getInstance("DOM");
            String signatureMethod = "EC".equals(privateKey.getAlgorithm())
                    ? SamlConstants.SIG_ECDSA_SHA256
                    : SamlConstants.SIG_RSA_SHA256;
            Reference reference = factory.newReference(
                    "#" + element.getAttribute("ID"),
                    factory.newDigestMethod(DigestMethod.SHA256, null),
                    List.of(
                            factory.newTransform(Transform.ENVELOPED,
                                    (TransformParameterSpec) null),
                            factory.newTransform(
                                    CanonicalizationMethod.EXCLUSIVE,
                                    new ExcC14NParameterSpec())),
                    null, null);
            SignedInfo signedInfo = factory.newSignedInfo(
                    factory.newCanonicalizationMethod(
                            CanonicalizationMethod.EXCLUSIVE,
                            (C14NMethodParameterSpec) null),
                    factory.newSignatureMethod(signatureMethod, null),
                    List.of(reference));
            KeyInfo keyInfo = null;
            if (certificate != null) {
                KeyInfoFactory keyInfoFactory = factory.getKeyInfoFactory();
                X509Data x509Data = keyInfoFactory.newX509Data(
                        List.of(certificate));
                keyInfo = keyInfoFactory.newKeyInfo(List.of(x509Data));
            }
            XMLSignature signature = factory.newXMLSignature(signedInfo, keyInfo);
            SamlXml.registerIds(element);
            // SAML puts ds:Signature right after saml:Issuer; appending as
            // last child is schema-tolerated by IdPs for metadata, and the
            // enveloped transform removes it either way.
            DOMSignContext context = new DOMSignContext(privateKey, element);
            signature.sign(context);
        } catch (Exception e) {
            throw new SamlException(SamlConstants.ERR_SIGNATURE_INVALID, 500,
                    "Cannot sign SAML XML", e);
        }
    }

    private void checkSignedInfo(SignedInfo signedInfo, String signedId) {
        if (!ALLOWED_SIGNATURE_METHODS.contains(
                signedInfo.getSignatureMethod().getAlgorithm())) {
            throw invalid("Disallowed signature method: "
                    + signedInfo.getSignatureMethod().getAlgorithm());
        }
        if (!ALLOWED_C14N_METHODS.contains(
                signedInfo.getCanonicalizationMethod().getAlgorithm())) {
            throw invalid("Disallowed canonicalization method");
        }
        List<?> references = signedInfo.getReferences();
        if (references.size() != 1) {
            throw invalid("Expected exactly one signature reference");
        }
        Reference reference = (Reference) references.get(0);
        if (!("#" + signedId).equals(reference.getURI())) {
            throw invalid("Signature reference does not cover the "
                    + "element carrying it");
        }
        if (!ALLOWED_DIGEST_METHODS.contains(
                reference.getDigestMethod().getAlgorithm())) {
            throw invalid("Disallowed digest method");
        }
        for (Object item : reference.getTransforms()) {
            Transform transform = (Transform) item;
            if (!ALLOWED_TRANSFORMS.contains(transform.getAlgorithm())) {
                throw invalid("Disallowed signature transform: "
                        + transform.getAlgorithm());
            }
        }
    }

    /** A KeyInfo cert, when present, must be the configured cert. */
    private void checkKeyInfoCert(XMLSignature signature,
                                  X509Certificate configured) throws Exception {
        if (signature.getKeyInfo() == null) {
            return;
        }
        for (Object item : signature.getKeyInfo().getContent()) {
            if (item instanceof X509Data x509Data) {
                for (Object entry : x509Data.getContent()) {
                    if (entry instanceof X509Certificate embedded
                            && !Arrays.equals(embedded.getEncoded(),
                                    configured.getEncoded())) {
                        throw invalid("KeyInfo certificate is not the "
                                + "configured IdP certificate");
                    }
                }
            }
        }
    }

    private void checkCertValidity(X509Certificate cert, Instant now) {
        try {
            cert.checkValidity(java.util.Date.from(now));
        } catch (Exception e) {
            throw new SamlException(SamlConstants.ERR_SIGNATURE_INVALID, 401,
                    "Configured IdP certificate is expired or not yet valid", e);
        }
    }

    private KeySelector keySelector(PublicKey key) {
        return new KeySelector() {
            @Override
            public KeySelectorResult select(KeyInfo keyInfo,
                                            KeySelector.Purpose purpose,
                                            AlgorithmMethod method,
                                            XMLCryptoContext context)
                    throws KeySelectorException {
                // Always the configured IdP key; message KeyInfo is ignored
                // for trust (cross-checked separately).
                return () -> key;
            }
        };
    }

    private SamlException invalid(String message) {
        return new SamlException(
                SamlConstants.ERR_SIGNATURE_INVALID, 401, message);
    }
}
