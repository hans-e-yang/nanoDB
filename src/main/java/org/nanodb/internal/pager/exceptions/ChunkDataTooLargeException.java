package org.nanodb.internal.pager.exceptions;

import org.nanodb.internal.exception.NanoDBException;

public class ChunkDataTooLargeException extends NanoDBException {
    public ChunkDataTooLargeException(String message) {super(message);}
}
