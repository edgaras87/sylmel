package com.sylmel.shared;

import org.springframework.http.HttpStatusCode;

public class DomainException extends RuntimeException {

    private final String code;
    private final HttpStatusCode status;

    public DomainException(String code, HttpStatusCode status, String message) {
        super(message);
        this.code = code;
        this.status = status;
    }

    public String getCode() {
        return code;
    }

    public HttpStatusCode getStatus() {
        return status;
    }
}
