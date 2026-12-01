package org.nanodb.internal.table.v2.primaryKey;


/**
 * A bound on a range. A {@link Finite} value may be inclusive or exclusive;
 * an {@link Infinity} stands for an unbounded side.
 */
public sealed interface ExtendedType {
    boolean isInclusive();

    /**
     * Orders bounds so that {@link Infinity#NEGATIVE} &lt; every finite
     * value &lt; {@link Infinity#POSITIVE}. Finiteness is compared by value
     * only; inclusivity is decided by the callers that merge bounds.
     */
    int compareTo(ExtendedType other);

    record Finite(double value, boolean isInclusive) implements ExtendedType {
        @Override
        public int compareTo(ExtendedType other) {
            return switch (other) {
                case Finite f -> Double.compare(value, f.value);
                case Infinity i -> i == Infinity.NEGATIVE ? 1 : -1;
            };
        }
    }

    enum Infinity implements ExtendedType {
        NEGATIVE,
        POSITIVE;

        @Override
        public boolean isInclusive() {
            return false;
        }

        @Override
        public int compareTo(ExtendedType other) {
            return switch (other) {
                case Finite ignored -> this == NEGATIVE ? -1 : 1;
                case Infinity i -> Integer.compare(this.ordinal(), i.ordinal());
            };
        }
    }
}