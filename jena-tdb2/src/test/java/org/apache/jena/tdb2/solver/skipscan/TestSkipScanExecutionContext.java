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

package org.apache.jena.tdb2.solver.skipscan;

import static org.apache.jena.tdb2.solver.skipscan.SkipScanTestLib.PREFIXES;
import static org.apache.jena.tdb2.solver.skipscan.SkipScanTestLib.assertSkipScanAgrees;
import static org.apache.jena.tdb2.solver.skipscan.SkipScanTestLib.tdb2;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

import org.apache.jena.atlas.lib.tuple.Tuple;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.query.ARQ;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.binding.BindingFactory;
import org.apache.jena.sparql.exec.QueryExec;
import org.apache.jena.sparql.util.Context;
import org.apache.jena.system.Txn;
import org.apache.jena.tdb2.solver.QueryEngineTDB;
import org.apache.jena.tdb2.store.DatasetGraphTDB;
import org.apache.jena.tdb2.store.NodeId;
import org.apache.jena.tdb2.sys.SystemTDB;

public class TestSkipScanExecutionContext {
    private static final String GRAPHS = """
        :g { :a :p :u, :v . }
        :x { :b :p :w . }
        """;

    @Test
    public void filteredDistinct() {
        checkFiltered("SELECT DISTINCT ?g { GRAPH ?g { ?s ?p ?o } }");
    }

    @Test
    public void filteredGroup() {
        checkFiltered("SELECT ?g (COUNT(DISTINCT ?s) AS ?n) { GRAPH ?g { ?s ?p ?o } } GROUP BY ?g");
    }

    private static void checkFiltered(String query) {
        var dsg = tdb2(GRAPHS);
        try {
            Txn.executeRead(dsg, () -> {
                var hidden = dsg.getQuadTable().getNodeTupleTable().getNodeTable()
                        .getNodeIdForNode(NodeFactory.createURI("http://example/x"));
                Predicate<Tuple<NodeId>> filter = t -> t.len() != 4 || !hidden.equals(t.get(0));
                var ok = new LongAdder();
                var table = QueryExec.dataset(dsg).query(PREFIXES + query)
                        .set(SystemTDB.symTupleFilter, filter)
                        .set(OpExecutorTDB2SkipScan.symSkipScanOkCounter, ok).table();
                assertEquals(1, table.size());
                assertEquals(NodeFactory.createURI("http://example/g"), table.rows().next().get(Var.alloc("g")));
                assertEquals(0, ok.sum());
            });
            assertSkipScanAgrees(dsg, query);
        } finally {
            dsg.close();
        }
    }

    @Test
    public void rootProjectionExcludesInitialBinding() {
        var dsg = tdb2(":s1 :p :o1 . :s2 :p :o2 .");
        try {
            Txn.executeRead(dsg, () -> {
                var expected = initialRows(dsg, false);
                assertEquals(1, expected.size());
                assertFalse(expected.get(0).contains(Var.alloc("z")));
                assertEquals(expected, initialRows(dsg, true));
            });
        } finally {
            dsg.close();
        }
    }

    private static List<Binding> initialRows(DatasetGraphTDB dsg, boolean enabled) {
        var context = Context.setupContextForDataset(ARQ.getContext(), dsg);
        context.set(SystemTDB.symSkipScan, enabled);
        var input = BindingFactory.binding(Var.alloc("z"), NodeFactory.createURI("http://example/o1"));
        var query = QueryFactory.create(PREFIXES + "SELECT DISTINCT ?s { ?s :p ?z }");
        var plan = QueryEngineTDB.getFactory().create(query, dsg, input, context);
        try {
            List<Binding> rows = new ArrayList<>();
            plan.iterator().forEachRemaining(rows::add);
            return rows;
        } finally {
            plan.close();
        }
    }

    @Test
    public void filterBetweenDependentBindsAfterQuadConversion() {
        var dsg = tdb2(GRAPHS);
        String query = """
            SELECT DISTINCT ?s ?g ?b {
                {
                    GRAPH ?g { ?s ?p ?o BIND(STR(?s) AS ?a) }
                    FILTER(?g != :x)
                }
                BIND(UCASE(?a) AS ?b)
            }
            """;
        try {
            assertEquals(1, SkipScanTestLib.reference(dsg, query).size());
            assertSkipScanAgrees(dsg, query);
        } finally {
            dsg.close();
        }
    }
}
