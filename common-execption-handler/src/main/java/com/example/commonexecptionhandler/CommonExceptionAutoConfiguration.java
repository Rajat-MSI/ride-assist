package com.example.commonexecptionhandler;

import com.example.commonexecptionhandler.handler.GlobalExceptionHandler;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Import;

@AutoConfiguration
@Import(GlobalExceptionHandler.class)
public class CommonExceptionAutoConfiguration {
}
