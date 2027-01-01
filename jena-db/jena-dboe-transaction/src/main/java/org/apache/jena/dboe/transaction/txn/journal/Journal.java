/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 *
 *   SPDX-License-Identifier: Apache-2.0
 */

package org.apache.jena.dboe.transaction.txn.journal;

import static org.apache.jena.dboe.sys.SysDB.SizeOfInt;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Iterator;
import java.util.zip.Adler32;

import org.apache.jena.atlas.iterator.IteratorSlotted;
import org.apache.jena.atlas.lib.ByteBufferLib;
import org.apache.jena.atlas.lib.Closeable;
import org.apache.jena.atlas.lib.FileOps;
import org.apache.jena.atlas.lib.Sync;
import org.apache.jena.dboe.base.file.BufferChannel;
import org.apache.jena.dboe.base.file.BufferChannelFile;
import org.apache.jena.dboe.base.file.BufferChannelMem;
import org.apache.jena.dboe.base.file.Location;
import org.apache.jena.dboe.sys.Names;
import org.apache.jena.dboe.transaction.txn.ComponentId;
import org.apache.jena.dboe.transaction.txn.PrepareState;
import org.apache.jena.dboe.transaction.txn.TransactionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A transaction journal.
* The journal is append-only for writes, with truncation of the file
* every so often. It is read during recovery.
* The size of entries depends on per-component redo/undo records;
* the control records like COMMIT are quite small.
* Entries have a CRC to ensure that part-entries are not acted on.
*/

public final
class Journal implements Sync, Closeable
{
    private static final boolean LOGGING = false;
    private static Logger log = LoggerFactory.getLogger(Journal.class);

    private static boolean logging() {
        return LOGGING && log.isInfoEnabled();
    }

    private static void log(String fmt, Object...args) {
        if ( ! logging() )
            return;
        log.info(String.format(fmt, args));
    }

    private BufferChannel channel;
    private long position;
    private final Location location;
    private long journalWriteStart = -1;
    private boolean journalWriteEnded = false;

    // Header: fixed, inc CRC
    //   length of data             4 bytes
    //   CRC of whole entry.        4 bytes
    //   entry type                 4 bytes (1 byte and 3 alignment)
    //   component                  16 bytes (fixed??)
    // Data area : variable
    //   Bytes

    private static final int posnLength     = 0;
    private static final int posnCRC        = posnLength + SizeOfInt;
    private static final int posnEntry      = posnCRC    + SizeOfInt;
    private static final int posnComponent  = posnEntry  + SizeOfInt;
    // Start of the component data area.
    private static final int posnData       = posnComponent  + ComponentId.SIZE;

    // Currently, the header is fixed size so this is the size.
    private static int HeaderLen            = posnData-posnLength;

    private ByteBuffer header    = ByteBuffer.allocate(HeaderLen);

    public static boolean exists(Location location) {
        if ( location.isMemUnique() )
            return false;
        if ( location.isMem() )
            return location.exists(Names.journalFile);
        return FileOps.exists(journalFilename(location));
    }

    public static Journal create(BufferChannel chan) {
        return new Journal(chan, null);
    }

    public static Journal create(Location location) {
        return new Journal(location);
    }

    private static String journalFilename(Location location) {
        return location.absolute(Names.journalFile);
    }

    private Journal(Location location) {
        this(openFromLocation(location), location);
    }

    private Journal(BufferChannel chan, Location location) {
        this.channel = chan;
        this.position = 0;
        this.location = location;
    }

    /**
     * Forced reopen - Thread.interrupt causes java to close file.
     * Attempt to close, open, and position.
     */
    public void reopen() {
        if ( location == null )
            // Can't reopen.
            return;
        if ( channel != null ) {
            try { channel.close(); }
            catch (Exception ex) { /*ignore*/ }
        }
        channel = openFromLocation(location);
        long posn = writeStartPosn();
        if ( posn >= 0 ) {
            truncate(posn);
            position = posn;
            sync();
        } else {
            position = channel.size();
        }
        writeReset();
    }

    private static BufferChannel openFromLocation(Location location) {
        String channelName = journalFilename(location);
        if ( location.isMem() )
            return BufferChannelMem.create(channelName);
        else
            return BufferChannelFile.create(channelName);
    }

    // synchronized : excessive?
    // Given the calling context, we know it's thread safe.

