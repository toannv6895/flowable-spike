package com.example.spike.identity.saml;

import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.spec.MGF1ParameterSpec;
import java.util.Base64;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;
import org.w3c.dom.Element;

/**
 * XML Encryption decryption for SAML EncryptedAssertion (Batch4),
 * JDK JCE only — no OpenSAML. Supports AES-GCM (128/192/256) and
 * AES-CBC data encryption with RSA-OAEP (SHA-1/256 digest) or
 * RSA PKCS#1 v1.5 key transport, using the SP private key
 * ({@code spike.identity.saml.sp-private-key}, secret:// or file).
 * The decrypted assertion still goes through full signature /
 * Conditions / audience validation in the validator.
 */
@Component
public class SamlAssertionDecryptor {
    public static final String NS_XENC =
            "http://www.w3.org/2001/04/xmlenc#";
    public static final String NS_XENC11 =
            "http://www.w3.org/2009/xmlenc11#";

    private final SamlProperties properties;
    private final SamlCredentialLoader credentialLoader;

    public SamlAssertionDecryptor(SamlProperties properties,
            SamlCredentialLoader credentialLoader) {
        this.properties = properties;
        this.credentialLoader = credentialLoader;
    }

    /** Decrypts an EncryptedAssertion element to Assertion XML bytes. */
    public byte[] decrypt(Element encryptedAssertion) {
        PrivateKey key = credentialLoader.loadSpPrivateKey(properties);
        if (key == null) {
            throw new SamlException(SamlConstants.ERR_NOT_CONFIGURED, 503,
                    "Encrypted SAML assertion received but "
                    + "spike.identity.saml.sp-private-key is not configured");
        }
        Element data = SamlXml.descendants(encryptedAssertion, NS_XENC,
                "EncryptedData").stream().findFirst().orElse(null);
        if (data == null) {
            throw new SamlException(SamlConstants.ERR_MALFORMED, 400,
                    "EncryptedAssertion has no xenc:EncryptedData");
        }
        String dataAlg = encryptionMethod(data);
        Element encryptedKey = SamlXml.descendants(data, NS_XENC,
                "EncryptedKey").stream().findFirst().orElse(null);
        if (encryptedKey == null) {
            throw new SamlException(SamlConstants.ERR_MALFORMED, 400,
                    "EncryptedData has no xenc:EncryptedKey");
        }
        byte[] wrappedKey = cipherValue(encryptedKey);
        byte[] contentKey = unwrapKey(encryptedKey, wrappedKey, key);
        byte[] cipherBytes = cipherValue(data);
        return decryptContent(dataAlg, contentKey, cipherBytes);
    }

    private String encryptionMethod(Element parent) {
        Element method = SamlXml.child(parent, NS_XENC, "EncryptionMethod");
        String alg = SamlXml.attr(method, "Algorithm");
        if (alg == null) {
            throw new SamlException(SamlConstants.ERR_MALFORMED, 400,
                    "Missing EncryptionMethod Algorithm");
        }
        return alg;
    }

    private byte[] cipherValue(Element parent) {
        Element cipherData = SamlXml.child(parent, NS_XENC, "CipherData");
        Element value = cipherData == null ? null
                : SamlXml.child(cipherData, NS_XENC, "CipherValue");
        String text = SamlXml.text(value);
        if (text == null) {
            throw new SamlException(SamlConstants.ERR_MALFORMED, 400,
                    "Missing CipherValue");
        }
        return Base64.getMimeDecoder().decode(
                text.replaceAll("\\s", ""));
    }

    private byte[] unwrapKey(Element encryptedKey, byte[] wrapped,
            PrivateKey key) {
        String alg = encryptionMethod(encryptedKey);
        try {
            Cipher cipher;
            if (alg.endsWith("#rsa-oaep-mgf1p")
                    || alg.endsWith("#rsa-oaep")) {
                String digest = digestAlgorithm(encryptedKey);
                cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
                var mgf = "SHA-256".equals(digest)
                        ? MGF1ParameterSpec.SHA256 : MGF1ParameterSpec.SHA1;
                cipher.init(Cipher.DECRYPT_MODE, key,
                        new OAEPParameterSpec(digest, "MGF1", mgf,
                                PSource.PSpecified.DEFAULT));
            } else if (alg.endsWith("#rsa-1_5")) {
                cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
                cipher.init(Cipher.DECRYPT_MODE, key);
            } else {
                throw new SamlException(
                        SamlConstants.ERR_ENCRYPTED_UNSUPPORTED, 400,
                        "Unsupported SAML key transport: " + alg);
            }
            return cipher.doFinal(wrapped);
        } catch (SamlException e) {
            throw e;
        } catch (Exception e) {
            throw new SamlException(SamlConstants.ERR_MALFORMED, 401,
                    "Cannot decrypt SAML assertion key: "
                    + e.getClass().getSimpleName());
        }
    }

    private String digestAlgorithm(Element encryptedKey) {
        Element method = SamlXml.child(encryptedKey, NS_XENC,
                "EncryptionMethod");
        if (method != null) {
            for (String ns : List.of(
                    "http://www.w3.org/2000/09/xmldsig#",
                    "http://www.w3.org/2001/04/xmlenc#")) {
                Element digest = SamlXml.child(method, ns, "DigestMethod");
                String alg = SamlXml.attr(digest, "Algorithm");
                if (alg != null) {
                    return alg.contains("sha256") ? "SHA-256" : "SHA-1";
                }
            }
        }
        return "SHA-1";
    }

    private byte[] decryptContent(String alg, byte[] contentKey,
            byte[] cipherBytes) {
        try {
            SecretKeySpec keySpec = new SecretKeySpec(contentKey, "AES");
            if (alg.contains("aes") && alg.endsWith("-gcm")) {
                // XML Enc GCM: 12-byte IV prepended to ciphertext.
                byte[] iv = java.util.Arrays.copyOfRange(cipherBytes, 0, 12);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, keySpec,
                        new GCMParameterSpec(128, iv));
                return cipher.doFinal(cipherBytes, 12,
                        cipherBytes.length - 12);
            }
            if (alg.contains("aes") && alg.endsWith("-cbc")) {
                byte[] iv = java.util.Arrays.copyOfRange(cipherBytes, 0, 16);
                Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, keySpec,
                        new IvParameterSpec(iv));
                byte[] plain = cipher.doFinal(cipherBytes, 16,
                        cipherBytes.length - 16);
                // XML Enc CBC padding: last byte = padding length.
                int pad = plain[plain.length - 1] & 0xFF;
                if (pad < 1 || pad > 16 || pad > plain.length) {
                    throw new SamlException(SamlConstants.ERR_MALFORMED,
                            401, "Invalid XML Encryption CBC padding");
                }
                return java.util.Arrays.copyOfRange(plain, 0,
                        plain.length - pad);
            }
            throw new SamlException(SamlConstants.ERR_ENCRYPTED_UNSUPPORTED,
                    400, "Unsupported SAML assertion encryption: " + alg);
        } catch (SamlException e) {
            throw e;
        } catch (Exception e) {
            throw new SamlException(SamlConstants.ERR_MALFORMED, 401,
                    "Cannot decrypt SAML assertion: "
                    + e.getClass().getSimpleName());
        }
    }

    static String toXml(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
