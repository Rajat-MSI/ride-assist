package com.example.commonexecptionhandler.exception;

import lombok.Getter;

import java.util.Collections;
import java.util.List;

@Getter
public class NameParsingException extends RuntimeException {

    private final List<String> causes;

    public NameParsingException() {
        super();
        this.causes = Collections.emptyList();
    }

    public NameParsingException(String message, List<String> causes) {
        super(buildMessage(message, causes));
        this.causes = causes != null ? causes : Collections.emptyList();
    }

    private static String buildMessage(String message, List<String> causes) {
        StringBuilder builder = new StringBuilder();
        builder.append(message != null ? message : "Invalid name format.")
               .append(" Check the following issues below:\n");

        if (causes != null && !causes.isEmpty()) {
            for (int i = 0; i < causes.size(); i++) {
                builder.append(String.format("  %d. %s\n", i + 1, causes.get(i)));
            }
        }
        return builder.toString().trim();
    }
}
