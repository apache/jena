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
import static org.apache.jena.tdb2.solver.skipscan.SkipScanTestLib.tdb2;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.apache.jena.query.ARQ;
import org.apache.jena.sparql.algebra.Op;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.ExecutionContext;
import org.apache.jena.sparql.engine.QueryIterator;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.iterator.QueryIterRoot;
import org.apache.jena.sparql.engine.main.QC;
import org.apache.jena.sparql.exec.QueryExec;
import org.apache.jena.sparql.sse.SSE;
import org.apache.jena.sparql.util.Context;
import org.apache.jena.system.Txn;
import org.apache.jena.tdb2.solver.OpExecutorTDB2;
import org.apache.jena.tdb2.store.DatasetGraphTDB;
import org.apache.jena.tdb2.sys.SystemTDB;

public class TestSkipScanGraphContext {

    @ParameterizedTest
    @ValueSource(strings = {"urn:x-arq:DefaultGraph", "urn:x-arq:UnionGraph"})
    public void boundGraphConstantDoesNotSelectVirtualGraph(String graph) {
        DatasetGraphTDB dsg = tdb2("""
            :s :p :defaultObject .
            :g { :s :p :namedObject . }
            """);
        try {
            String query = PREFIXES + """
                SELECT * {
                  VALUES ?g { <%s> }
                  { SELECT DISTINCT ?g ?o { GRAPH ?g { ?s :p ?o } } }
                }
                """.formatted(graph);
            LongAdder scans = new LongAdder();
            LongAdder failovers = new LongAdder();
            var result = Txn.calculateRead(dsg, () -> QueryExec.dataset(dsg).query(query)
                .set(ARQ.optIndexJoinStrategy, true)
                .set(SystemTDB.symSkipScan, true)
                .set(OpExecutorTDB2SkipScan.symSkipScanOkCounter, scans)
                .set(OpExecutorTDB2SkipScan.symSkipScanFailoverCounter, failovers)
                .table());

            // A value joined to ?g must match a named graph, even if its IRI names a virtual graph.
            assertEquals(0, result.size());
            assertTrue(scans.longValue() > 0, "The skip-scan path must be exercised");
            assertEquals(0L, failovers.longValue());
        } finally {
            dsg.close();
        }
    }

    @Test
    public void failoverUsesCurrentGraphExecutor() {
        DatasetGraphTDB dsg = tdb2("""
            :g1 { :s :p :x . }
            :g2 { :s :p :y . }
            """);
        try {
            // Execute algebra directly so named-graph BGPs retain their active graph and use
            // fallback. The unused BIND retains a lazy projection above the first skip scan.
            Op op = SSE.parseOp("""
                (sequence
                  (graph <http://example/g1>
                    (sequence
                      (table (vars ?tag) (row (?tag 1)) (row (?tag 2)))
                      (distinct (project (?o)
                        (extend ((?unused ?o)) (bgp (?s <http://example/p> ?o)))))))
                  (graph <http://example/g2>
                    (distinct (project (?v) (bgp (?s <http://example/p> ?v))))))
                """);
            LongAdder failovers = new LongAdder();
            List<Binding> actual = Txn.calculateRead(dsg, () -> {
                Context context = dsg.getContext().copy();
                QC.setFactory(context, OpExecutorTDB2.OpExecFactoryTDB);
                context.set(SystemTDB.symSkipScan, true);
                context.set(OpExecutorTDB2SkipScan.symSkipScanFailoverCounter, failovers);
                ExecutionContext execCxt = ExecutionContext.create(dsg, context);
                QueryIterator iterator = QC.execute(op, QueryIterRoot.create(execCxt), execCxt);
                try {
                    List<Binding> rows = new ArrayList<>();
                    iterator.forEachRemaining(rows::add);
                    return rows;
                } finally {
                    iterator.close();
                }
            });

            // g2 runs between g1's input rows. The next g1 row must not reuse g2's executor.
            assertEquals(List.of(SSE.parseNode("1"), SSE.parseNode("2")),
                         actual.stream().map(b -> b.get(Var.alloc("tag"))).toList());
            for (Binding binding : actual) {
                assertEquals(SSE.parseNode("<http://example/x>"), binding.get(Var.alloc("o")));
                assertEquals(SSE.parseNode("<http://example/y>"), binding.get(Var.alloc("v")));
            }
            assertEquals(4L, failovers.longValue(), "Both graph patterns must use fallback for both input rows");
        } finally {
            dsg.close();
        }
    }
}
