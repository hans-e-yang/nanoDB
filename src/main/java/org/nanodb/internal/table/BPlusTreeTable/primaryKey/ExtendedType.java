package org.nanodb.internal.table.BPlusTreeTable.primaryKey;

/**
 * A bound on a range over comparable keys. A {@link Finite} value may be
 * inclusive or exclusive; an {@link Infinity} stands for an unbounded side.
 *
 * <p>The key type is generic, so the same range machinery works for any
 * {@link Comparable}: integers, decimals, strings, dates, etc. Comparisons are
 * only ever made between bounds of the same key domain.</p>
 *
 * @param <T> the key type this bound describes
 */
public sealed interface ExtendedType<T extends Comparable<? super T>> {

    boolean isInclusive();

    /**
     * Orders bounds so that {@link Infinity#NEGATIVE} &lt; every finite value
     * &lt; {@link Infinity#POSITIVE}. Finite values are compared by key only;
     * inclusivity is decided by the callers that merge bounds.
     *
     * <p>The argument is an {@link ExtendedType}{@code <?>} rather than
     * {@code ExtendedType<T>} because pattern matching cannot bind a type
     * variable, and because the unbounded sentinels are shared across all key
     * types. Callers are responsible for comparing bounds of one key domain.</p>
     */
    int compareTo(ExtendedType<?> other);

    /**
     * Wraps an already-known {@link Comparable} runtime key as a finite bound.
     * This is the erased-type entry point used by on-disk nodes, where the key
     * type is only known at runtime.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    static ExtendedType<?> finite(Comparable value, boolean inclusive) {
        return new Finite(value, inclusive);
    }

    /**
     * A concrete key value {@code value}, included or excluded according to
     * {@code isInclusive}.
     */
    public record Finite<T extends Comparable<? super T>>(T value, boolean isInclusive)
            implements ExtendedType<T> {

        @Override
        public int compareTo(ExtendedType<?> other) {
            return switch (other) {
                case Finite<?> f -> value.compareTo(cast(f.value()));
                case Infinity<?> i -> -i.sign();
            };
        }

        /** Returns a copy of this bound with the given inclusivity. */
        public ExtendedType<T> withInclusive(boolean inclusive) {
            return new Finite<>(value, inclusive);
        }

        @SuppressWarnings("unchecked")
        private static <T extends Comparable<? super T>> T cast(Object value) {
            return (T) value;
        }
    }

    /**
     * An unbounded side of a range: {@code sign} is {@code -1} for negative
     * infinity and {@code +1} for positive infinity.
     *
     * <p>This is a record rather than an enum because an enum constant cannot
     * implement {@code ExtendedType<T>} for every {@code T}. The singletons are
     * exposed through {@link #NEGATIVE}/{@link #POSITIVE} and the typed
     * factories {@link #negative()} / {@link #positive()}.</p>
     */
    public record Infinity<T extends Comparable<? super T>>(int sign)
            implements ExtendedType<T> {

        public static final Infinity<?> NEGATIVE = new Infinity<>(-1);
        public static final Infinity<?> POSITIVE = new Infinity<>(1);

        @SuppressWarnings("unchecked")
        public static <T extends Comparable<? super T>> Infinity<T> negative() {
            return (Infinity<T>) NEGATIVE;
        }

        @SuppressWarnings("unchecked")
        public static <T extends Comparable<? super T>> Infinity<T> positive() {
            return (Infinity<T>) POSITIVE;
        }

        @Override
        public boolean isInclusive() {
            return false;
        }

        @Override
        public int compareTo(ExtendedType<?> other) {
            return switch (other) {
                case Finite<?> ignored -> sign;
                case Infinity<?> i -> Integer.compare(sign, i.sign());
            };
        }
    }
}
