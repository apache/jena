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

package org.apache.jena.dboe.base.file;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.apache.jena.atlas.RuntimeIOException;

public class TestBinaryDataFileRandomAccess {

    @TempDir Path tempDir;

    @Test public void bad_truncate() {
        Path file = tempDir.resolve("truncate1");
        BinaryDataFileRandomAccess subject = new BinaryDataFileRandomAccess(file.toString());
        subject.open();
        try {
            // Put some thing in the file.
            byte[] block = filled(1024, (byte) 0xAB);
            subject.write(block);
            // Attempt to truncate outside the file.
            assertThrows(RuntimeIOException.class, ()->subject.truncate(2048));
        } finally { subject.close(); }
    }

    @Test public void bad_seek_read() {
        Path file = tempDir.resolve("truncate2");
        BinaryDataFileRandomAccess subject = new BinaryDataFileRandomAccess(file.toString());
        subject.open();
        try {
            byte[] block = filled(1024, (byte) 0xAB);
            subject.write(block);

            byte[] block2 = new byte[10];
            // OK
            subject.read(512, block2);
            // Attempt to read at end of file.
            // OK
            subject.read(1024, block2);

            // Attempt to read starting beyond end of file.
            assertThrows(RuntimeIOException.class, ()->subject.read(2048, block2));

            subject.truncate(512);
            // Now not OK.
            assertThrows(RuntimeIOException.class, ()->subject.read(1024, block2));
        } finally { subject.close(); }
    }

    @Test public void length_not_open() {
        Path path = tempDir.resolve("length-not-open");
        BinaryDataFileRandomAccess raw = new BinaryDataFileRandomAccess(path.toString());
        assertThrows(RuntimeIOException.class, raw::length);
        raw.open();
        try {
            raw.write(filled(16, (byte) 0xAB));
            assertEquals(16L, raw.length());
        } finally {
            raw.close();
        }
        assertThrows(RuntimeIOException.class, raw::length);

        BinaryDataFile buffered = new BinaryDataFileWriteBuffered(raw);
        assertThrows(RuntimeIOException.class, buffered::length);
        buffered.open();
        try {
            assertEquals(16L, buffered.length());
        } finally {
            buffered.close();
        }
        assertThrows(RuntimeIOException.class, buffered::length);
    }

    @Test public void length_lifecycle() throws IOException {
        Path path = tempDir.resolve("length-lifecycle");
        Files.write(path, filled(128, (byte) 0x11));

        BinaryDataFileRandomAccess subject = new BinaryDataFileRandomAccess(path.toString());
        subject.open();
        try {
            assertEquals(128L, subject.length());

            long pos1 = subject.write(filled(64, (byte) 0x22));
            assertEquals(128L, pos1);
            assertEquals(192L, subject.length());
            assertEquals(192L, Files.size(path));

            // Switch to read mode, then back to write mode.
            byte[] buf = new byte[16];
            assertEquals(16, subject.read(0, buf));
            assertEquals(192L, subject.length());

            long pos2 = subject.write(filled(32, (byte) 0x33));
            assertEquals(192L, pos2);
            assertEquals(224L, subject.length());
            assertEquals(224L, Files.size(path));

            subject.sync();
            assertEquals(224L, subject.length());

            subject.truncate(100);
            assertEquals(100L, subject.length());
            assertEquals(100L, Files.size(path));

            // Read then write after truncate.
            assertEquals(16, subject.read(0, buf));
            long pos3 = subject.write(filled(20, (byte) 0x44));
            assertEquals(100L, pos3);
            assertEquals(120L, subject.length());
            assertEquals(120L, Files.size(path));

            // Failed truncates must not change tracked length.
            assertThrows(RuntimeIOException.class, () -> subject.truncate(500));
            assertEquals(120L, subject.length());
            assertThrows(RuntimeIOException.class, () -> subject.truncate(-1));
            assertEquals(120L, subject.length());
        } finally {
            subject.close();
        }

        assertThrows(RuntimeIOException.class, subject::length);

        // Reopen must re-read persisted file length.
        subject.open();
        try {
            assertEquals(120L, subject.length());
        } finally {
            subject.close();
        }
    }

