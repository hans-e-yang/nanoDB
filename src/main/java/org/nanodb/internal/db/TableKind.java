package org.nanodb.internal.db;

/** The storage implementation used by a table. */
public enum TableKind {
    HEAP(1),
    BTREE(2);

    private final int code;

    TableKind(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    /** Maps a persisted code; unknown/legacy values fall back to a heap. */
    public static TableKind from(int code) {
        return code == BTREE.code ? BTREE : HEAP;
    }
}
