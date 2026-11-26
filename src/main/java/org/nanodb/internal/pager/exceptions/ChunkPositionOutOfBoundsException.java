package org.nanodb.internal.pager.exceptions;

import org.nanodb.internal.exception.NanoDBException;

public class ChunkPositionOutOfBoundsException extends NanoDBException {
    public ChunkPositionOutOfBoundsException(String message) {super(message);}
}
