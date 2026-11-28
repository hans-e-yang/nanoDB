package org.nanodb.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.BitSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link Bits}: byte layout, padding bits and round-tripping.
 */
public class BitsTest {

    @Test
    @DisplayName("Sets bit i in byte i/8 at mask 1 << (i % 8)")
    void toBytesUsesLittleEndianBitOrderWithinBytes() {
        BitSet bits = new BitSet();
        bits.set(0);
        bits.set(9);

        byte[] data = Bits.toBytes(bits, 2);

        assertEquals(2, data.length);
        assertEquals(0b0000_0001, data[0]);
        assertEquals(0b0000_0010, data[1]);
    }

    @Test
    @DisplayName("Writes every byte it is asked for, leaving padding zero")
    void toBytesFillsPadding() {
        BitSet bits = new BitSet();
        bits.set(3);

        byte[] data = Bits.toBytes(bits, 4);

        assertEquals(4, data.length);
        assertEquals(0b0000_1000, data[0]);
        assertArrayEquals(new byte[]{0, 0, 0}, new byte[]{data[1], data[2], data[3]});
    }

    @Test
    @DisplayName("Ignores padding bits past the requested bit count")
    void fromBytesIgnoresPadding() {
        byte[] data = {(byte) 0b1111_1111, (byte) 0b0000_0011};

        BitSet bits = Bits.fromBytes(data, 9);

        assertEquals(9, bits.cardinality());
        assertTrue(bits.get(8));
        assertFalse(bits.get(9));
    }

    @Test
    @DisplayName("Round-trips through bytes and back")
    void roundTrip() {
        BitSet bits = new BitSet();
        bits.set(0);
        bits.set(7);
        bits.set(64);
        bits.set(1000);

        BitSet restored = Bits.fromBytes(Bits.toBytes(bits, 126), 1001);

        assertEquals(bits, restored);
    }
}
