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

package org.apache.jena.test.txn;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.file.*;

import org.apache.jena.atlas.iterator.Iter;
import org.apache.jena.dboe.base.block.FileMode;
import org.apache.jena.dboe.base.file.Location;
import org.apache.jena.dboe.sys.SystemIndex;
import org.apache.jena.dboe.transaction.txn.*;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.core.Quad;
import org.apache.jena.system.Txn;
import org.apache.jena.tdb2.sys.StoreConnection;
import org.apache.jena.tdb2.sys.TDBInternal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A TDB2 database must still hold every committed transaction if the system stops
 * just after the commit point, when the journal has the COMMIT entry but the
 * component state files have not yet been updated.
 */
public class TestTDB2RecoveryAfterCommitPoint {
    private static final int BATCH = 1000;

    @TempDir Path dir;

    private FileMode systemFileMode;

    @BeforeEach void saveFileMode() throws ReflectiveOperationException {
        systemFileMode = (FileMode)fileModeField().get(null);
    }

    @AfterEach void expel() throws ReflectiveOperationException {
        StoreConnection.internalReset();
        fileModeField().set(null, systemFileMode);
    }

    /**
     * The B+Trees of a TDB2 database take their file mode from the JVM-wide
     * setting, not from StoreParams, and it can not be changed once determined.
     */
    private static Field fileModeField() throws ReflectiveOperationException {
        Field field = SystemIndex.class.getDeclaredField("fileMode");
        field.setAccessible(true);
        return field;
    }

    @ParameterizedTest
    @EnumSource(names = {"mapped", "direct"})
    public void recoverAfterCommitPoint(FileMode fileMode) throws ReflectiveOperationException {
        fileModeField().set(null, fileMode);
        Path database = dir.resolve("database");
        Path before = dir.resolve("before");
        Path crash = dir.resolve("crash");

        DatasetGraph dsg = open(database);
        add(dsg, 0, BATCH);
        // The state files as they are before the second transaction.
        copy(database, before, "*");

        TransactionCoordinator coord = TDBInternal.getTransactionCoordinator(dsg);
        coord.modifyConfig(()->coord.add(new OnCommit(()->copy(database, crash, "*"))));
        add(dsg, BATCH, BATCH);

        // "crash" was taken after the commit point. Some components may already have
        // written their state by then, so put back every state file.
        copy(before, crash, "*.{bpt,bdf}");
        StoreConnection.internalReset();

        DatasetGraph recovered = open(crash);
        long count = Txn.calculateRead(recovered, ()->Iter.count(recovered.find()));
        assertEquals(2 * BATCH, count);
    }

    private static DatasetGraph open(Path path) {
        Location location = Location.create(path);
        return StoreConnection.connectCreate(location).getDatasetGraph();
    }

    private static void add(DatasetGraph dsg, int start, int count) {
        Txn.executeWrite(dsg, ()->{
            for ( int i = start ; i < start + count ; i++ ) {
                Node s = NodeFactory.createURI("http://example/s" + i);
                Node o = NodeFactory.createLiteralString("A string too long to be stored in the NodeId " + i);
                dsg.add(Quad.defaultGraphIRI, s, NodeFactory.createURI("http://example/p"), o);
            }
        });
    }

    private static void copy(Path from, Path to, String glob) {
        try {
            Files.createDirectories(to);
            try ( DirectoryStream<Path> files = Files.newDirectoryStream(from, glob) ) {
                for ( Path file : files ) {
                    if ( Files.isRegularFile(file) && ! file.getFileName().toString().endsWith(".lock") )
                        Files.copy(file, to.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    /** A component that journals nothing and runs an action when it is told to commit. */
    private static class OnCommit implements TransactionalComponent {
        // ComponentId equality is on the id bytes only, so use one no TDB2 component has.
        private final ComponentId componentId = ComponentId.allocLocal(0x7FFF0000);
        private final Runnable action;

        OnCommit(Runnable action) { this.action = action; }

        @Override public ComponentId getComponentId()                  { return componentId; }
        @Override public void startRecovery()                          {}
        @Override public void recover(ByteBuffer ref)                  {}
        @Override public void finishRecovery()                         {}
        @Override public void cleanStart()                             {}
        @Override public void begin(Transaction transaction)           {}
        @Override public boolean promote(Transaction transaction)      { return true; }
        @Override public ByteBuffer commitPrepare(Transaction transaction) { return null; }
        @Override public void commit(Transaction transaction)          { action.run(); }
        @Override public void commitEnd(Transaction transaction)       {}
        @Override public void abort(Transaction transaction)           {}
        @Override public void complete(Transaction transaction)        {}
        @Override public SysTransState detach()                        { return null; }
        @Override public void attach(SysTransState systemState)        {}
        @Override public void shutdown()                               {}
    }
}
