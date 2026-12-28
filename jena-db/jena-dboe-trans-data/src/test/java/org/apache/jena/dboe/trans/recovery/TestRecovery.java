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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.apache.jena.atlas.io.IO;
import org.apache.jena.atlas.logging.LogCtl;
import org.apache.jena.dboe.base.file.BufferChannel;
import org.apache.jena.dboe.base.file.BufferChannelFile;
import org.apache.jena.dboe.base.file.Location;
import org.apache.jena.dboe.sys.SysDB;
import org.apache.jena.dboe.trans.data.TransBlob;
import org.apache.jena.dboe.transaction.txn.ComponentId;
import org.apache.jena.dboe.transaction.txn.Transaction;
import org.apache.jena.dboe.transaction.txn.TransactionCoordinator;
import org.apache.jena.dboe.transaction.txn.TransactionException;
import org.apache.jena.dboe.transaction.txn.TransactionalComponent;
import org.apache.jena.dboe.transaction.txn.TransactionalComponentWrapper;
import org.apache.jena.dboe.transaction.txn.journal.Journal;
import org.apache.jena.dboe.transaction.txn.journal.JournalEntry;
import org.apache.jena.dboe.transaction.txn.journal.JournalEntryType;
import org.apache.jena.query.TxnType;

public class TestRecovery {

    @TempDir
    public Path dir;

    private Path journal;
    private Path data;
    private static String loggerLevel;

    @BeforeAll public static void beforeClass() {
        loggerLevel = LogCtl.getLevel(SysDB.syslog);
        LogCtl.setLevel(SysDB.syslog, "WARNING");
    }
    @AfterAll public static void afterClass() {
        LogCtl.setLevel(SysDB.syslog, loggerLevel);
    }

    @BeforeEach public void before() {
        journal  = dir.resolve("journal.jrnl");
        data  = dir.resolve("blob.data");
    }

    // Fake journal recovery.
    @Test public void recoverBlobFile_1() throws Exception {
        String str = "Hello Journal";
        ComponentId cid = ComponentId.allocLocal();
//        ComponentIdRegistry registry = new ComponentIdRegistry();
//        registry.register(cid, "Blob", 1);

        Location location = Location.create(journal);

        // Write out a journal.
        {
            Journal journal = Journal.create(location);
            journal.write(JournalEntryType.REDO, cid, IO.stringToByteBuffer(str));
            journal.writeJournal(JournalEntry.COMMIT);
            journal.close();
        }

        TransactionCoordinator coord = TransactionCoordinator.create(location);
        BufferChannel chan = BufferChannelFile.create(data);
        try {
            TransBlob tBlob = new TransBlob(cid, chan);
            coord.add(tBlob);
            coord.start();

            ByteBuffer blob = tBlob.getBlob();
            assertNotNull(blob);
            String s = IO.byteBufferToString(blob);
            assertEquals(str,s);
            coord.shutdown();
        } finally {
            chan.close();
        }
    }

    @Test public void recoverBlobFile_2() throws Exception {
        String str1 = "Recovery One";
        String str2 = "Recovery Two";
        ComponentId cid1 = ComponentId.allocLocal();
        ComponentId cid2 = ComponentId.allocLocal();

        Location location = Location.create(journal);

        // Write out a journal for two components.
        {
            Journal journal = Journal.create(location);
            journal.write(JournalEntryType.REDO, cid1, IO.stringToByteBuffer(str1));
            journal.write(JournalEntryType.REDO, cid2, IO.stringToByteBuffer(str2));
            journal.writeJournal(JournalEntry.COMMIT);
            journal.close();
        }

        Journal journal = Journal.create(location);
        BufferChannel chan = BufferChannelFile.create(data);
        try {
            TransBlob tBlob1 = new TransBlob(cid1, chan);
            TransBlob tBlob2 = new TransBlob(cid2, chan);

            TransactionCoordinator coord = new TransactionCoordinator(journal, Arrays.asList(tBlob1, tBlob2));
            coord.start();

            ByteBuffer blob1 = tBlob1.getBlob();
            assertNotNull(blob1);
            String s1 = IO.byteBufferToString(blob1);
            assertEquals(str1,s1);

            ByteBuffer blob2 = tBlob2.getBlob();
            assertNotNull(blob2);
            String s2 = IO.byteBufferToString(blob2);
            assertEquals(str2,s2);

            assertNotEquals(str1,str2);
            coord.shutdown();
        } finally {
            chan.close();
        }
    }

    // The system stopped while writing the journal.

    @Test public void recoverIncompleteTail_partialHeader() throws Exception {
        recoverIncompleteTail(new byte[10]);
    }

    @Test public void recoverIncompleteTail_zeros() throws Exception {
        recoverIncompleteTail(new byte[4096]);
    }

    @Test public void recoverIncompleteTail_garbage() throws Exception {
        byte[] garbage = new byte[100];
        Arrays.fill(garbage, (byte)0x7E);
        recoverIncompleteTail(garbage);
    }

