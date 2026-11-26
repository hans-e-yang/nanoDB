package org.nanodb.internal.table;

import org.nanodb.internal.exception.MissingWhereConditionException;
import org.nanodb.internal.pager.v1.Pager;
import org.nanodb.internal.condition.Condition;
import org.nanodb.internal.condition.ConditionVisitor;
import org.nanodb.internal.condition.visitor.ValueVisitor;
import org.nanodb.internal.primitives.Int32Type;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.utils.Reader;
import org.nanodb.utils.ByteExtensions;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * A simple linked list implementation that uses a byte array to manage
 * the list structure. The first 4 bytes are used as a pointer to the
 * next node, and the next 4 bytes store the count of the records.
 *
 * <p>Each chunk in the linked list consists of:</p>
 * <ul>
 *   <li>4 bytes for the next pointer</li>
 *   <li>4 bytes for the count of records</li>
 *   <li>Rest of the bytes are for the unspanned records/rows</li>
 * </ul>
 *
 */
public class LinkedListTable extends InternalTable {
    private final Pager chunker;
    private final int startingBlockId;
    private final StructType recordType;

    private static class LinkedListNode {
        private static final Int32Type int32 = new Int32Type();
        private final int currentId;
        private int nextPtr;
        private final List<Map<String, Object>> records;

        private final Pager chunker;
        private final StructType recordType;

        public LinkedListNode(Pager chunker, StructType recordType, int blockId) {
            this.currentId = blockId;
            this.chunker = chunker;
            this.recordType = recordType;

            byte[] chunk = chunker.getPage(blockId);
            Reader reader = new Reader(chunk);
            nextPtr = reader.read(int32);
            int recordCount = reader.read(int32);
            records = new ArrayList<>();

            for (int i = 0; i < recordCount; i++) {
                records.add(reader.read(recordType));
            }
        }

        public LinkedListNode getNext() {
            if (nextPtr <= 0) {return null;}
            return new LinkedListNode(chunker, recordType, nextPtr);
        }

        public List<Map<String, Object>> getRecords() {
            return records;
        }

        public void updateNode(List<Map<String, Object>> newRecords) {
            if (newRecords.size() * recordType.byteSize() + 2*int32.byteSize() > chunker.getPageSize()) {
                throw new IllegalArgumentException("Too many data to write in a single chunk!");
            }

            // Rewrite the current chunk
            
            List<byte[]> data = new ArrayList<>();
            data.add(int32.toBytes(this.nextPtr));
            data.add(int32.toBytes(newRecords.size()));
            for (Map<String, Object> row : newRecords) data.add(recordType.toBytes(row));

            chunker.updatePage(
                this.currentId, 
                0, 
                ByteExtensions.concat(data)
            );
        }

        /** Writes this node's header, leaving it empty and unlinked from any next node. */
        public void initialize() {
            nextPtr = 0;
            updateNode(List.of());
        }

        public LinkedListNode createNewNode() {
            nextPtr = chunker.createNewPage();
            // Update the ptr in the underlying data
            chunker.updatePage(this.currentId, 0, int32.toBytes(nextPtr));
            LinkedListNode next = getNext();
            next.initialize();
            return next;
        }

        public void deleteNode() {
            chunker.deletePage(this.currentId);
        }

        public int getCapacity() {
            int usableSpace = chunker.getPageSize() - (2 * int32.byteSize());
            return usableSpace / recordType.byteSize();
        }
    }

    public LinkedListTable(Pager chunker, StructType recordType) {
        int newChunkId = chunker.createNewPage();
        this.chunker = chunker;
        this.startingBlockId = newChunkId;
        this.recordType = recordType;
        // Write the root node's header instead of relying on zero-filled pages
        new LinkedListNode(chunker, recordType, newChunkId).initialize();
    }

    @Override
    public int getInitialId() {
        return startingBlockId;
    }

    @Override
    public StructType getSchema() {
        return recordType;
    }

    /**
     * Gets the table located at the starting block Id
     * @param chunker
     * @param startingBlockId
     * @param recordType
     */
    public LinkedListTable(Pager chunker, int startingBlockId, StructType recordType) {
        this.chunker = chunker;
        this.startingBlockId = startingBlockId;
        this.recordType = recordType;
    }

