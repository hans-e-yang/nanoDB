package org.nanodb.internal.pager;

import org.nanodb.internal.pager.v1.Pager;
import org.nanodb.internal.pager.v1.SimpleMapPager;

public class SimpleMapPagerTest extends PagerTest {
    @Override
    protected Pager createPager(int chunkSize) {
        return new SimpleMapPager(chunkSize);
    }

}
