package com.example.spike.datasource.api;

import com.example.spike.kernel.error.ApiException;

/** Registry/query failure with stable code and HTTP status. */
public class DataSourceException extends ApiException {

    public DataSourceException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

    public static DataSourceException invalid(String message) {
        return new DataSourceException(ErrorCodes.INVALID_QUERY, 400, message);
    }

    public static DataSourceException fieldNotAllowed(String field) {
        return new DataSourceException(ErrorCodes.FIELD_NOT_ALLOWED, 400,
                "Field is not allowed for this data source: " + field);
    }

    public static DataSourceException forbidden() {
        return new DataSourceException(ErrorCodes.SOURCE_FORBIDDEN, 403,
                "Data source is not available for this actor");
    }

    public static DataSourceException notFound(String id) {
        return new DataSourceException(ErrorCodes.SOURCE_NOT_FOUND, 404,
                "Data source not found: " + id);
    }
}
