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

package org.apache.jena.dboe.trans.recovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.apache.jena.atlas.logging.LogCtl;
import org.apache.jena.dboe.base.block.BlockMgr;
import org.apache.jena.dboe.base.block.BlockMgrFactory;
import org.apache.jena.dboe.base.block.BlockMgrWrapper;
import org.apache.jena.dboe.base.block.FileMode;
import org.apache.jena.dboe.base.file.*;
import org.apache.jena.dboe.index.testlib.IndexTestLib;
import org.apache.jena.dboe.sys.SysDB;
import org.apache.jena.dboe.test.RecordLib;
import org.apache.jena.dboe.trans.bplustree.BPlusTree;
import org.apache.jena.dboe.trans.bplustree.BPlusTreeFactory;
import org.apache.jena.dboe.trans.bplustree.BPlusTreeParams;
import org.apache.jena.dboe.trans.data.TransBinaryDataFile;
import org.apache.jena.dboe.transaction.txn.*;
import org.apache.jena.dboe.transaction.txn.journal.Journal;
import org.apache.jena.query.TxnType;

/**
 * A commit only syncs, journals and writes the state of the components that the
 * transaction changed.
 */
public class TestUnchangedComponents {

    private static final int TREE_A = 2;
    private static final int TREE_B = 3;
    private static final int DATA   = 4;

    @TempDir
    public Path dir;

    private static String loggerLevel;
    private final List<Database> opened = new ArrayList<>();

    @BeforeAll public static void beforeClass() {
        loggerLevel = LogCtl.getLevel(SysDB.syslog);
        LogCtl.setLevel(SysDB.syslog, "WARNING");
    }

    @AfterAll public static void afterClass() {
        LogCtl.setLevel(SysDB.syslog, loggerLevel);
    }

    private Path db;

    @BeforeEach public void before() throws IOException {
        db = Files.createDirectory(dir.resolve("db"));
    }

    @AfterEach public void after() {
        opened.forEach(Database::close);
        opened.clear();
    }

    // ---- Nothing changed

    @Test public void emptyWriteTransaction() {
        Database d = populated();
        d.write(()->{});
        d.assertWritten();
    }

    @Test public void updatesWithNoEffect() {
        Database d = populated();
        d.write(()->{
            IndexTestLib.add(d.treeA, 1, 2);
            IndexTestLib.delete(d.treeB, 99);
        });
        d.assertWritten();
    }

    @Test public void abortedWriterThenNoChange() {
        Database d = populated();
        Transaction txn = d.coord.begin(TxnType.WRITE);
        IndexTestLib.add(d.treeA, 50, 51, 52, 53, 54, 55);
        d.append("Aborted");
        txn.abort();
        txn.end();
        d.reset();
        d.write(()->{});
        d.assertWritten();

        Database d2 = d.reopen();
        d2.assertContents(new int[] {1, 2, 3}, new int[] {4, 5}, "Start");
    }

    // ---- Some components changed

    @Test public void oneTreeChanged() {
        Database d = populated();
        d.write(()->IndexTestLib.add(d.treeA, 10));
        d.assertWritten(TREE_A);
    }

    @Test public void onlyDataFileChanged() {
        Database d = populated();
        d.write(()->d.append("More"));
        d.assertWritten(DATA);

        Database d2 = d.reopen();
        d2.assertContents(new int[] {1, 2, 3}, new int[] {4, 5}, "StartMore");
    }

    @Test public void promotedTransaction() {
        Database d = populated();
        Transaction txn = d.coord.begin(TxnType.READ_PROMOTE);
        txn.promote();
        IndexTestLib.add(d.treeB, 6);
        txn.commit();
        txn.end();
        d.assertWritten(TREE_B);

        Database d2 = d.reopen();
        d2.assertContents(new int[] {1, 2, 3}, new int[] {4, 5, 6}, "Start");
    }

    @Test public void mixedChangesPersist() {
        Database d = populated();
        d.write(()->{
            IndexTestLib.add(d.treeA, 10);
            d.append("-A");
        });
        d.assertWritten(TREE_A, DATA);
        d.reset();
        d.write(()->IndexTestLib.delete(d.treeB, 4));
        d.assertWritten(TREE_B);

        Database d2 = d.reopen();
        d2.assertContents(new int[] {1, 2, 3, 10}, new int[] {5}, "Start-A");
    }

    // Splits, then merges and reduction of the root.
    @Test public void structuralChangesPersist() {
        int[] many = IntStream.range(10, 210).toArray();
        Database d = populated();
        d.write(()->IndexTestLib.add(d.treeA, many));
        d.assertWritten(TREE_A);

        Database d2 = d.reopen();
        d2.read(()->assertEquals(many.length+3, d2.treeA.size()));
        d2.write(()->{
            IndexTestLib.delete(d2.treeA, many);
            IndexTestLib.delete(d2.treeA, 1, 2, 3);
        });
        d2.assertWritten(TREE_A);

        Database d3 = d2.reopen();
        d3.assertContents(new int[] {}, new int[] {4, 5}, "Start");
        d3.write(()->d3.treeA.clear());
        d3.assertWritten();
    }

