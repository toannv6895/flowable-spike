package com.example.spike.dashboard.component.domain;

import com.example.spike.kernel.error.ApiException;

/** Dashboard component exception: stable error code + HTTP status. */
public class DashboardComponentException extends ApiException {

    public DashboardComponentException(String errorCode, int status,
                                       String message) {
        super(errorCode, status, message);
    }

    public static DashboardComponentException notFound(String key) {
        return new DashboardComponentException(
                DashboardComponentConstants.ERR_NOT_FOUND, 404,
                "Dashboard component " + key + " not found");
    }

    public static DashboardComponentException invalid(String message) {
        return new DashboardComponentException(
                DashboardComponentConstants.ERR_INVALID, 400, message);
    }

    public static DashboardComponentException conflict(String message) {
        return new DashboardComponentException(
                DashboardComponentConstants.ERR_CONFLICT, 409, message);
    }

    public static DashboardComponentException noQuery(String key) {
        return new DashboardComponentException(
                DashboardComponentConstants.ERR_NO_QUERY, 404,
                "Dashboard component " + key
                        + " has no queryModel or source to query");
    }

    public static DashboardComponentException parameter(String message) {
        return new DashboardComponentException(
                DashboardComponentConstants.ERR_PARAMETER, 400, message);
    }

}
