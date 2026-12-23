package com.example.spike.masterdata.api;

import com.example.spike.kernel.error.ApiException;

public class MasterDataException extends ApiException {

    public MasterDataException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

}
