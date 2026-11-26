package org.nanodb.internal.chunker;

import org.nanodb.internal.pager.v1.Pager;
import org.nanodb.internal.pager.v1.SimpleMapChunker;

public class SimpleMapChunkerTest extends ChunkerTest {
    @Override
    protected Pager createChunker(int chunkSize) {
        return new SimpleMapChunker(chunkSize);
    }

}
