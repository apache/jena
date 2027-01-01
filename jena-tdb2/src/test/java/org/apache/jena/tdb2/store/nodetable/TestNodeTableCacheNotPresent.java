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

package org.apache.jena.tdb2.store.nodetable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.apache.jena.graph.Node;
import org.apache.jena.query.ReadWrite;
import org.apache.jena.query.TxnType;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.sse.SSE;
import org.apache.jena.system.ThreadAction;
import org.apache.jena.system.ThreadTxn;
import org.apache.jena.tdb2.DatabaseMgr;
import org.apache.jena.tdb2.store.NodeId;
import org.apache.jena.tdb2.sys.TDBInternal;

/** The cache of nodes known not to be in the node table. */
public class TestNodeTableCacheNotPresent {

    private static final Node node = SSE.parseNode("<http://example/node>");
    private static final Node node2 = SSE.parseNode("<http://example/node2>");

    private DatasetGraph dsg;
    private NodeTableCache cache;

    @BeforeEach
    public void before() {
        dsg = DatabaseMgr.createDatasetGraph();
        // The node table is inline NodeIds, over the cache, over storage.
        cache = (NodeTableCache)TDBInternal.getDatasetGraphTDB(dsg).getTripleTable().getNodeTupleTable().getNodeTable().wrapped();
    }

    // Add to storage without going through the cache.
    // This is the same as adding the node and it then being evicted from the cache.
    private NodeId addNodeNotCached(Node n) {
        return cache.baseNodeTable().getAllocateNodeId(n);
    }

    private void lookupNotFound(Node n) {
        assertEquals(NodeId.NodeDoesNotExist, cache.getNodeIdForNode(n));
    }

    // A reader looks for a node that has been added since the reader started.
    // Later transactions must be able to find the node.
    @Test public void old_reader_does_not_hide_new_node() {
        ThreadAction oldReader = ThreadTxn.threadTxnRead(dsg, () -> lookupNotFound(node));
        NodeId nodeId = dsg.calculateWrite(() -> addNodeNotCached(node));
        oldReader.run();
        assertFalse(cache.isCachedNotPresent(node));
        dsg.executeRead(() -> assertEquals(nodeId, cache.getNodeIdForNode(node)));
    }

    @Test public void old_reader_several_commits() {
        ThreadAction oldReader = ThreadTxn.threadTxnRead(dsg, () -> lookupNotFound(node));
        dsg.executeWrite(() -> addNodeNotCached(node2));
        NodeId nodeId = dsg.calculateWrite(() -> addNodeNotCached(node));
        dsg.executeRead(() -> {});
        oldReader.run();
        dsg.executeRead(() -> assertEquals(nodeId, cache.getNodeIdForNode(node)));
    }

    @Test public void reader_of_latest_data_updates_cache() {
        dsg.executeRead(() -> lookupNotFound(node));
        assertTrue(cache.isCachedNotPresent(node));
        // and after commits, and after an abort.
        for ( int i = 0 ; i < 3 ; i++ )
            dsg.executeWrite(() -> addNodeNotCached(node2));
        dsg.begin(ReadWrite.WRITE);
        dsg.abort();
        dsg.end();
        Node absent = SSE.parseNode("<http://example/absent>");
        dsg.executeRead(() -> lookupNotFound(absent));
        assertTrue(cache.isCachedNotPresent(absent));
    }

    // Promotion of a transaction which has an older version than the data it changes.
    @Test public void read_committed_promote() {
        dsg.begin(TxnType.READ_COMMITTED_PROMOTE);
        ThreadAction writer = ThreadTxn.threadTxnWrite(dsg, () -> addNodeNotCached(node2));
        writer.run();
        assertTrue(dsg.promote());
        // This reader starts before the commit of the promoted transaction.
        ThreadAction oldReader = ThreadTxn.threadTxnRead(dsg, () -> lookupNotFound(node));
        NodeId nodeId = addNodeNotCached(node);
        dsg.commit();
        dsg.end();
        oldReader.run();
        dsg.executeRead(() -> {
            assertEquals(nodeId, cache.getNodeIdForNode(node));
            Node absent = SSE.parseNode("<http://example/absent>");
            lookupNotFound(absent);
            assertTrue(cache.isCachedNotPresent(absent));
        });
    }

    @Test public void add_node_after_not_present() {
        dsg.executeRead(() -> lookupNotFound(node));
        NodeId nodeId = dsg.calculateWrite(() -> cache.getAllocateNodeId(node));
        assertFalse(cache.isCachedNotPresent(node));
        dsg.executeRead(() -> assertEquals(nodeId, cache.getNodeIdForNode(node)));
    }
}
