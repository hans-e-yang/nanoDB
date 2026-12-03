package org.nanodb.internal.pager.v1;

public class SimpleMapPagerTest extends PagerTest {
    @Override
    protected Pager createPager(int chunkSize) {
        return new SimpleMapPager(chunkSize);
    }

}
