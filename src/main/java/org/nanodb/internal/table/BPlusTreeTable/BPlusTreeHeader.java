package org.nanodb.internal.table.BPlusTreeTable;

import org.nanodb.internal.pager.v2.api.Page;
import org.nanodb.internal.primitives.Int32Type;
import org.nanodb.internal.primitives.VarCharType;

public class BPlusTreeHeader {
    private final int ROOT_PAGE_OFFSET = 0;
    private final int KEY_NAME_LEN_OFFSET = 4;
    private final int KEY_NAME_OFFSET = 8;

    private final Page page;

    public BPlusTreeHeader(Page page) {
        this.page = page;
    }

    /**
     * True when this page already holds a table header. A zero root id means
     * the page is still zero-filled, because page ids are always positive.
     */
    public boolean isInitialized() {
        return readRootId() != 0;
    }

    public int readRootId() {
        return page.read(Int32Type.instance, ROOT_PAGE_OFFSET);
    }

    public void writeRootId(int rootId) {
        page.write(Int32Type.instance, rootId, ROOT_PAGE_OFFSET);
    }

    public int readKeyColumnLength() {
        return page.read(Int32Type.instance, KEY_NAME_LEN_OFFSET);
    }

    public void writeKeyColumnLength(int len) {
        page.write(Int32Type.instance, len, KEY_NAME_LEN_OFFSET);
    }

    public String readKeyColumn() {
        var strLen = readKeyColumnLength();
        return page.read(new VarCharType(strLen), KEY_NAME_OFFSET);
    }

    public void writeKeyColumn(String keyColumn) {
        var len = keyColumn.length();
        writeKeyColumnLength(len);
        page.write(new VarCharType(len), keyColumn, KEY_NAME_OFFSET);
    }
}