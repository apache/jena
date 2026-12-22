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
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import org.apache.jena.atlas.lib.StrUtils;
import org.apache.jena.query.*;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.core.DatasetGraphFactory;
import org.apache.jena.sparql.resultset.ResultsCompare;
import org.apache.jena.sparql.sse.SSE;
import org.apache.jena.sparql.sse.builders.BuilderGraph;
import org.apache.jena.system.Txn;
import org.apache.jena.tdb2.DatabaseMgr;
import org.apache.jena.tdb2.TDB2;

/**
 * TDB2 execution tests for {@code GRAPH} over subqueries, tables, and nested {@code GRAPH} (GH-2793).
 */
public class TestQuadGraphTDB2 {

    private static final String PREFIXES = "PREFIX : <http://example/>\n";

    private static final String DATA = StrUtils.strjoinNL(
        "(dataset",
        "  (graph (<http://example/sd> <http://example/p> <http://example/od>))",
        "  (graph <http://example/g1>",
        "    (<http://example/s1> <http://example/p> <http://example/o1>)",
        "    (<http://example/s1> <http://example/p> <http://example/o2>)",
        "    (<http://example/s2> <http://example/p> <http://example/g1>)",
        "    (<http://example/s3> <http://example/p> <http://example/g2>)",
        "  )",
        "  (graph <http://example/g2>",
        "    (<http://example/s1> <http://example/p> <http://example/o3>)",
        "    (<http://example/s4> <http://example/p> <http://example/g2>)",
        "  )",
        ")");

    private static DatasetGraph createMem() {
        return BuilderGraph.buildDataset(DatasetGraphFactory.createTxnMem(), SSE.parse(DATA));
    }

    private static DatasetGraph createTDB2() {
        DatasetGraph dsg = DatabaseMgr.createDatasetGraph();
        Txn.executeWrite(dsg, () -> BuilderGraph.buildDataset(dsg, SSE.parse(DATA)));
        return dsg;
    }

    private static void assertSameAsMem(String qs, int expectedRows) {
        DatasetGraph mem = createMem();
        DatasetGraph tdb2 = createTDB2();

        ResultSetRewindable rsMem;
        try ( QueryExecution qe = QueryExecutionFactory.create(PREFIXES + qs, DatasetFactory.wrap(mem)) ) {
            rsMem = ResultSetFactory.copyResults(qe.execSelect());
        }

        ResultSetRewindable rsTDB2 = Txn.calculateRead(tdb2, () -> {
            try ( QueryExecution qe = QueryExecutionFactory.create(PREFIXES + qs, DatasetFactory.wrap(tdb2)) ) {
                return ResultSetFactory.copyResults(qe.execSelect());
            }
        });

        assertEquals(expectedRows, rsMem.size(), "Unexpected mem row count for: " + qs);
        rsMem.reset();
        rsTDB2.reset();
        assertTrue(ResultsCompare.equalsByTerm(rsMem, rsTDB2),
                   () -> "TDB2 mismatch for: " + qs
                       + "\nExpected:\n" + ResultSetFormatter.asText(reset(rsMem))
                       + "\nActual:\n" + ResultSetFormatter.asText(reset(rsTDB2)));
    }

    private static ResultSetRewindable reset(ResultSetRewindable rs) {
        rs.reset();
        return rs;
    }

    @Test
    public void tdb2_graphVar_subqueryProject() {
        assertSameAsMem("SELECT * { GRAPH ?g { SELECT ?s { ?s ?p ?o } } }", 6);
    }

    @Test
    public void tdb2_graphVar_subqueryCount() {
        assertSameAsMem("SELECT * { GRAPH ?g { SELECT (COUNT(*) AS ?c) { ?s ?p ?o } } }", 2);
    }

    @Test
    public void tdb2_graphVar_subqueryLimit() {
        assertSameAsMem("SELECT * { GRAPH ?g { SELECT ?s { ?s ?p ?o } ORDER BY ?s LIMIT 1 } }", 2);
    }

    @Test
    public void tdb2_graphVar_subqueryDistinct() {
        assertSameAsMem("SELECT * { GRAPH ?g { SELECT DISTINCT ?s { ?s ?p ?o } } }", 5);
    }

    @Test
    public void tdb2_graphVar_subqueryNestedGraph() {
        assertSameAsMem("SELECT * { GRAPH ?g1 { SELECT * { GRAPH ?g2 { ?s ?p ?o } } } }", 12);
    }

    @Test
    public void tdb2_graphVar_values() {
        assertSameAsMem("SELECT * { GRAPH ?g { VALUES ?s { :s1 } } }", 2);
    }

    @Test
    public void tdb2_graphMissing_values() {
        assertSameAsMem("SELECT * { GRAPH :missing { VALUES ?s { :s1 } } }", 0);
    }

    @Test
    public void tdb2_graphConcrete_subqueryProject() {
        assertSameAsMem("SELECT * { GRAPH :g1 { SELECT ?s { ?s ?p ?o } } }", 4);
    }

    @Test
    public void tdb2_graphMissing_subqueryCount() {
        assertSameAsMem("SELECT * { GRAPH :missing { SELECT (COUNT(*) AS ?c) { ?s ?p ?o } } }", 0);
    }

    @Test
    public void tdb2_graphVar_subqueryProjectsGraphVar() {
        assertSameAsMem("SELECT * { GRAPH ?g { SELECT ?s ?g { ?s ?p ?g } } }", 2);
    }

    @Test
    public void tdb2_graphVar_subqueryWithUnionDefaultGraph() {
        DatasetGraph tdb2 = createTDB2();
        tdb2.getContext().setTrue(TDB2.symUnionDefaultGraph);
        String qs = PREFIXES + "SELECT * { GRAPH ?g { SELECT (COUNT(*) AS ?c) { ?s ?p ?o } } }";
        ResultSetRewindable rsTDB2 = Txn.calculateRead(tdb2, () -> {
            try ( QueryExecution qe = QueryExecutionFactory.create(qs, DatasetFactory.wrap(tdb2)) ) {
                return ResultSetFactory.copyResults(qe.execSelect());
            }
        });
        assertEquals(2, rsTDB2.size());

        DatasetGraph mem = createMem();
        ResultSetRewindable rsMem;
        try ( QueryExecution qe = QueryExecutionFactory.create(qs, DatasetFactory.wrap(mem)) ) {
            rsMem = ResultSetFactory.copyResults(qe.execSelect());
        }
        rsTDB2.reset();
        assertTrue(ResultsCompare.equalsByTerm(rsMem, rsTDB2));
    }
}
