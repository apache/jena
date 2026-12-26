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

import static org.apache.jena.tdb2.solver.skipscan.SkipScanTestLib.assertSkipScanAgrees;
import static org.apache.jena.tdb2.solver.skipscan.SkipScanTestLib.tdb2;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.query.QueryCancelledException;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.ExecutionContext;
import org.apache.jena.sparql.util.Context;
import org.apache.jena.system.Txn;
import org.apache.jena.tdb2.store.DatasetGraphTDB;
import org.apache.jena.tdb2.store.NodeId;
import org.apache.jena.tdb2.store.nodetable.NodeTableWrapper;

/** Compare the actual skip scan with the general solver, including result multiplicity. */
public class TestSkipScanTripleTerms {
    private static void check(String data, String query, int expectedRows) {
        DatasetGraphTDB dsg = tdb2(data);
        try {
            assertEquals(expectedRows, SkipScanTestLib.reference(dsg, query).size());
            assertSkipScanAgrees(dsg, query);
        } finally {
            dsg.close();
        }
    }

    private static final String TWO_TERMS = """
        :r :q <<( :a :p :u )>>, <<( :a :p :v )>> .
        :x :q :ordinary .
        """;

    @Test
    public void distinctOuterSubject() {
        check(TWO_TERMS, "SELECT DISTINCT ?x { ?x ?q <<( ?s ?p ?o )>> }", 1);
    }

    @Test
    public void distinctReifiedSubject() {
        check(":r <http://www.w3.org/1999/02/22-rdf-syntax-ns#reifies> <<( :a :p :u )>>, <<( :a :p :v )>> .",
              "SELECT DISTINCT ?s { << ?s ?p ?o >> }", 1);
    }

    @Test
    public void distinctNestedProjection() {
        check(TWO_TERMS, "SELECT DISTINCT ?s { ?x :q <<( ?s :p ?o )>> }", 1);
    }

    @Test
    public void countDistinctNestedProjection() {
        check(TWO_TERMS, "SELECT (COUNT(DISTINCT ?s) AS ?n) { ?x :q <<( ?s :p ?o )>> }", 1);
    }

    private static final String INLINE_INTEGERS = """
        :r :q <<( :a :p "01"^^xsd:integer )>>, <<( :a :p 1 )>>, <<( :a :p "+1"^^xsd:integer )>> .
        """;

    @Test
    public void distinctInlineIntegerInTripleTerm() {
        check(INLINE_INTEGERS, "SELECT DISTINCT ?o { ?x :q <<( :a :p ?o )>> }", 1);
    }

    @Test
    public void countDistinctInlineIntegerInTripleTerm() {
        check(INLINE_INTEGERS, "SELECT (COUNT(DISTINCT ?o) AS ?n) { ?x :q <<( :a :p ?o )>> }", 1);
    }

    @Test
    public void substituteInlineIntegerInTripleTerm() {
        // The solver substitutes the inline value 1, which does not match the stored spelling "01".
        check("""
            :r :q <<( :a :p "01"^^xsd:integer )>>, <<( :a :p 2 )>> .
            """, """
            SELECT * {
                VALUES ?o { "01"^^xsd:integer 2 }
                { SELECT DISTINCT ?x ?o { ?x :q <<( :a :p ?o )>> } }
            }
            """, 1);
    }

    @Test
    public void unboundProjection() {
        check(TWO_TERMS, "SELECT DISTINCT ?absent { ?x :q <<( ?s :p ?o )>> }", 1);
    }

    @Test
    public void hiddenSharedVariable() {
        check("""
            :a :q <<( :a :p :yes )>> .
            :b :q <<( :c :p :no )>> .
            """, "SELECT DISTINCT ?o { ?x :q <<( ?x :p ?o )>> }", 1);
    }

    @Test
    public void hiddenSharedVariableInNamedGraph() {
        check("""
            :g { :a :q <<( :a :p :yes )>> . :b :q <<( :c :p :no )>> . }
            """, "SELECT DISTINCT ?g ?o { GRAPH ?g { ?x :q <<( ?x :p ?o )>> } }", 1);
    }

