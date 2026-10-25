package com.example.commonexecptionhandler.exception;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class BusinessContextException extends RuntimeException
{
    String message;

    public BusinessContextException(String message)
    {
        super(message);
        this.message = message;
    }
}