    @Test public void length_uses_write_position_without_raf_length() throws IOException {
        Path path = tempDir.resolve("length-cached");
        Files.write(path, filled(50, (byte) 0x22));

        AtomicInteger rafLengthCalls = new AtomicInteger();
        BinaryDataFileRandomAccess raw = new BinaryDataFileRandomAccess(path.toString()) {
            @Override
            public void open() {
                super.open();
                try {
                    file.close();
                    file = new RandomAccessFile(path.toFile(), "rw") {
                        @Override
                        public long length() throws IOException {
                            rafLengthCalls.incrementAndGet();
                            return super.length();
                        }
                    };
                } catch (IOException ex) {
                    throw new RuntimeIOException(ex);
                }
            }
        };

        BinaryDataFile buffered = new BinaryDataFileWriteBuffered(raw);
        buffered.open();
        try {
            assertEquals(50L, buffered.length());
            assertEquals(50L, raw.length());
            assertEquals(0, rafLengthCalls.get());

            // Buffered writes call other.length() on every write.
            byte[] chunk = filled(16, (byte) 0x55);
            for ( int i = 0 ; i < 10 ; i++ ) {
                long pos = buffered.write(chunk);
                assertEquals(50L + i * 16L, pos);
            }
            assertEquals(210L, buffered.length());
            assertEquals(50L, raw.length());
            assertEquals(0, rafLengthCalls.get());

            // Reading flushes the buffer and switches to read mode.
            byte[] readBuf = new byte[16];
            assertEquals(16, buffered.read(50, readBuf));
            assertEquals(210L, buffered.length());
            assertEquals(210L, raw.length());
            assertEquals(0, rafLengthCalls.get());

            // Writing switches back to write mode.
            assertEquals(210L, buffered.write(filled(30, (byte) 0x66)));
            assertEquals(240L, buffered.length());
            assertEquals(210L, raw.length());
            assertEquals(0, rafLengthCalls.get());

            // Truncate within buffer, then into underlying file.
            buffered.truncate(225);
            assertEquals(225L, buffered.length());
            assertEquals(210L, raw.length());
            buffered.truncate(100);
            assertEquals(100L, buffered.length());
            assertEquals(100L, raw.length());

            buffered.sync();
            assertEquals(100L, buffered.length());
            assertEquals(100L, Files.size(path));
            assertEquals(0, rafLengthCalls.get());
        } finally {
            buffered.close();
        }

        assertThrows(RuntimeIOException.class, buffered::length);
        assertThrows(RuntimeIOException.class, raw::length);

        buffered.open();
        try {
            assertEquals(100L, buffered.length());
            assertEquals(100L, raw.length());
            assertEquals(0, rafLengthCalls.get());
        } finally {
            buffered.close();
        }
    }


    private static byte[] filled(int size, byte v) {
        byte[] b = new byte[size];
        Arrays.fill(b, v);
        return b;
    }


}
//
//    private static final String FILE = "target/test-bdfra-truncate-writepos";
//
//    private BinaryDataFile file;
//
//    @BeforeEach public void before() {
//        FileOps.delete(FILE);
//        file = new BinaryDataFileRandomAccess(FILE);
//        file.open();
//    }
//
//    @AfterEach public void after() {
//        file.close();
//        FileOps.delete(FILE);
//    }
//
//    /**
//     * truncate() then write() (no intervening read) — file must contain only
//     * the written bytes up to the new length.
//     */
//    @Test public void truncate_then_write_no_gap() {
//        byte[] block = filled(300 * 1024, (byte) 0xAB);
//        file.write(block);
//        assertEquals(300 * 1024L, file.length());
//
//        file.truncate(100 * 1024);
//        assertEquals(100 * 1024L, file.length());
//
//        byte[] tail = filled(100, (byte) 0xCD);
//        long writtenAt = file.write(tail);
//        assertEquals(100 * 1024L, writtenAt,
//                "write() after truncate() must start at the truncated length, not at a stale writePosition");
//        assertEquals(100 * 1024L + 100, file.length());
//
//        assertNoZeroRun(FILE);
//    }
//
//    /**
//     * truncate() then read() then write() — the read flips the internal
//     * readMode flag, so the subsequent write goes through switchToWriteMode
//     * and seeks to the stored writePosition. Without the fix, that position
//     * is stale and writes past the truncated EOF, zero-filling the gap.
//     */
//    @Test public void truncate_then_read_then_write_no_gap() {
//        byte[] block = filled(300 * 1024, (byte) 0xAB);
//        file.write(block);
//
//        file.truncate(100 * 1024);
//        assertEquals(100 * 1024L, file.length());
//
//        byte[] sample = new byte[16];
//        file.read(0, sample);
//
//        byte[] tail = filled(100, (byte) 0xCD);
//        long writtenAt = file.write(tail);
//        assertEquals(100 * 1024L, writtenAt,
//                "write() after truncate()+read() must start at the truncated length, not at a stale writePosition");
//        assertEquals(100 * 1024L + 100, file.length());
//
//        assertNoZeroRun(FILE);
//    }
//
//    private static byte[] filled(int size, byte v) {
//        byte[] b = new byte[size];
//        Arrays.fill(b, v);
//        return b;
//    }
//
//    /**
//     * Fail the enclosing test if the on-disk file contains a contiguous run
//     * of zero bytes of length >= 16. The source blocks are all 0xAB/0xCD so
//     * any zero byte is evidence of filesystem zero-fill past a stale seek.
//     */
//    private static void assertNoZeroRun(String path) {
//        try (RandomAccessFile raf = new RandomAccessFile(path, "r")) {
//            long total = raf.length();
//            byte[] buf = new byte[(int) total];
//            raf.readFully(buf);
//            int runStart = -1;
//            int runLen = 0;
//            for (int i = 0; i < buf.length; i++) {
//                if (buf[i] == 0) {
//                    if (runStart < 0) { runStart = i; runLen = 1; }
//                    else runLen++;
//                } else {
//                    if (runLen >= 16) {
//                        assertTrue(false,
//                                "Zero-byte run of " + runLen + " bytes starting at offset " + runStart
//                                        + " indicates a filesystem zero-fill (stale writePosition after truncate).");
//                    }
//                    runStart = -1;
//                    runLen = 0;
//                }
//            }
//            if (runLen >= 16) {
//                assertTrue(false,
//                        "Zero-byte run of " + runLen + " bytes at end of file starting at offset " + runStart);
//            }
//        } catch (IOException ex) {
//            throw new RuntimeException(ex);
//        }
//    }
//}
