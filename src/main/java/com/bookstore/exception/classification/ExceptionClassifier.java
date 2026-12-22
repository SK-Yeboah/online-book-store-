package com.bookstore.exception.classification;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.TimeoutException;

import org.springframework.dao.NonTransientDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;

import jakarta.persistence.QueryTimeoutException;
import lombok.extern.slf4j.Slf4j;

@Component
@Slf4j
public class ExceptionClassifier {

    public FailureType classifyException(Throwable exception) {
        log.debug("Classifying exception: {}", exception.getClass().getName());

        

        // Track visited exceptions to prevent circular cause chains 
        Set<Throwable> visited = Collections.newSetFromMap(
            new IdentityHashMap<>());

        Throwable current = exception;

        FailureType fallback = FailureType.UNKNOWN;

        // inspect the exceptions and it underlying causes to determine the failure type

        while (current != null && !visited.contains(current)){

            log.debug("Inspecting exception: {}", current.getClass().getName());
            visited.add(current);
            // Database, network and asynchronus timeouts 
            if(current instanceof QueryTimeoutException ||
                current instanceof SocketTimeoutException || 
                current instanceof TimeoutException
            ) {
                return FailureType.TIMEOUT;
            }

            // network and database connection failures
            if(current instanceof ConnectException || current instanceof CannotGetJdbcConnectionException) {
                return FailureType.CONNECTION_ERROR;
            }

             // External HTTP server errors.
             if (current instanceof HttpServerErrorException) {
                return FailureType.SERVER_ERROR;
            }

            // External Http client errors.
            if(current instanceof HttpClientErrorException ){
                return FailureType.CLIENT_ERROR;
            }

            // Invalid application input
            if(current instanceof IllegalArgumentException) {
                return FailureType.PERMANENT;
            }

            // Retain a general classification while searching
            // for a more specific underlying failure.
            if (fallback == FailureType.UNKNOWN) {

                if (current instanceof TransientDataAccessException) {
                    fallback = FailureType.TRANSIENT;
                }

                if (current instanceof NonTransientDataAccessException) {
                    fallback = FailureType.PERMANENT;
                }
            
                
                
            }
            current = current.getCause();
        }

        return fallback;

       
    }


}


    
    

