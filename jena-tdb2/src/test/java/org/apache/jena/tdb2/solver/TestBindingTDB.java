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

package org.apache.jena.tdb2.solver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import org.apache.jena.graph.Node;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.binding.BindingFactory;
import org.apache.jena.sparql.exec.QueryExec;
import org.apache.jena.sparql.sse.SSE;
import org.apache.jena.tdb2.DatabaseMgr;
import org.apache.jena.tdb2.store.NodeId;

public class TestBindingTDB {

    private static final Var varX = Var.alloc("x");

    @Test public void contains_unbound() {
        Binding binding = new BindingTDB(new BindingNodeId(), null);
        assertFalse(binding.contains(varX));
    }

    // contains and get must agree. No node table - contains must not need it.
    @Test public void contains_node_does_not_exist() {
        BindingNodeId ids = new BindingNodeId();
        ids.put(varX, NodeId.NodeDoesNotExist);
        Binding binding = new BindingTDB(ids, null);
        assertNull(binding.get(varX));
        assertFalse(binding.contains(varX));
    }

    @Test public void contains_node_does_not_exist_parent() {
        Node node = SSE.parseNode("<http://example/x>");
        BindingNodeId ids = new BindingNodeId(BindingFactory.binding(varX, node));
        ids.put(varX, NodeId.NodeDoesNotExist);
        Binding binding = new BindingTDB(ids, null);
        assertEquals(node, binding.get(varX));
        assertTrue(binding.contains(varX));
    }

    @Test public void count_var() {
        DatasetGraph dsg = DatabaseMgr.createDatasetGraph();
        dsg.executeWrite(() -> {
            dsg.add(SSE.parseQuad("(_ :s1 :p 1)"));
            dsg.add(SSE.parseQuad("(_ :s2 :p 2)"));
            dsg.add(SSE.parseQuad("(_ :s1 :q 'q')"));
        });
        // The last query includes a term that is not in the database. UNDEF matches both :s1 and :s2.
        testCount(dsg, "SELECT (COUNT(?s) AS ?c) { ?s ?p ?o }", 3);
        testCount(dsg, "SELECT (COUNT(?q) AS ?c) { ?s :p ?o OPTIONAL { ?s :q ?q } }", 1);
        testCount(dsg, "SELECT (COUNT(?v) AS ?c) { VALUES ?v { :s1 :absent UNDEF } OPTIONAL { ?v :p ?o } }", 4);
    }

    private static void testCount(DatasetGraph dsg, String queryString, int expected) {
        dsg.executeRead(() -> {
            Node result = QueryExec.dataset(dsg).query("PREFIX : <http://example/> "+queryString).build()
                    .select().next().get(Var.alloc("c"));
            assertEquals(SSE.parseNode(Integer.toString(expected)), result);
        });
    }
}