    @Test
    public void substitutionInsideTripleTerm() {
        check("""
            :r :q <<( :a :p :u )>>, <<( :b :p :v )>> .
            """, """
            SELECT * {
                VALUES ?s { :a :missing }
                { SELECT DISTINCT ?s ?o { ?x :q <<( ?s :p ?o )>> } }
            }
            """, 1);
    }

    @Test
    public void fullyBoundInnerTermFromOuterRow() {
        check(TWO_TERMS, """
            SELECT * {
                VALUES (?s ?o) { (:a :missing) }
                { SELECT DISTINCT ?s ?o ?x { ?x :q <<( ?s :p ?o )>> } }
            }
            """, 0);
    }

    @Test
    public void projectedSharedVariable() {
        check("""
            :a :q <<( :a :p :yes )>> .
            :b :q <<( :c :p :no )>> .
            """, "SELECT DISTINCT ?x ?o { ?x :q <<( ?x :p ?o )>> }", 1);
    }

    @Test
    public void repeatedInnerVariable() {
        check(":r :q <<( :a :p :a )>>, <<( :b :p :c )>> .",
              "SELECT DISTINCT ?s { ?r :q <<( ?s :p ?s )>> }", 1);
    }

    @Test
    public void recursiveTerm() {
        check(":r :q <<( :a :p <<( :b :p :v )>> )>>, <<( :a :p :v )>> .",
              "SELECT DISTINCT ?s ?o { ?x :q <<( :a :p <<( ?s :p ?o )>> )>> }", 1);
    }

    @Test
    public void starAndOrdinaryObjects() {
        check(TWO_TERMS, "SELECT DISTINCT * { ?x :q <<( ?s :p ?o )>> }", 2);
    }

    @Test
    public void absentInnerConstant() {
        check(TWO_TERMS, "SELECT DISTINCT ?s { ?x :q <<( ?s :missing ?o )>> }", 0);
    }

    @Test
    public void concreteTerm() {
        check(TWO_TERMS, "SELECT DISTINCT ?x { ?x :q <<( :a :p :u )>> }", 1);
    }

    @Test
    public void hiddenVariableAcrossNestedTerms() {
        check("""
            :a :q <<( :s :p <<( :a :p :yes )>> )>> .
            :b :q <<( :s :p <<( :c :p :no )>> )>> .
            """, "SELECT DISTINCT ?o { ?x :q <<( :s :p <<( ?x :p ?o )>> )>> }", 1);
    }

    @Test
    public void cancelWhileRejectingOrdinaryObjects() {
        var dsg = tdb2(":r :q :a, :b, :c .");
        try {
            Txn.executeRead(dsg, () -> {
                var context = Context.create();
                var signal = Context.getOrSetCancelSignal(context);
                var execCxt = ExecutionContext.create(dsg, context);
                var table = SkipScanTestLib.tripleTable(dsg);
                // Signal cancellation during the first lookup, inside hasNext().
                var nodes = new NodeTableWrapper(table.getNodeTable()) {
                    @Override
                    public Node getNodeForNodeId(NodeId id) {
                        signal.set(true);
                        return super.getNodeForNodeId(id);
                    }
                };
                var term = NodeFactory.createTripleTerm(Var.alloc("s"), Var.alloc("p"), Var.alloc("o"));
                Node[] pattern = {Var.alloc("r"), Var.alloc("q"), term};
                var spec = TuplePatternSpec.create(pattern, List.of(Var.alloc("s")));
                var candidate = OpExecutorTDB2SkipScan.findBestCandidate(table, spec);
                var map = OpExecutorTDB2SkipScan.tryComputeIndexMap(spec, candidate.match(),
                        candidate.index().getMapping(), nodes);
                var iter = OpExecutorTDB2SkipScan.exec(candidate.index(), nodes, spec.projection(), map, execCxt);
                try {
                    assertThrows(QueryCancelledException.class, iter::hasNext);
                } finally {
                    iter.close();
                }
            });
        } finally {
            dsg.close();
        }
    }
}