    public List<Map<String, Object>> select(Condition condition, int limit) throws MissingWhereConditionException {
        if (condition == null) {
            throw new MissingWhereConditionException("Where condition cannot be null");
        }
        List<Map<String, Object>> results = new ArrayList<>();

        LinkedListNode node = new LinkedListNode(this.chunker, this.recordType, this.startingBlockId);

        // Loop through all chunks
        while (node != null) {
            for (Map<String, Object> row : node.getRecords()) {
                // compare the row with the condition
                ConditionVisitor comparer = new ValueVisitor(row);
                if (condition.accept(comparer)) {
                    results.add(row);
                }

                // End the function early if hit limit
                if (results.size() >= limit) return results;
            }
            node = node.getNext();
        }

        return results;
    }

    // Returns the count of deleted rows
    public int delete(Condition condition, int limit) throws MissingWhereConditionException {
        if (condition == null) {
            throw new MissingWhereConditionException("Where condition cannot be null");
        }
        int deleted = 0;

        // Clean all nodes, but we do not deallocate them
        // May change implementation later
        LinkedListNode node = new LinkedListNode(this.chunker, this.recordType, this.startingBlockId);

        // Loop through all chunks
        while (node != null) {
            List<Map<String, Object>> kept = new ArrayList<>();

            // Loop through all the rows
            for (Map<String, Object> row : node.getRecords()) {
                // compare the row with the condition
                ConditionVisitor comparer = new ValueVisitor(row);
                if (deleted < limit && condition.accept(comparer)) {
                    deleted++;
                } else {
                    kept.add(row);
                }
            }

            // Only rewrite nodes that actually lost rows
            if (kept.size() != node.getRecords().size()) {
                node.updateNode(kept);
            }
            node = node.getNext();
        }

        return deleted;
    }

    public int update(Condition condition, Function<Map<String, Object>, Map<String, Object>> updateFunction, int limit) throws MissingWhereConditionException {
        if (condition == null) {
            throw new MissingWhereConditionException("Where condition cannot be null");
        }
        int updated = 0;

        // Clean all nodes, but we do not deallocate them
        // May change implementation later
        LinkedListNode node = new LinkedListNode(this.chunker, this.recordType, this.startingBlockId);

        // Loop through all chunks
        while (node != null) {
            List<Map<String, Object>> newRows = new ArrayList<>();
            boolean changed = false;

            // Loop through all the rows
            for (Map<String, Object> row : node.getRecords()) {
                // compare the row with the condition
                ConditionVisitor comparer = new ValueVisitor(row);
                if (updated < limit && condition.accept(comparer)) {
                    newRows.add(updateFunction.apply(row));
                    updated++;
                    changed = true;
                } else {
                    newRows.add(row);
                }
            }

            // Only rewrite nodes that had a row updated
            if (changed) {
                node.updateNode(newRows);
            }
            node = node.getNext();
        }

        return updated;
    }

    public void insert(List<Map<String, Object>> values) {
        // Initialization
        LinkedListNode node = new LinkedListNode(this.chunker, this.recordType, this.startingBlockId);
        LinkedListNode lastNode = node;
        int inserted = 0;

        // Loop through all nodes while there are uninserted values
        while (node != null && inserted < values.size()) {
            // Get the records in the current node
            List<Map<String, Object>> rows = node.getRecords();

            // Fill them with values to be inserted
            while (rows.size() < node.getCapacity() && inserted < values.size()) {
                rows.add(values.get(inserted++));
            }

            // Update the node
            node.updateNode(rows);

            lastNode = node;
            node = node.getNext();
        }

        // If we reached the end of the nodes, but not all values are inserted, we must create a new node
        node = lastNode;
        while (inserted < values.size()) {
            node = node.createNewNode();

            // Get the records in the current node
            List<Map<String, Object>> rows = node.getRecords();

            // Fill them with values to be inserted
            while (rows.size() < node.getCapacity() && inserted < values.size()) {
                rows.add(values.get(inserted++));
            }

            // Update the node
            node.updateNode(rows);
        }
    }

    public void clear() {
        // Unlike delete, clear frees the extra nodes. The root page stays allocated:
        // it is the table's location, and startingBlockId would dangle without it.
        LinkedListNode node = new LinkedListNode(this.chunker, this.recordType, this.startingBlockId);
        LinkedListNode next = node.getNext();
        node.initialize();
        while (next != null) {
            LinkedListNode after = next.getNext();
            next.deleteNode();
            next = after;
        }
    }
}
