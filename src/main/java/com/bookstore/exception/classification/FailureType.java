package com.bookstore.exception.classification;

public enum FailureType {
    TRANSIENT,
    PERMANENT,
    TIMEOUT,
    CONNECTION_ERROR,
    SERVER_ERROR,
    CLIENT_ERROR,
    UNKNOWN
    
}
