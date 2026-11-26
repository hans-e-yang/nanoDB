package org.nanodb.internal.pager.exceptions;

import org.nanodb.internal.exception.NanoDBException;

public class InvalidPageIdException extends NanoDBException {
    public InvalidPageIdException(String message) {super(message);}
}
