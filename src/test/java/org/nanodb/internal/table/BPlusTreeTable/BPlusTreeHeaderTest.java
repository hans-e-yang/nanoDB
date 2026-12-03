package org.nanodb.internal.table.BPlusTreeTable;

import java.nio.ByteBuffer;

import org.junit.jupiter.api.Test;
import org.nanodb.internal.pager.v2.Page;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Tests the table header page: root page id and key column round-trip. */
class BPlusTreeHeaderTest {

    @Test
    void roundTripsRootIdAndKeyColumn() {
        Page page = new Page(1, ByteBuffer.allocate(4096), null, false);
        BPlusTreeHeader header = new BPlusTreeHeader(page);

        header.writeRootId(42);
        header.writeKeyColumn("id");

        assertEquals(42, header.readRootId());
        assertEquals("id", header.readKeyColumn());
    }
}
