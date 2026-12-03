package org.nanodb.internal.table.BPlusTreeTable.primaryKey;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExtendedTypeTest {

    private static final ExtendedType<?> NEG = ExtendedType.Infinity.NEGATIVE;
    private static final ExtendedType<?> POS = ExtendedType.Infinity.POSITIVE;

    private static ExtendedType<Double> finite(double value, boolean inclusive) {
        return new ExtendedType.Finite<>(value, inclusive);
    }

    // --- ordering: finite vs infinity --------------------------------------------

    @Test
    void negativeInfinityIsBelowEveryFiniteValue() {
        assertTrue(NEG.compareTo(finite(-1e300, true)) < 0);
        assertTrue(NEG.compareTo(finite(0, true)) < 0);
        assertTrue(NEG.compareTo(finite(1e300, true)) < 0);
        assertTrue(finite(0, true).compareTo(NEG) > 0);
    }

    @Test
    void positiveInfinityIsAboveEveryFiniteValue() {
        assertTrue(POS.compareTo(finite(-1e300, true)) > 0);
        assertTrue(POS.compareTo(finite(0, true)) > 0);
        assertTrue(POS.compareTo(finite(1e300, true)) > 0);
        assertTrue(finite(1e300, true).compareTo(POS) < 0);
    }

    @Test
    void negativeInfinitySortsBelowPositiveInfinity() {
        assertTrue(NEG.compareTo(POS) < 0);
        assertTrue(POS.compareTo(NEG) > 0);
        assertEquals(0, NEG.compareTo(NEG));
        assertEquals(0, POS.compareTo(POS));
    }

    // --- ordering: finite vs finite ----------------------------------------------

    @Test
    void finiteValuesAreComparedByValue() {
        assertTrue(finite(1, true).compareTo(finite(2, true)) < 0);
        assertTrue(finite(2, true).compareTo(finite(1, true)) > 0);
        assertEquals(0, finite(2, true).compareTo(finite(2, true)));
        assertTrue(finite(-1.5, true).compareTo(finite(-1.25, true)) < 0);
    }

    @Test
    void inclusivityDoesNotAffectOrdering() {
        // compareTo orders by value only; inclusivity is resolved by Range.
        assertEquals(0, finite(5, true).compareTo(finite(5, false)));
        assertEquals(0, finite(5, false).compareTo(finite(5, true)));
        assertEquals(0, finite(5, false).compareTo(finite(5, false)));
    }

    // --- inclusivity flags -------------------------------------------------------

    @Test
    void infinitiesAreAlwaysExclusive() {
        assertFalse(NEG.isInclusive());
        assertFalse(POS.isInclusive());
    }

    @Test
    void finiteInclusivityReflectsTheFlag() {
        assertTrue(finite(1, true).isInclusive());
        assertFalse(finite(1, false).isInclusive());
    }

    // --- equality ----------------------------------------------------------------

    @Test
    void finiteEqualityIncludesValueAndInclusivity() {
        assertEquals(finite(5, true), new ExtendedType.Finite<>(5.0, true));
        assertNotEquals(finite(5, true), finite(5, false));
        assertNotEquals(finite(5, true), finite(6, true));
    }

    @Test
    void infinitiesAreDistinct() {
        assertNotEquals(NEG, POS);
        assertEquals(NEG, ExtendedType.Infinity.NEGATIVE);
    }

    // --- any comparable key type -------------------------------------------------

    @Test
    void worksWithAnyComparableKeyType() {
        ExtendedType<String> apple = new ExtendedType.Finite<>("apple", true);
        ExtendedType<String> zebra = new ExtendedType.Finite<>("zebra", true);

        assertTrue(apple.compareTo(zebra) < 0);
        assertTrue(zebra.compareTo(apple) > 0);
        assertTrue(NEG.compareTo(apple) < 0);
        assertTrue(POS.compareTo(zebra) > 0);
    }

    // --- total order -------------------------------------------------------------

    @Test
    void compareToGivesATotalOrder() {
        List<ExtendedType<?>> numbers = new ArrayList<>(List.of(
                POS,
                finite(1, false),
                NEG,
                finite(0, true),
                finite(1, true)));

        numbers.sort((a, b) -> a.compareTo(b));

        assertEquals(List.of(
                NEG,
                finite(0, true),
                finite(1, false),
                finite(1, true),
                POS), numbers);
    }
}