    // ---- Recovery

    // The system stopped after the commit point and before any component wrote its state.
    // Changed components come from the journal, the others from their state files.
    @Test public void recoverMixedChanges() {
        Database d = populated();
        Path crash = d.snapshotAtCommit();
        d.write(()->{
            IndexTestLib.add(d.treeA, 10);
            d.append("-A");
        });
        assertEquals(Set.of(TREE_A, DATA), journalled(crash));

        Database recovered = open(crash);
        recovered.assertContents(new int[] {1, 2, 3, 10}, new int[] {4, 5}, "Start-A");
    }

    @Test public void recoverNoChanges() {
        Database d = populated();
        Path crash = d.snapshotAtCommit();
        d.write(()->{});
        assertEquals(Set.of(), journalled(crash));

        Database recovered = open(crash);
        recovered.assertContents(new int[] {1, 2, 3}, new int[] {4, 5}, "Start");
    }

    // A failed "prepare" after some components have written journal entries.
    // Those entries must not be replayed with a later commit that does not
    // change the same components.
    @Test public void recoverAfterFailedPrepare() {
        Database d = populated();
        Transaction txn = d.coord.begin(TxnType.WRITE);
        IndexTestLib.add(d.treeA, 50);
        IndexTestLib.add(d.treeB, 60);
        // TREE_A is prepared, and journalled, before TREE_B.
        d.failPrepare = TREE_B;
        assertThrows(TransactionException.class, txn::commit);
        txn.abort();
        txn.end();
        d.failPrepare = -1;

        Path crash = d.snapshotAtCommit();
        d.write(()->IndexTestLib.add(d.treeB, 6));
        assertEquals(Set.of(TREE_B), journalled(crash));

        Database recovered = open(crash);
        recovered.assertContents(new int[] {1, 2, 3}, new int[] {4, 5, 6}, "Start");
    }

    // ----

    private Database open(Path path) {
        Database d = new Database(path);
        opened.add(d);
        return d;
    }

    /** A database with some contents, with the counters reset. */
    private Database populated() {
        Database d = open(db);
        d.write(()->{
            IndexTestLib.add(d.treeA, 1, 2, 3);
            IndexTestLib.add(d.treeB, 4, 5);
            d.append("Start");
        });
        d.reset();
        return d;
    }

