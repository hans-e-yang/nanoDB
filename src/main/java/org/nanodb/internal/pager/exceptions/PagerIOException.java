package org.nanodb.internal.pager.exceptions;

import org.nanodb.internal.exception.NanoDBException;

/** Wraps an I/O failure from a pager implementation. */
public class PagerIOException extends NanoDBException {
    public PagerIOException(String message) {
        super(message);
    }

    public PagerIOException(String message, Throwable cause) {
        super(message, cause);
    }
}
