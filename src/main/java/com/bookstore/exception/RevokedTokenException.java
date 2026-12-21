package com.bookstore.exception;

import org.springframework.http.HttpStatus;

import com.bookstore.exception.handler.ErrorCode;

public class RevokedTokenException extends BookstoreException {

    public RevokedTokenException(String message) {
        super(ErrorCode.TOKEN_REVOKED.name(), message, HttpStatus.UNAUTHORIZED);
    }
}
