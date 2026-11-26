package org.nanodb.utils;

import java.util.BitSet;

/**
 * Packs a {@link BitSet} into bytes and back.
 *
 * <p>Bit {@code i} is stored in byte {@code i / 8} under mask {@code 1 << (i % 8)}.</p>
 */
public class Bits {

    /**
     * Writes exactly {@code byteCount} bytes. Bits past {@code byteCount * 8}
     * cannot be represented and are dropped; callers size the buffer so that
     * never happens.
     */
    public static byte[] toBytes(BitSet bits, int byteCount) {
        byte[] data = new byte[byteCount];
        for (int i = bits.nextSetBit(0); i >= 0 && i / 8 < byteCount; i = bits.nextSetBit(i + 1)) {
            data[i / 8] |= (byte) (1 << (i % 8));
        }
        return data;
    }

    /** Reads the first {@code bitCount} bits, ignoring any padding bits in the last byte. */
    public static BitSet fromBytes(byte[] bytes, int bitCount) {
        BitSet bits = new BitSet(bitCount);
        for (int i = 0; i < bitCount; i++) {
            if ((bytes[i / 8] & (1 << (i % 8))) != 0) bits.set(i);
        }
        return bits;
    }
}
