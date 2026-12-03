package com.amillioncodelines.mypocket.walletcore.shared.api;

import java.util.List;

/** Request parameters that are valid one by one but not together; answered like any validation error. */
public class InvalidParametersException extends RuntimeException {

    private final List<String> fields;

    public InvalidParametersException(List<String> fields, String message) {
        super(message);
        this.fields = List.copyOf(fields);
    }

    public List<String> fields() {
        return fields;
    }
}
