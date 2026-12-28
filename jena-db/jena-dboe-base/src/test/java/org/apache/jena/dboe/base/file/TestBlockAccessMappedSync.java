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

import java.io.IOException;
import java.nio.file.Path;

import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

import org.apache.commons.lang3.SystemUtils;
import org.apache.jena.dboe.base.block.Block;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Which calls to {@link BlockAccessMapped#sync} also call {@code FileChannel.force}.
 * Observed through the JDK's "jdk.FileForce" flight recorder event.
 */
public class TestBlockAccessMappedSync {
    private static final int BlockSize = 1024;

    @TempDir Path dir;

    @Test
    public void fileForceWithDirtySegment() throws IOException {
        BlockAccess file = new BlockAccessMapped(dir.resolve("dirty").toString(), BlockSize);
        try {
            write(file);
            // On Linux, forcing the mapped segment is sufficient.
            assertEquals(SystemUtils.IS_OS_LINUX ? 0 : 1, countFileForce(file));
        } finally { file.close(); }
    }

    @Test
    public void fileForceWithNoDirtySegment() throws IOException {
        BlockAccess file = new BlockAccessMapped(dir.resolve("clean").toString(), BlockSize);
        try {
            write(file);
            file.sync();
            assertEquals(1, countFileForce(file));
        } finally { file.close(); }
    }

    private static void write(BlockAccess file) {
        Block block = file.allocate(BlockSize);
        block.getByteBuffer().putLong(0, 1234L);
        file.write(block);
    }

    /** Number of FileChannel.force calls made by this thread during sync(). */
    private long countFileForce(BlockAccess file) throws IOException {
        Path dump = dir.resolve("sync.jfr");
        try ( Recording recording = new Recording() ) {
            recording.enable("jdk.FileForce").withoutThreshold();
            recording.start();
            file.sync();
            recording.stop();
            recording.dump(dump);
        }
        long thread = Thread.currentThread().threadId();
        return RecordingFile.readAllEvents(dump).stream()
                .filter(e -> e.getEventType().getName().equals("jdk.FileForce"))
                .filter(e -> e.getThread().getJavaThreadId() == thread)
                .count();
    }
}
