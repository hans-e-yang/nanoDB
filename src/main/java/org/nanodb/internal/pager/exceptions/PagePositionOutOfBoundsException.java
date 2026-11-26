package org.nanodb.internal.pager.exceptions;

import org.nanodb.internal.exception.NanoDBException;

public class PagePositionOutOfBoundsException extends NanoDBException {
    public PagePositionOutOfBoundsException(String message) {super(message);}
}
