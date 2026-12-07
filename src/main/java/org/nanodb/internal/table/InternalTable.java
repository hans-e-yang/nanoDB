package org.nanodb.internal.table;

import org.nanodb.internal.condition.Condition;
import org.nanodb.internal.exception.MissingWhereConditionException;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.utils.Table;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

public abstract class InternalTable extends Table<Map<String, Object>> {
    protected final Pager pager;
    public abstract StructType getSchema();
    public abstract int getInitialId();

    public InternalTable(Pager pager) {
        this.pager = pager;
    }

    @Override
    public final List<Map<String, Object>> select(Condition condition, int limit) throws MissingWhereConditionException {
        return pager.transaction(tx -> selectInternal(condition, limit));
    }

    @Override
    public final void insert(List<Map<String, Object>> values) {
        pager.runTransaction(tx -> insertInternal(values));
    }

    @Override
    public final int update(Condition condition, Function<Map<String, Object>, Map<String, Object>> updateFunction, int limit)
            throws MissingWhereConditionException {
        return pager.transaction(tx -> updateInternal(condition, updateFunction, limit));
    }

    @Override
    public final int delete(Condition condition, int limit) throws MissingWhereConditionException {
        return pager.transaction(tx -> deleteInternal(condition, limit));
    }

    @Override
    public final void clear() {
        pager.runTransaction(tx -> clearInternal());
    }

    protected abstract List<Map<String, Object>> selectInternal(Condition condition, int limit) throws MissingWhereConditionException;
    protected abstract void insertInternal(List<Map<String, Object>> values);
    protected abstract int updateInternal(Condition condition, Function<Map<String, Object>, Map<String, Object>> updateFunction, int limit)
            throws MissingWhereConditionException;
    protected abstract int deleteInternal(Condition condition, int limit) throws MissingWhereConditionException;
    protected abstract void clearInternal();


    /** The B+tree key column, or empty for a heap table. */
    public Optional<String> getKeyColumn() {
        return Optional.empty();
    }
}