    synchronized public long writeJournal(JournalEntry entry) {
        long posn = write(entry.getType(), entry.getComponentId(), entry.getByteBuffer());

        if ( entry.getPosition() < 0 ) {
            entry.setPosition(posn);
            entry.setEndPosition(position);
        }
        return posn;
    }

//    /** Write an entry and return its location in the journal */
//    synchronized public void write(List<PrepareState> prepareStates) {
//        prepareStates.forEach(this::write);
//    }

    public long write(PrepareState prepareState) {
        return write(JournalEntryType.REDO, prepareState.getComponent(), prepareState.getData());
    }

    /** Write an entry and return it's location in the journal */
    synchronized public long write(JournalEntryType type, ComponentId componentId, ByteBuffer buffer) {
        // Check buffer set right.
        if ( LOGGING ) {
            log("write@%-3d >> %s %s %s", position, type.name(),
                componentId == null ? "<null>" : componentId.label(),
                buffer == null ? "<null>" : ByteBufferLib.details(buffer));
        }

        long posn = position;
        int len = -1;
        int bufferLimit = -1;
        int bufferPosition = -1;
        if ( buffer != null ) {
            bufferLimit = buffer.limit();
            bufferPosition = buffer.position();
            buffer.rewind();
            len = buffer.remaining();
        }

        header(type, componentId, buffer);
        if ( LOGGING )
            log("write@    -- crc = %s", Integer.toHexString(header.getInt(posnCRC)) );
        channel.write(header);
        if ( len > 0 ) {
            channel.write(buffer);
            buffer.position(bufferPosition);
            buffer.limit(bufferLimit);
        }
        position += HeaderLen + Math.max(len, 0);
        if ( LOGGING )
            log("write@%-3d << %s", position, componentId.label());

        if ( len > 0 ) {
            buffer.position(bufferPosition);
            buffer.limit(bufferLimit);
        }

        return posn;
    }

    /** Fill in the header for an entry, including the CRC. The buffer is unchanged. */
    private ByteBuffer header(JournalEntryType type, ComponentId componentId, ByteBuffer buffer) {
        // Header: (length/4, crc/4, entry/4, component/16)
        int len = ( buffer == null ) ? -1 : buffer.remaining();
        header.clear();
        header.putInt(len);
        header.putInt(0); // Set CRC to zero
        header.putInt(type.id);
        header.put(componentId.getBytes());
        header.flip();
        // Need to put CRC in before writing.
        Adler32 adler = new Adler32();
        adler.update(header.array());
        if ( len > 0 ) {
            adler.update(buffer);
            buffer.rewind();
        }
        header.putInt(posnCRC, (int)adler.getValue());
        return header;
    }

    synchronized public JournalEntry readJournal(long id) {
        return _readJournal(id);
    }

    private JournalEntry _readJournal(long id) {
        long x = channel.position();
        if ( x != id )
            channel.position(id);
        JournalEntry entry = _read();
        long x2 = channel.position();
        entry.setPosition(id);
        entry.setEndPosition(x2);
        if ( x != id )
            channel.position(x);
        return entry;
    }

    // -- Journal write cycle used during Transaction.writerPrepareCommit.

    public void startWrite() {
        journalWriteStart = this.position;
        journalWriteEnded = false;
    }

    public long writeStartPosn() { return journalWriteStart; }

    /** The commit record is durable. From here on, the journal entries must not be removed by {@link #abortWrite}. */
    public void commitWrite() {
        journalWriteStart = -1;
        journalWriteEnded = true;
    }

    // Idempotent. Safe to call multiple times and after commit (when it has no effect).
    public void abortWrite() {
        if ( !journalWriteEnded && journalWriteStart >= 0 && channel.size() > journalWriteStart ) {
            truncate(journalWriteStart);
            sync();
        }
        journalWriteEnded = true;
    }

    public void endWrite() {
        if ( ! journalWriteEnded )
            abortWrite();
        writeReset();
    }

    private void writeReset() {
        journalWriteStart = -1;
        journalWriteEnded = false;
    }
    // -- Journal write cycle.


