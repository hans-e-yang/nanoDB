package org.nanodb.internal.pager.exceptions;

import org.nanodb.internal.exception.NanoDBException;

public class PageDataTooLargeException extends NanoDBException {
    public PageDataTooLargeException(String message) {super(message);}
}
