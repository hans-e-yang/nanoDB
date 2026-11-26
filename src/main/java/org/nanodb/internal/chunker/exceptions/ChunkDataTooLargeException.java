package org.nanodb.internal.chunker.exceptions;

import org.nanodb.internal.exception.NanoDBException;

public class ChunkDataTooLargeException extends NanoDBException {
    public ChunkDataTooLargeException(String message) {super(message);}
}
