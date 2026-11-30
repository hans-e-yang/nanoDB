package org.nanodb.utils;

import java.io.IOException;

/** Helpers for closing resources without losing the original failure. */
public final class Closeables {
    private Closeables() {
    }

    /** Closes {@code resource}, merging any failure into {@code failure}. */
    public static IOException close(AutoCloseable resource, IOException failure) {
        if (resource == null) {
            return failure;
        }

        try {
            resource.close();
        } catch (IOException e) {
            return merge(failure, e);
        } catch (Exception e) {
            return merge(failure, new IOException(e));
        }

        return failure;
    }

    /** Closes {@code resources} in order, attaching failures to {@code failure}. */
    public static void closeAll(Throwable failure, AutoCloseable... resources) {
        for (AutoCloseable resource : resources) {
            if (resource == null) {
                continue;
            }

            try {
                resource.close();
            } catch (Exception e) {
                failure.addSuppressed(e);
            }
        }
    }

    private static IOException merge(IOException failure, IOException next) {
        if (failure == null) {
            return next;
        }
        failure.addSuppressed(next);
        return failure;
    }
}
