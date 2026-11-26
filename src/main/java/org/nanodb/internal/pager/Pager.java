package org.nanodb.internal.pager;

import org.nanodb.internal.pager.exceptions.PageDataTooLargeException;
import org.nanodb.internal.pager.exceptions.PagePositionOutOfBoundsException;

import java.io.IOException;

import org.nanodb.internal.pager.exceptions.InvalidPageIdException;

public abstract class Pager {
    protected int pageSize;

    public Pager(int pageSize) {
        if (pageSize < 4096) pageSize = 4096;
        this.pageSize = pageSize;
    }

    public int getPageSize() {return pageSize;}

    /**
     * chunkSize will be at least 4kb, if given chunksize is < 4kb, it will be made into 4kb
     * Gets a fixed sized chunk based on its ID.
     * It is the responsibility of the caller to store the ID, except the initial ID.
     * @param id The ID of the chunk. - Must be positive, negative ID will return an empty array
     * @throws InvalidPageIdException ID of Chunk doesn't exist or is deleted
     * @return Contents of the chunk
     */
    public abstract byte[] getPage(int id) throws InvalidPageIdException, IOException;

    /** Reads a page together with a cursor for primitive reads and writes. */
    public Page readPage(int id) throws InvalidPageIdException, IOException {
        return new Page(id, getPage(id));
    }

    /**
     * Creates a new empty chunk, initialized to zeroes
     * @return The Data of the initial chunk
     */
    public abstract int createNewPage();

    /**
     * Deletes an existing chunk
     * @throws InvalidPageIdException ID of chunk doesn't exist or is deleted
     * @param id The ID of the chunk to delete
     */

    public abstract void deletePage(int id) throws InvalidPageIdException;

    /**
     * Updates the data inside the chunk.
     * Will overwrite any existing data inside the chunk.
     * @throws InvalidPageIdException ID of chunk doesn't exist or is deleted
     * @throws PagePositionOutOfBoundsException StartPosition is outside of chunk bounds
     * @throws PageDataTooLargeException Data given writes over the chunk end
     * @param id The ID of the chunk to update
     * @param startPosition 0-indexed byte position to start writing the data
     * @param data Data to write into the chunk
     */
    public abstract void updatePage(int id, int startPosition, byte[] data)
            throws
            InvalidPageIdException,
            PagePositionOutOfBoundsException,
            PageDataTooLargeException
    ;

    /** Stores the whole page, as written through the {@link Page} cursor. */
    public void updatePage(Page page)
            throws
            InvalidPageIdException,
            PagePositionOutOfBoundsException,
            PageDataTooLargeException {
        updatePage(page.getId(), 0, page.getData());
    }


    /**
     * Gets the initial page
     * It is intended for the caller to store IDs of other chunk inside this page
     * @return Contents of the page
     */
    public abstract int getInitialPageId();

    /**
     * Returns the first ID to use
     * @return The ID of the initial chunk
     */
    public byte[] getInitialPage() throws IOException {return getPage(getInitialPageId());};


    /**
     * Starts a unit of work. Every write after this call is applied together
     * when {@link #commit()} succeeds.
     * The default implementation does nothing - stores without durability need no transaction.
     */
    public void begin() {
        // Default implementation does nothing
    }

    /**
     * Makes every write since {@link #begin()} durable.
     * The default implementation does nothing - in-memory stores need no commit.
     * @throws java.io.IOException if an I/O error occurs
     */
    public void commit() throws java.io.IOException {
        // Default implementation does nothing
    }

    /**
     * Closes this pager and releases any associated system resources.
     * The default implementation does nothing.
     * @throws java.io.IOException if an I/O error occurs
     */
    public void close() throws java.io.IOException {
        // Default implementation does nothing - override in subclasses that need cleanup
    }
}
