package com.example.commonexecptionhandler.exception;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ResourceNotFoundException extends RuntimeException
{
    private String resource;
    private String field;
    private String value;

    public ResourceNotFoundException(String resource,String field,String value)
    {
        super(String.format("%s not found with %s: %s",resource,field,value));
        this.resource = resource;
        this.field = field;
        this.value = value;
    }
}
