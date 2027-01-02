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

package org.apache.jena.tdb2.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Iterator;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.apache.jena.atlas.iterator.Iter;
import org.apache.jena.dboe.base.file.Location;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.graph.Triple;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.core.Quad;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.exec.QueryExec;
import org.apache.jena.sparql.sse.SSE;
import org.apache.jena.system.Txn;
import org.apache.jena.tdb2.params.StoreParams;
import org.apache.jena.tdb2.params.StoreParamsBuilder;

/**
 * Tests for TDB2 datasets configured with non-SPO primary triple index order.
 */
public class TestCustomTripleIndexes {

    private static DatasetGraphTDB createDatasetNonSPO() {
        StoreParams params = StoreParamsBuilder.create("non-spo", StoreParams.getDftMemStoreParams())
                .tripleIndexes(new String[]{"PSO", "POS", "OSP"})
                .build();
        return TDB2StorageBuilder.build(Location.mem(), params, null);
    }

    @Test
    public void findExactTriple_returnsNaturalQuadOrder() {
        DatasetGraphTDB dsg = createDatasetNonSPO();
        try {
            Node s = NodeFactory.createURI("http://example/s");
            Node p = NodeFactory.createURI("http://example/p");
            Node o = NodeFactory.createURI("http://example/o");
            Quad expected = Quad.create(Quad.defaultGraphIRI, s, p, o);

            Txn.executeWrite(dsg, () -> dsg.add(expected));

            Txn.executeRead(dsg, () -> {
                assertTrue(dsg.contains(Quad.defaultGraphIRI, s, p, o));
                assertFalse(dsg.contains(Quad.defaultGraphIRI, p, s, o));

                Iterator<Quad> iter = dsg.find(Quad.defaultGraphIRI, s, p, o);
                assertTrue(iter.hasNext());
                assertEquals(expected, iter.next());
                assertFalse(iter.hasNext());

                Iterator<Triple> graphIter = dsg.getDefaultGraph().find(s, p, o);
                assertTrue(graphIter.hasNext());
                assertEquals(Triple.create(s, p, o), graphIter.next());
                assertFalse(graphIter.hasNext());

                assertFalse(dsg.find(Quad.defaultGraphIRI, p, s, o).hasNext());
            });
        } finally {
            dsg.close();
        }
    }

    @Test
    public void sparqlTripleTermWithVariables_matchesWithNonSPOIndex() {
        DatasetGraphTDB dsg = createDatasetNonSPO();
        try {
            Txn.executeWrite(dsg, () -> {
                Triple t1 = SSE.parseTriple("(<http://example/r> <http://example/k> <http://example/a>)");
                Triple t2 = SSE.parseTriple("(<http://example/s> <http://example/p> <<( <http://example/a> <http://example/b> <http://example/c> )>>)");
                dsg.getDefaultGraph().add(t1);
                dsg.getDefaultGraph().add(t2);
            });

            String qs = """
                    PREFIX : <http://example/>
                    SELECT ?x {
                        :r :k ?x .
                        :s :p <<( ?x :b :c )>> .
                    }
                    """;

            Txn.executeRead(dsg, () -> {
                DatasetGraph dataset = dsg;
                List<Binding> rows = Iter.toList(QueryExec.dataset(dataset).query(qs).select());
                assertEquals(1, rows.size());
                assertEquals(NodeFactory.createURI("http://example/a"), rows.get(0).get("x"));
            });
        } finally {
            dsg.close();
        }
    }
}
