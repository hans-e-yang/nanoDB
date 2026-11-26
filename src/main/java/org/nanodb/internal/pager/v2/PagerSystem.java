package org.nanodb.internal.pager.v2;

import org.nanodb.internal.pager.Pager;

public abstract class PagerSystem extends Pager {

    public PagerSystem(int pageSize) {
        super(pageSize);
    }
}
