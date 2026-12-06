package org.nanodb.testutil;

import java.io.IOException;
import java.nio.file.Path;

import org.nanodb.DbSettings;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.pager.v2.io.PageIO;

/**
 * Test-only pager factory. Tests depend on {@link Pager}, so swapping the
 * concrete implementation (e.g. an in-memory pager) is a change to this one
 * class.
 */
public final class TestPagers {

    private static final int PAGE_SIZE = 4096;

    private TestPagers() {
    }

    public static Pager open(Path dir, String filename) throws IOException {
        return open(dir.resolve(filename));
    }

    public static Pager open(Path dir, String filename, DbSettings settings) throws IOException {
        return open(dir.resolve(filename), settings);
    }

    public static Pager open(Path file) throws IOException {
        return open(file, DbSettings.DEFAULT_SETTINGS);
    }

    public static Pager open(Path file, DbSettings settings) throws IOException {
        return new PageIO(file.toString(), PAGE_SIZE, settings);
    }
}
