package org.nanodb.internal.pager.exceptions;

import org.nanodb.internal.exception.NanoDBException;

public class NoMoreChunksAvailableException extends NanoDBException {
    public NoMoreChunksAvailableException(String message) {
        super(message);
    }
}
