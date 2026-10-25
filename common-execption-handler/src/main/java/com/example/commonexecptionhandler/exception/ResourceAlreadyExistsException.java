package com.example.commonexecptionhandler.exception;

public class ResourceAlreadyExistsException extends RuntimeException {

    public ResourceAlreadyExistsException(String message)
    {
        super(message);
    }
}
