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

package org.apache.jena.tdb2.sys;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.Map;

import org.apache.commons.io.FileUtils;
import org.apache.jena.atlas.io.IO;
import org.apache.jena.atlas.lib.FileOps;
import org.apache.jena.base.Sys;
import org.apache.jena.dboe.base.file.Location;
import org.apache.jena.dboe.sys.IO_DB;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.core.Quad;
import org.apache.jena.sparql.sse.SSE;
import org.apache.jena.system.Txn;
import org.apache.jena.tdb2.ConfigTest;
import org.apache.jena.tdb2.DatabaseMgr;
import org.apache.jena.tdb2.store.DatasetGraphSwitchable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * GH-4599: a failed compaction deletes the temporary storage directory but used to
 * leave its StoreConnection in the JVM-wide cache. A subsequent compaction then
 * reused the stale connection and replaced the database with an empty generation.
 */
public class TestDatabaseCompactStoreConnectionCache {
    private Location dir;

    private static Quad quad1 = SSE.parseQuad("(_ <s> <p> 1)");
    private static Quad quad2 = SSE.parseQuad("(_ <s> <p> 2)");

    @BeforeEach
    public void before() {
        String DIR = ConfigTest.getCleanDir();
        FileOps.ensureDir(DIR);
        FileOps.clearAll(DIR);
        dir = Location.create(DIR);
    }

    @AfterEach
    public void after() {
        TDBInternal.reset();
        FileUtils.deleteQuietly(IO_DB.asFile(dir));
    }

    private static long countQuads(DatasetGraph dsg) {
        return Txn.calculateRead(dsg, () -> {
            long n = 0;
            var it = dsg.find();
            while (it.hasNext()) { it.next(); n++; }
            return n;
        });
    }

    @Test
    public void compact_retries_after_stale_store_connection() throws Exception {
        DatasetGraph dsg = DatabaseMgr.connectDatasetGraph(dir);
        DatasetGraphSwitchable dsgs = (DatasetGraphSwitchable)dsg;
        Txn.executeWrite(dsg, () -> {
            dsg.add(quad1);
            dsg.add(quad2);
        });
        assertEquals(2, countQuads(dsg));

        // Simulate the state left by a failed first compaction: the target storage
        // directory was deleted by the cleanup handler, but its StoreConnection is
        // still cached. On Linux the compacted generation is staged in Data-0002-tmp;
        // on Windows compact_win uses Data-0002 directly.
        Path containerPath = dsgs.getContainerPath();
        Path db1 = DatabaseOps.findStorageLocation(containerPath);
        String next = Sys.isWindows ? "Data-0002" : "Data-0002-tmp";
        Location staleLocation = Location.create(db1.getParent().resolve(next).toString());
        StoreConnection stale = StoreConnection.connectCreate(staleLocation);
        // Release mmap handles before removing the directory (Windows keeps them open).
        StoreConnection.internalExpel(staleLocation, true);
        IO.deleteAll(IO_DB.asPath(staleLocation));
        assertFalse(IO_DB.asPath(staleLocation).toFile().exists());
        // Re-insert the orphaned connection to reproduce the state left by a failed
        // compact cleanup that removed the directory without expelling the cache entry.
        injectCache(staleLocation, stale);

        // A retry must not reuse the stale connection and must keep all quads.
        DatabaseMgr.compact(dsg, false);
        assertEquals(2, countQuads(dsg));
    }

    @SuppressWarnings("unchecked")
    private static void injectCache(Location location, StoreConnection sConn) throws Exception {
        Field field = StoreConnection.class.getDeclaredField("cache");
        field.setAccessible(true);
        ((Map<Location, StoreConnection>)field.get(null)).put(location, sConn);
    }
}
