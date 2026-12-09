package com.amillioncodelines.mypocket.frauddetector.events;

/** The only failure that is retried: any other one would fail again the same way. */
public class AlertNotPublishedException extends RuntimeException {

    public AlertNotPublishedException(String message, Throwable cause) {
        super(message, cause);
    }
}