    /** The component ids with an entry in the journal */
    private Set<Integer> journalled(Path path) {
        try {
            Path copy = Files.createTempDirectory(dir, "journal");
            Files.copy(path.resolve("journal.jrnl"), copy.resolve("journal.jrnl"));
            Journal journal = Journal.create(Location.create(copy));
            Set<Integer> ids = new TreeSet<>();
            journal.entries().forEachRemaining(entry->{
                for ( int i : new int[] {TREE_A, TREE_B, DATA} ) {
                    if ( ComponentId.allocLocal(i).equals(entry.getComponentId()) )
                        ids.add(i);
                }
            });
            journal.close();
            return ids;
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    /** Two B+Trees and a data file, counting what a commit does to each of them. */
    private class Database {
        final Path path;
        final TransactionCoordinator coord;
        final BPlusTree treeA;
        final BPlusTree treeB;
        final TransBinaryDataFile data;

        private final Set<Integer> journalled  = new TreeSet<>();
        private final Set<Integer> stateWrites = new TreeSet<>();
        private final Set<Integer> synced      = new TreeSet<>();

        int failPrepare = -1;
        private Path snapshot = null;
        private boolean closed = false;

        Database(Path path) {
            this.path = path;
            coord = TransactionCoordinator.create(Location.create(path));
            treeA = tree(TREE_A, "A");
            treeB = tree(TREE_B, "B");
            data = dataFile(DATA, "D");
            coord.add(recording(treeA)).add(recording(treeB)).add(recording(data));
            coord.start();
            reset();
        }

        private BPlusTree tree(int id, String name) {
            FileSet fs = new FileSet(Location.create(path), name);
            BPlusTreeParams params = new BPlusTreeParams(3, RecordLib.TestRecordLength, 0);
            // Small blocks so that there are splits, a power of two for memory mapping.
            int blockSize = Integer.highestOneBit(params.getCalcBlockSize()-1) << 1;
            return BPlusTreeFactory.create(ComponentId.allocLocal(id), params,
                                           counting(id, FileFactory.createBufferChannel(fs, "state")),
                                           counting(id, BlockMgrFactory.create(fs, "nodes", FileMode.mapped, blockSize, 10, 10)),
                                           counting(id, BlockMgrFactory.create(fs, "records", FileMode.mapped, blockSize, 10, 10)));
        }

        private TransBinaryDataFile dataFile(int id, String name) {
            FileSet fs = new FileSet(Location.create(path), name);
            BinaryDataFile file = new BinaryDataFileWrapper(FileFactory.createBinaryDataFile(fs, "data")) {
                @Override public void sync() {
                    synced.add(id);
                    super.sync();
                }
            };
            return new TransBinaryDataFile(file, ComponentId.allocLocal(id),
                                           counting(id, FileFactory.createBufferChannel(fs, "state")));
        }

        private BlockMgr counting(int id, BlockMgr blockMgr) {
            return new BlockMgrWrapper(blockMgr) {
                @Override public void sync() {
                    synced.add(id);
                    super.sync();
                }
            };
        }

        private BufferChannel counting(int id, BufferChannel channel) {
            return new CountingBufferChannel(channel, ()->stateWrites.add(id));
        }

        private TransactionalComponent recording(TransactionalComponent component) {
            return new TransactionalComponentWrapper(component) {
                private final int id = component == treeA ? TREE_A : component == treeB ? TREE_B : DATA;

                @Override public ByteBuffer commitPrepare(Transaction transaction) {
                    if ( failPrepare == id )
                        throw new TransactionException("Test");
                    ByteBuffer bytes = super.commitPrepare(transaction);
                    if ( bytes != null )
                        journalled.add(id);
                    return bytes;
                }

                @Override public void commit(Transaction transaction) {
                    // The first "commit" call is just after the commit point.
                    if ( snapshot != null ) {
                        copyDatabase(path, snapshot);
                        snapshot = null;
                    }
                    super.commit(transaction);
                }
            };
        }

        /** Arrange to copy the database, as it is on disk, at the next commit point. */
        Path snapshotAtCommit() {
            snapshot = dir.resolve("crash");
            return snapshot;
        }

        void reset() {
            journalled.clear();
            stateWrites.clear();
            synced.clear();
        }

        /** Assert which components were journalled, synced and had their state written. */
        void assertWritten(Integer... ids) {
            Set<Integer> expected = Set.of(ids);
            assertEquals(expected, journalled, "Journal entries");
            assertEquals(expected, stateWrites, "State writes");
            assertEquals(expected, synced, "Syncs");
        }

        void write(Runnable action) {
            Transaction txn = coord.begin(TxnType.WRITE);
            action.run();
            txn.commit();
            txn.end();
        }

        void read(Runnable action) {
            Transaction txn = coord.begin(TxnType.READ);
            action.run();
            txn.end();
        }

        void append(String string) {
            data.write(string.getBytes(StandardCharsets.UTF_8));
        }

        void assertContents(int[] a, int[] b, String string) {
            read(()->{
                IndexTestLib.testIndexContents(treeA, a);
                IndexTestLib.testIndexContents(treeB, b);
                byte[] bytes = new byte[(int)data.length()];
                if ( bytes.length > 0 )
                    data.read(0, bytes);
                assertEquals(string, new String(bytes, StandardCharsets.UTF_8));
            });
        }

        Database reopen() {
            close();
            return open(path);
        }

        void close() {
            if ( closed )
                return;
            closed = true;
            coord.shutdown();
            treeA.close();
            treeB.close();
            data.close();
        }
    }

    private static void copyDatabase(Path src, Path dst) {
        try ( var files = Files.list(src) ) {
            Files.createDirectory(dst);
            for ( Path file : files.toList() )
                Files.copy(file, dst.resolve(file.getFileName()));
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    /** Call an action on every write. */
    private static class CountingBufferChannel implements BufferChannel {
        private final BufferChannel other;
        private final Runnable onWrite;

        CountingBufferChannel(BufferChannel other, Runnable onWrite) {
            this.other = other;
            this.onWrite = onWrite;
        }

        @Override public BufferChannel duplicate()                  { return new CountingBufferChannel(other.duplicate(), onWrite); }
        @Override public long position()                            { return other.position(); }
        @Override public void position(long pos)                    { other.position(pos); }
        @Override public int read(ByteBuffer buffer)                { return other.read(buffer); }
        @Override public int read(ByteBuffer buffer, long loc)      { return other.read(buffer, loc); }
        @Override public int write(ByteBuffer buffer)               { onWrite.run(); return other.write(buffer); }
        @Override public int write(ByteBuffer buffer, long loc)     { onWrite.run(); return other.write(buffer, loc); }
        @Override public void truncate(long size)                   { other.truncate(size); }
        @Override public long size()                                { return other.size(); }
        @Override public boolean isEmpty()                          { return other.isEmpty(); }
        @Override public String getLabel()                          { return other.getLabel(); }
        @Override public String getFilename()                       { return other.getFilename(); }
        @Override public void sync()                                { other.sync(); }
        @Override public void close()                               { other.close(); }
    }
}
