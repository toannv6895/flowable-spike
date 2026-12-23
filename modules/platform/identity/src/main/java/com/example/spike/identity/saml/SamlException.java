package com.example.spike.identity.saml;

import com.example.spike.kernel.error.ApiException;

/** SAML SP failure carrying a stable error code and HTTP status. */
public class SamlException extends ApiException {

    public SamlException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

    public SamlException(String errorCode, int status, String message,
                         Throwable cause) {
        super(errorCode, status, message, cause);
    }

}
