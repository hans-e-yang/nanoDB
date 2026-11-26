package org.nanodb.internal.pager.v2;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

import org.nanodb.internal.pager.Pager;
import org.nanodb.internal.pager.exceptions.InvalidPageIdException;
import org.nanodb.internal.pager.exceptions.PageDataTooLargeException;
import org.nanodb.internal.pager.exceptions.PagePositionOutOfBoundsException;

public class PagerSystem extends Pager {
    private final FileChannel channel;
    private PagerAllocator alloc;
    private PagerReader read;
    private PagerHeader header;

    
    public PagerSystem(String filePath, int chunkSize) throws IOException {
        super(chunkSize);

        channel = FileChannel.open(
            Paths.get(filePath),
            StandardOpenOption.CREATE,
            StandardOpenOption.READ,
            StandardOpenOption.WRITE
        );

        try {
            if (channel.size() == 0) {
                header = PagerHeader.create(this.pageSize);
                header.writeTo(channel);
            } else {
                header = PagerHeader.read(channel);
                this.pageSize = header.getPageSize(); // the file wins over the constructor argument
            }
        } catch (IOException | RuntimeException e) {
            try {
                channel.close();
            } catch (IOException ignored) {
                // the original failure is what matters
            }
            throw e;
        }
    }
    

    @Override
    public byte[] getPage(int id) throws InvalidPageIdException {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'getPage'");
    }

    @Override
    public int createNewPage() {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'createNewPage'");
    }

    @Override
    public void deletePage(int id) throws InvalidPageIdException {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'deletePage'");
    }

    @Override
    public void updatePage(int id, int startPosition, byte[] data)
            throws InvalidPageIdException, PagePositionOutOfBoundsException, PageDataTooLargeException {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'updatePage'");
    }

    @Override
    public int getInitialPageId() {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'getInitialPageId'");
    }

    
}
