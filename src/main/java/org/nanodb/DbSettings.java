package org.nanodb;

/**
 * Runtime settings for a database instance.
 *
 * <p>Log verbosity is configured through SLF4J/Logback, not here. Use the
 * {@code NANODB_LOG_LEVEL} environment variable or a custom
 * {@code logback.xml} to change it.</p>
 *
 * @param fullDurability force the WAL on every commit instead of only on sync
 */
public record DbSettings(boolean fullDurability) {
    public static final DbSettings DEFAULT_SETTINGS = new DbSettings(false);
}
