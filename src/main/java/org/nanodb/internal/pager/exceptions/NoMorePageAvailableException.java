package org.nanodb.internal.pager.exceptions;

import org.nanodb.internal.exception.NanoDBException;

public class NoMorePageAvailableException extends NanoDBException {
    public NoMorePageAvailableException(String message) {
        super(message);
    }
}
