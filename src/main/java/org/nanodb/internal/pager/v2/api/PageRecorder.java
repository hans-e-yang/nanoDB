package org.nanodb.internal.pager.v2.api;

public interface PageRecorder {
    void onWrite(Page page);
}