    @Test public void recoverIncompleteTail_partialData() throws Exception {
        // All of the header, some of the data.
        byte[] entry = journalBytes(ComponentId.allocLocal(), "Not committed");
        recoverIncompleteTail(Arrays.copyOf(entry, entry.length-5));
    }

    private void recoverIncompleteTail(byte[] tail) throws Exception {
        ComponentId cid = ComponentId.allocLocal();
        Location location = Location.create(dir);
        writeJournal(location, cid, "Committed", true);
        Files.write(journal, tail, StandardOpenOption.APPEND);
        assertEquals("Committed", recover(location, cid));
        assertEquals(0, Files.size(journal));
    }

    @Test public void recoverIncompleteTail_nothingCommitted() throws Exception {
        ComponentId cid = ComponentId.allocLocal();
        Location location = Location.create(dir);
        writeJournal(location, cid, "Not committed", false);
        Files.write(journal, new byte[10], StandardOpenOption.APPEND);
        assertEquals("", recover(location, cid));
        assertEquals(0, Files.size(journal));
    }

    // Damage to a committed transaction is not an incomplete tail.
    @Test public void recoverDamagedCommit() throws Exception {
        ComponentId cid = ComponentId.allocLocal();
        Location location = Location.create(dir);
        writeJournal(location, cid, "Committed", true);
        byte[] bytes = Files.readAllBytes(journal);
        // In the data of the first entry.
        bytes[20] ^= 0x01;
        Files.write(journal, bytes);
        assertThrows(TransactionException.class, ()->recover(location, cid));
        // Untouched.
        assertEquals(bytes.length, Files.size(journal));
    }

    // Failure during "prepare". Entries already written must not be part of the next commit.
    @Test public void abortDuringPrepare() throws Exception {
        // Fixed ids so that the healthy component is prepared, and writes to the journal,
        // before the failing one. The order is that of the ids in a HashMap.
        ComponentId cid1 = ComponentId.allocLocal(2);
        ComponentId cid2 = ComponentId.allocLocal(3);
        AtomicLong sizeAtFailure = new AtomicLong();
        AtomicBoolean fail = new AtomicBoolean(true);
        Location location = Location.create(dir);
        BufferChannel chan1 = BufferChannelFile.create(data);
        BufferChannel chan2 = BufferChannelFile.create(dir.resolve("blob2.data"));
        try {
            TransBlob tBlob1 = new TransBlob(cid1, chan1);
            TransBlob tBlob2 = new TransBlob(cid2, chan2);
            TransactionalComponent failing = new TransactionalComponentWrapper(tBlob2) {
                @Override
                public ByteBuffer commitPrepare(Transaction transaction) {
                    if ( fail.get() ) {
                        sizeAtFailure.set(journal.toFile().length());
                        throw new TransactionException("Test");
                    }
                    return super.commitPrepare(transaction);
                }
            };
            TransactionCoordinator coord = TransactionCoordinator.create(location);
            coord.add(tBlob1).add(failing);
            coord.start();

            Transaction txn1 = coord.begin(TxnType.WRITE);
            tBlob1.setString("Aborted");
            tBlob2.setString("Aborted");
            assertThrows(TransactionException.class, ()->txn1.commit());
            txn1.abort();
            txn1.end();
            // There was something to remove.
            assertNotEquals(0, sizeAtFailure.get());
            assertEquals(0, Files.size(journal));

            fail.set(false);
            Transaction txn2 = coord.begin(TxnType.WRITE);
            tBlob2.setString("Committed");
            txn2.commit();
            txn2.end();
            assertEquals("", tBlob1.getString());
            assertEquals("Committed", tBlob2.getString());
            coord.shutdown();
        } finally {
            chan1.close();
            chan2.close();
        }
    }

    private static void writeJournal(Location location, ComponentId cid, String str, boolean commit) {
        Journal journal = Journal.create(location);
        journal.write(JournalEntryType.REDO, cid, IO.stringToByteBuffer(str));
        if ( commit )
            journal.writeJournal(JournalEntry.COMMIT);
        journal.sync();
        journal.close();
    }

    private byte[] journalBytes(ComponentId cid, String str) throws Exception {
        Path dir2 = Files.createDirectory(dir.resolve("other"));
        writeJournal(Location.create(dir2), cid, str, false);
        return Files.readAllBytes(dir2.resolve("journal.jrnl"));
    }

    /** Run recovery and return the state of the component. */
    private String recover(Location location, ComponentId cid) {
        BufferChannel chan = BufferChannelFile.create(data);
        TransactionCoordinator coord = TransactionCoordinator.create(location);
        try {
            TransBlob tBlob = new TransBlob(cid, chan);
            coord.add(tBlob);
            coord.start();
            ByteBuffer blob = tBlob.getBlob();
            return blob == null ? null : IO.byteBufferToString(blob);
        } finally {
            coord.shutdown();
            chan.close();
        }
    }
}
