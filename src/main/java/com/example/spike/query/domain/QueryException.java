package com.example.spike.query.domain;

/** Query module exception carrying a stable error code and status. */
public class QueryException extends RuntimeException {

    private final String errorCode;
    private final int status;

    public QueryException(String errorCode, int status, String message) {
        super(message);
        this.errorCode = errorCode;
        this.status = status;
    }

    public static QueryException notFound(String key) {
        return new QueryException(QueryConstants.ERR_NOT_FOUND, 404,
                "Query model " + key + " not found");
    }

    public static QueryException invalid(String message) {
        return new QueryException(QueryConstants.ERR_INVALID, 400,
                message);
    }

    public static QueryException conflict(String message) {
        return new QueryException(QueryConstants.ERR_CONFLICT, 409,
                message);
    }

    public static QueryException templateUnsupported(String message) {
        return new QueryException(
                QueryConstants.ERR_TEMPLATE_UNSUPPORTED, 422, message);
    }

    public static QueryException clauseUnsupported(String message) {
        return new QueryException(
                QueryConstants.ERR_CLAUSE_UNSUPPORTED, 422, message);
    }

    public static QueryException parameter(String message) {
        return new QueryException(QueryConstants.ERR_PARAMETER, 400,
                message);
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getStatus() {
        return status;
    }
}
