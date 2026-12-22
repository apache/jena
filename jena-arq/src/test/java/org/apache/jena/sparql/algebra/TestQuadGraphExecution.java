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

package org.apache.jena.sparql.algebra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import org.apache.jena.atlas.lib.StrUtils;
import org.apache.jena.query.*;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.core.DatasetGraphFactory;
import org.apache.jena.sparql.engine.QueryEngineRegistry;
import org.apache.jena.sparql.engine.main.QueryEngineMainQuad;
import org.apache.jena.sparql.engine.ref.QueryEngineRefQuad;
import org.apache.jena.sparql.resultset.ResultsCompare;
import org.apache.jena.sparql.sse.SSE;
import org.apache.jena.sparql.sse.builders.BuilderGraph;
import org.apache.jena.sparql.util.Context;

/**
 * Execution tests comparing triple-mode vs quad-mode evaluation of
 * {@code GRAPH} over subqueries, tables, nested {@code GRAPH}, and modifiers (GH-2793).
 */
public class TestQuadGraphExecution {

    private static final String PREFIXES = "PREFIX : <http://example/>\n";

    private static DatasetGraph datasetOneGraph() {
        String data = StrUtils.strjoinNL(
            "(dataset",
            "  (graph <http://example/g1>",
            "    (<http://example/s1> <http://example/p> <http://example/o1>)",
            "    (<http://example/s2> <http://example/p> <http://example/g1>)",
            "  )",
            ")");
        return BuilderGraph.buildDataset(DatasetGraphFactory.createTxnMem(), SSE.parse(data));
    }

