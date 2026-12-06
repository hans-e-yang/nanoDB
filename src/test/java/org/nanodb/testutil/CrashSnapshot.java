package org.nanodb.testutil;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Copies a database and its sidecar files so a test can reopen the exact state
 * at a crash point.
 *
 * <p>{@code PageIO.close()} syncs, so tests must call {@link #snapshot} before
 * closing the pager. The returned path is the copied {@code .db} file; the WAL
 * and doublewrite sidecars are copied next to it with matching names.</p>
 */
public final class CrashSnapshot {

    private CrashSnapshot() {
    }

    /**
     * Copies {@code dbName} plus its {@code .wal} and {@code .dblwr} sidecars
     * into {@code dir}, prefixed with {@code crashed-}.
     *
     * @return the path to the copied database file
     */
    public static Path snapshot(Path dir, String dbName) throws IOException {
        Path source = dir.resolve(dbName);
        Path target = dir.resolve("crashed-" + dbName);

        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
        copyIfExists(Path.of(source + ".wal"), Path.of(target + ".wal"));
        copyIfExists(Path.of(source + ".dblwr"), Path.of(target + ".dblwr"));

        return target;
    }

    private static void copyIfExists(Path source, Path target) throws IOException {
        if (Files.exists(source)) {
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
        } else {
            Files.deleteIfExists(target);
        }
    }
}