    // read one entry at the channel position.
    // Move position to end of read.
    private JournalEntry _read() {
        long start = channel.position();
        if ( LOGGING ) {
            log("read@%-3d >>", channel.position());
        }

        header.clear();
        int lenRead = channel.read(header);
        if ( lenRead == -1 ) {
            // probably broken file.
            throw new JournalTailException(start, "Read off the end of a journal file");
            // return null;
        }
        if ( lenRead != header.capacity() )
            throw new JournalTailException(start, "Partial read of journal file");

        header.rewind();
        // Header: (length/4, crc/4, entry/4, component/16)
        int len = header.getInt();
        if ( len > channel.size() - channel.position() )
            throw new JournalTailException(start, "Partial journal entry: "+len+" bytes expected");
        int checksum = header.getInt();
        header.putInt(posnCRC, 0);
        int entryType = header.getInt();
        byte[] bytes = new byte[ComponentId.SIZE];
        header.get(bytes);
        ComponentId component = ComponentId.create(null, bytes);

        Adler32 adler = new Adler32();
        adler.update(header.array());

        ByteBuffer bb = null;
        if ( len > 0 ) {
            bb = ByteBuffer.allocate(len);
            lenRead = channel.read(bb);
            if ( lenRead != len )
                throw new JournalTailException(start, "Failed to read the journal entry data: wanted " + len + " bytes, got " + lenRead);
            bb.rewind();
            adler.update(bb);
            bb.rewind();
        }

        int crc = (int)adler.getValue();
        if ( checksum != crc )
            throw new JournalTailException(start, "Checksum error reading from the Journal. "+Integer.toHexString(checksum)+" / "+Integer.toHexString(crc));

        JournalEntryType type = JournalEntryType.type(entryType);
        JournalEntry entry = new JournalEntry(type, component, bb);
        if ( LOGGING )
            log("read@%-3d >> %s", channel.position(), entry);
        return entry;
    }

    /**
     * Iterator of entries from current point in Journal, going forward. Must be
     * JournalEntry aligned at start.
     */
    private class IteratorEntries extends IteratorSlotted<JournalEntry> {
        JournalEntry slot = null;
        final long   endPoint;
        long         iterPosn;

        public IteratorEntries(long startPosition) {
            iterPosn = startPosition;
            endPoint = channel.size();
        }

        @Override
        protected JournalEntry moveToNext() {
            // synchronized necessary? Outer policy is single thread?
            synchronized (Journal.this) {
                if ( iterPosn >= endPoint )
                    return null;
                JournalEntry e = _readJournal(iterPosn);
                iterPosn = e.getEndPosition();
                return e;
            }
        }

        @Override
        protected boolean hasMore() {
            return iterPosn < endPoint;
        }
    }

    public Iterator<JournalEntry> entries() {
        return new IteratorEntries(0);
    }

    /** Test whether an exception came from reading an incomplete final transaction. */
    public boolean isUnreadableTail(TransactionException ex) {
        return ex instanceof JournalTailException tail && ! containsCommit(tail.getPosition());
    }

    /**
     * Test whether there is a commit record at or after a position,
     * looking at every byte offset because the entries can not be read.
     */
    synchronized private boolean containsCommit(long startPosition) {
        ByteBuffer commit = header(JournalEntry.COMMIT.getType(), JournalEntry.COMMIT.getComponentId(), null);
        byte[] pattern = Arrays.copyOf(commit.array(), HeaderLen);
        int size = (int)Math.min(Integer.MAX_VALUE-8, channel.size()-startPosition);
        ByteBuffer bytes = ByteBuffer.allocate(size);
        while ( bytes.hasRemaining() ) {
            if ( channel.read(bytes, startPosition+bytes.position()) <= 0 )
                break;
        }
        int limit = bytes.position()-HeaderLen;
        for ( int i = 0 ; i <= limit ; i++ ) {
            if ( Arrays.equals(bytes.array(), i, i+HeaderLen, pattern, 0, HeaderLen) )
                return true;
        }
        return false;
    }

    synchronized public Iterator<JournalEntry> entries(long startPosition) {
        return new IteratorEntries(startPosition);
    }

    @Override
    public void sync()  { channel.sync(); }

    @Override
    public void close() {
        writeReset();
        channel.close();
    }

    public long size()  { return channel.size(); }

    public boolean isEmpty()  { return channel.size() == 0; }

    public void truncate(long size) {
        channel.truncate(size);
        position = Math.min(position, size);
    }

    public void reset() {
        truncate(0);
        sync();
    }

    public long position() { return channel.position(); }

//    public void position(long posn) { channel.position(posn); }
//    public void append()    { position(size()); }

    public Location getLocation() { return location; }

    public String getFilename() { return channel.getFilename(); }
}