    private static DatasetGraph datasetTwoGraphs() {
        String data = StrUtils.strjoinNL(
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
        return BuilderGraph.buildDataset(DatasetGraphFactory.createTxnMem(), SSE.parse(data));
    }

    private static ResultSetRewindable execTriples(DatasetGraph dsg, String qs) {
        Dataset ds = DatasetFactory.wrap(dsg);
        try ( QueryExecution qe = QueryExecutionFactory.create(PREFIXES + qs, ds) ) {
            return ResultSetFactory.copyResults(qe.execSelect());
        }
    }

    private static ResultSetRewindable execQuadsMain(DatasetGraph dsg, String qs) {
        Dataset ds = DatasetFactory.wrap(dsg);
        try ( QueryExecution qe = QueryExecutionFactory.create(PREFIXES + qs, ds) ) {
            Context cxt = qe.getContext();
            QueryEngineRegistry reg = new QueryEngineRegistry();
            reg.add(QueryEngineMainQuad.getFactory());
            QueryEngineRegistry.set(cxt, reg);
            return ResultSetFactory.copyResults(qe.execSelect());
        }
    }

    private static ResultSetRewindable execQuadsRef(DatasetGraph dsg, String qs) {
        Dataset ds = DatasetFactory.wrap(dsg);
        try ( QueryExecution qe = QueryExecutionFactory.create(PREFIXES + qs, ds) ) {
            Context cxt = qe.getContext();
            QueryEngineRegistry reg = new QueryEngineRegistry();
            reg.add(QueryEngineRefQuad.getFactory());
            QueryEngineRegistry.set(cxt, reg);
            return ResultSetFactory.copyResults(qe.execSelect());
        }
    }

    private static void assertSameResults(DatasetGraph dsg, String qs, int expectedRows) {
        ResultSetRewindable rsTriple = execTriples(dsg, qs);
        ResultSetRewindable rsQuadMain = execQuadsMain(dsg, qs);
        ResultSetRewindable rsQuadRef = execQuadsRef(dsg, qs);

        assertEquals(expectedRows, rsTriple.size(), "Unexpected triple-engine row count for: " + qs);

        rsTriple.reset();
        rsQuadMain.reset();
        assertTrue(ResultsCompare.equalsByTerm(rsTriple, rsQuadMain),
                   () -> "QueryEngineMainQuad mismatch for: " + qs
                       + "\nExpected:\n" + ResultSetFormatter.asText(reset(rsTriple))
                       + "\nActual:\n" + ResultSetFormatter.asText(reset(rsQuadMain)));

        rsTriple.reset();
        rsQuadRef.reset();
        assertTrue(ResultsCompare.equalsByTerm(rsTriple, rsQuadRef),
                   () -> "QueryEngineRefQuad mismatch for: " + qs
                       + "\nExpected:\n" + ResultSetFormatter.asText(reset(rsTriple))
                       + "\nActual:\n" + ResultSetFormatter.asText(reset(rsQuadRef)));
    }

    private static ResultSetRewindable reset(ResultSetRewindable rs) {
        rs.reset();
        return rs;
    }

    @Test
    public void graphVar_subqueryProject_oneGraph() {
        assertSameResults(datasetOneGraph(),
                          "SELECT * { GRAPH ?g { SELECT ?s { ?s ?p ?o } } }",
                          2);
    }

    @Test
    public void graphVar_subqueryProject_twoGraphs() {
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH ?g { SELECT ?s { ?s ?p ?o } } }",
                          6);
    }

    @Test
    public void graphVar_subqueryStar() {
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH ?g { SELECT * { ?s ?p ?o } } }",
                          6);
    }

    @Test
    public void graphVar_subqueryCount() {
        // Two graphs -> two rows with per-graph counts (4 and 2).
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH ?g { SELECT (COUNT(*) AS ?c) { ?s ?p ?o } } }",
                          2);
    }

    @Test
    public void graphVar_subqueryLimit() {
        // Two graphs -> two rows (1 per graph).
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH ?g { SELECT ?s { ?s ?p ?o } ORDER BY ?s LIMIT 1 } }",
                          2);
    }

    @Test
    public void graphVar_subqueryDistinct() {
        // :s1 appears in both :g1 and :g2 -> distinct per graph gives 3 rows for :g1 + 2 rows for :g2 = 5.
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH ?g { SELECT DISTINCT ?s { ?s ?p ?o } } }",
                          5);
    }

    @Test
    public void graphVar_subqueryNestedGraph() {
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH ?g1 { SELECT * { GRAPH ?g2 { ?s ?p ?o } } } }",
                          12);
    }

    @Test
    public void graphVar_nestedGraph() {
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH ?g1 { GRAPH ?g2 { ?s ?p ?o } } }",
                          12);
    }

    @Test
    public void graphVar_values() {
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH ?g { VALUES ?s { :s1 } } }",
                          2);
    }

    @Test
    public void graphMissing_values() {
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH :missing { VALUES ?s { :s1 } } }",
                          0);
    }

    @Test
    public void graphConcrete_subqueryProject() {
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH :g1 { SELECT ?s { ?s ?p ?o } } }",
                          4);
    }

    @Test
    public void graphMissing_subqueryCount() {
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH :missing { SELECT (COUNT(*) AS ?c) { ?s ?p ?o } } }",
                          0);
    }

    @Test
    public void graphVar_subqueryProjectsGraphVar() {
        // ?g is both graph name and projected inside the subquery.
        // Only triples whose object equals their own graph IRI match: (:s2 in :g1) and (:s4 in :g2).
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH ?g { SELECT ?s ?g { ?s ?p ?g } } }",
                          2);
    }

    @Test
    public void graphVar_siblingBgpAndSubquery() {
        // Subquery must run per graph ?g, not cross-dataset.
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH ?g { ?s :p ?o . { SELECT (COUNT(*) AS ?c) { ?x ?y ?z } } } }",
                          6);
    }

    @Test
    public void graphVar_bindOnly() {
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH ?g { BIND(1 AS ?x) } }",
                          2);
    }

    @Test
    public void graphMissing_bindOnly() {
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH :missing { BIND(1 AS ?x) } }",
                          0);
    }

    @Test
    public void graphVar_optionalOnly() {
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH ?g { OPTIONAL { ?s :noSuchProp ?o } } }",
                          2);
    }

    @Test
    public void graphMissing_optionalOnly() {
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH :missing { OPTIONAL { ?s ?p ?o } } }",
                          0);
    }

    @Test
    public void graphVar_unionWithValues() {
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH ?g { { ?s :p :o3 } UNION { VALUES ?s { :s9 } } } }",
                          3);
    }

    @Test
    public void graphVar_minusDisjoint() {
        // Disjoint domains in MINUS must not be coupled by pushing ?g into both sides.
        assertSameResults(datasetTwoGraphs(),
                          "SELECT * { GRAPH ?g { ?s ?p ?o MINUS { ?a ?b ?c } } }",
                          6);
    }
}
