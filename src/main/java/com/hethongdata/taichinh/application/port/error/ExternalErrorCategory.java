package com.hethongdata.taichinh.application.port.error;

public enum ExternalErrorCategory {
    VALIDATION,
    UPSTREAM_CLIENT,
    RATE_LIMIT,
    UPSTREAM_SERVER,
    TIMEOUT,
    TRANSPORT,
    PROTOCOL,
    /** This system failed, not the data source. */
    INTERNAL_ERROR;

    /** Classifies an unsuccessful response of the Python gateway, which reports an upstream timeout as 504. */
    public static ExternalErrorCategory fromHttpStatus(int status) {
        if (status == 429) return RATE_LIMIT;
        if (status == 504) return TIMEOUT;
        return status >= 400 && status < 500 ? UPSTREAM_CLIENT : UPSTREAM_SERVER;
    }
}
