package org.nanodb;

public record DbSettings(boolean fullDurability, boolean verbose) {
    public static final DbSettings DEFAULT_SETTINGS = new DbSettings(false, false);
}
