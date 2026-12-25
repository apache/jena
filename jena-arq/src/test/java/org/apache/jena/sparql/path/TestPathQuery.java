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

package org.apache.jena.sparql.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import org.apache.jena.atlas.iterator.Iter;
import org.apache.jena.atlas.lib.StrUtils;
import org.apache.jena.graph.Graph;
import org.apache.jena.graph.GraphMemFactory;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.graph.Triple;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFParser;
import org.apache.jena.shared.PrefixMapping;
import org.apache.jena.shared.impl.PrefixMappingImpl;
import org.apache.jena.sparql.algebra.Table;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.binding.BindingBuilder;
import org.apache.jena.sparql.exec.*;
import org.apache.jena.sparql.resultset.ResultsCompare;
import org.apache.jena.sparql.sse.SSE;

/** Path tests using queries. */
public class TestPathQuery {

    static String graphStr1 = StrUtils.strjoinNL
            ("PREFIX : <http://example/>"
            ,":s :p 123 ."
            ,":s :p 456 ."
            ,":s :q 'abc'."
            ,":s :q 'def'."

            ,":x :p :s ."
            ,":x :q :s ."
            );

    static Graph graph1 = RDFParser.fromString(graphStr1, Lang.TTL).toGraph();

    // RDF 1.2 triple terms.
    // "<<( :c :p :d )>>" is a term in the graph; ":c", ":p" and ":d" are not nodes of the graph.
    static String graphStr2 = StrUtils.strjoinNL
            ("PREFIX : <http://example/>"
            ,":a :p :b ."
            ,":b :p <<( :c :p :d )>> ."
            ,":e :p :f ."
            ,":g :p <<( :h :q :i )>> ."
            );

    static Graph graph2 = RDFParser.fromString(graphStr2, Lang.TTL).toGraph();

    // Nested triple terms.
    static String graphStr3 = StrUtils.strjoinNL
            ("PREFIX : <http://example/>"
            ,":j :p <<( :k :p <<( :l :p :m )>> )>> ."
            );

    static Graph graph3 = RDFParser.fromString(graphStr3, Lang.TTL).toGraph();

    static Graph graph4 = RDFParser.fromString("PREFIX : <http://example/> :a :p :b .", Lang.TTL).toGraph();

    static final String PREFIX = "PREFIX : <http://example/> ";

    static PrefixMapping pmap = new PrefixMappingImpl();
    static {
        pmap.setNsPrefixes(PrefixMapping.Standard);
        pmap.setNsPrefix("", "http://example/");
    }

    @Test public void testPathByQuery_unboundEnds_01() {
        // Query with path
        String qsPath     = "PREFIX : <http://example/> SELECT * { ?s :p|:q ?o }";
        // The same results in this case.
        String qsExpected = "PREFIX : <http://example/> SELECT * { { ?s :p ?o } UNION { ?s :q ?o } }";
        // Run both and compare.
        test(graph1, qsPath, qsExpected);
    }

    @Test public void testPathByQuery_unboundEnds_02() {
        String qsPath     = "PREFIX : <http://example/> SELECT * { ?s (^:p)|(^:q) ?o }";
        String qsExpected = "PREFIX : <http://example/> SELECT * { { ?s ^:p ?o } UNION { ?s ^:q ?o } }";
        test(graph1, qsPath, qsExpected);
    }

    @Test public void testPathByQuery_unboundEnds_03() {
        String qsPath     = "PREFIX : <http://example/> SELECT * { ?s ^(:p|:q) ?o }";
        String qsExpected = "PREFIX : <http://example/> SELECT * { { ?s ^:p ?o } UNION { ?s ^:q ?o } }";
        test(graph1, qsPath, qsExpected);
    }

    @Test public void testPathByQuery_unboundEnds_04() {
        String qsPath     = "PREFIX : <http://example/> SELECT * { ?s (:p/:q)+ ?o }";
        // Same results for the test data, not in general.
        String qsExpected = "PREFIX : <http://example/> SELECT ?s ?o { ?s :p [ :q ?o ] }";
        test(graph1, qsPath, qsExpected);
    }

    @Test public void testPathByQuery_unboundEnds_05() {
        String qsPath     = "PREFIX : <http://example/> SELECT ?s ?o { ?s :p{1,3} ?o }";
        // Same results for the test data, not in general.
        String qsExpected = "PREFIX : <http://example/> SELECT ?s ?o { { ?s :p ?o } UNION { ?s :p [:p ?o]} }";
        test(graph1, qsPath, qsExpected);
    }

    @Test public void testZeroPath_emptyGraph_01() {
        // ?v <p>{0} ?v with VALUES ?v {1} on empty graph. Should be 0 rows returned.
        String qs = "SELECT * WHERE { VALUES ?v { 1 } ?v <http://example.com/p>{0} ?v }";
        assertEquals(0, rowCount(GraphMemFactory.createDefaultGraph(), qs));
    }

    @Test public void testZeroPath_emptyGraph_02() {
        // ?v <p>? ?v with VALUES ?v {1} on empty graph. Should be be 0 rows returned.
        String qs = "SELECT * WHERE { VALUES ?v { 1 } ?v <http://example.com/p>? ?v }";
        assertEquals(0, rowCount(GraphMemFactory.createDefaultGraph(), qs));
    }

    @Test public void testZeroPath_emptyGraph_03() {
        // ?v <p>* ?v with VALUES ?v {1} on empty graph. Should be be 0 rows returned.
        String qs = "SELECT * WHERE { VALUES ?v { 1 } ?v <http://example.com/p>* ?v }";
        assertEquals(0, rowCount(GraphMemFactory.createDefaultGraph(), qs));
    }

    @Test public void testZeroPath_nodeInGraph_01() {
        String qs = "PREFIX : <http://example/> SELECT * WHERE { VALUES ?v { :s } ?v <http://example.com/p>? ?v }";
        assertEquals(1, rowCount(graph1, qs));
    }

    @Test public void testZeroPath_nodeInGraph_02() {
        String qs = "PREFIX : <http://example/> SELECT * WHERE { VALUES ?v { :s } ?v <http://example.com/p>* ?v }";
        assertEquals(1, rowCount(graph1, qs));
    }

    @Test public void testZeroPath_nodeInGraph_03() {
        String qs = "PREFIX : <http://example/> SELECT * WHERE { VALUES ?v { :s } ?v <http://example.com/p>{0} ?v }";
        assertEquals(1, rowCount(graph1, qs));
    }

    @Test public void testZeroPath_nodeAsObjectOnly_01() {
        // Node is present only as an object in the graph.
        // graph1 contains ":s :p 123", so 123 should appear only as an object.
        String qs = "SELECT * WHERE { VALUES ?v { 123 } ?v <http://example.com/p>? ?v }";
        assertEquals(1, rowCount(graph1, qs));
    }

    @Test public void testZeroPath_emptyGraph_04() {
        // {0,3} has min=0 so it is a zero-length path.
        String qs = "SELECT * WHERE { VALUES ?v { 1 } ?v <http://example.com/p>{0,3} ?v }";
        assertEquals(0, rowCount(GraphMemFactory.createDefaultGraph(), qs));
    }

    @Test public void testZeroPath_emptyGraph_05() {
        // p?|q has a zero-length branch.
        String qs = "SELECT * WHERE { VALUES ?v { 1 } ?v (<http://example.com/p>?|<http://example.com/q>) ?v }";
        assertEquals(0, rowCount(GraphMemFactory.createDefaultGraph(), qs));
    }

    @Test public void testNonZeroPath_selfLoop_returnsResult() {
        // A non-zero-length path that reaches s from s via a self-loop
        // must not be zeroed out by the zero-length fix.
        Graph g = GraphMemFactory.createDefaultGraph();
        g.add(Triple.create(
            NodeFactory.createURI("http://example/s"),
            NodeFactory.createURI("http://example/p"),
            NodeFactory.createURI("http://example/s")));
        String qs = "PREFIX : <http://example/> SELECT * WHERE { VALUES ?v { :s } ?v :p{1} ?v }";
        assertEquals(1, rowCount(g, qs));
    }

    // ---- GH-4592: zero-length paths and values that are not in the graph.

    @Test public void testZeroPath_valueNotInGraph_01() {
        testResults(graph4, PREFIX+"SELECT * { VALUES ?s { :absent :a } { ?s :p* ?v } }",
                    "(table"
                    +"  (row (?s :a) (?v :a))"
                    +"  (row (?s :a) (?v :b))"
                    +")");
    }

    @Test public void testZeroPath_valueNotInGraph_02() {
        testResults(graph4, PREFIX+"SELECT * { VALUES ?s { :absent :a } ?s :p? ?v }",
                    "(table"
                    +"  (row (?s :a) (?v :a))"
                    +"  (row (?s :a) (?v :b))"
                    +")");
    }

    @Test public void testZeroPath_valueNotInGraph_03() {
        testResults(graph4, PREFIX+"SELECT * { VALUES ?s { :absent :a } ?s :p{0} ?v }",
                    "(table"
                    +"  (row (?s :a) (?v :a))"
                    +")");
    }

    @Test public void testZeroPath_valueNotInGraph_04() {
        testResults(graph4, PREFIX+"SELECT * { VALUES ?s { :absent :a } ?s :p*/:q? ?v }",
                    "(table"
                    +"  (row (?s :a) (?v :a))"
                    +"  (row (?s :a) (?v :b))"
                    +")");
    }

    @Test public void testZeroPath_valueNotInGraph_05() {
        // The value is for the object: the path is evaluated backwards.
        testResults(graph4, PREFIX+"SELECT * { VALUES ?v { :absent :b } ?s :p* ?v }",
                    "(table"
                    +"  (row (?s :a) (?v :b))"
                    +"  (row (?s :b) (?v :b))"
                    +")");
    }

    @Test public void testZeroPath_valueNotInGraph_06() {
        testResults(graph4, PREFIX+"SELECT * { VALUES ?s { :absent :a } ?s :p* ?v FILTER(sameTerm(?s, ?v)) }",
                    "(table"
                    +"  (row (?s :a) (?v :a))"
                    +")");
    }

    @Test public void testZeroPath_valueNotInGraph_07() {
        // The filter is turned into a value for the variable.
        testResults(graph4, PREFIX+"SELECT * { ?s :p* ?v FILTER(?s = :absent) }",
                    "(table)");
    }

    @Test public void testZeroPath_valueNotInGraph_08() {
        testResults(graph4, PREFIX+"SELECT * { BIND(:absent AS ?s) ?s :p* ?v }",
                    "(table)");
    }

    @Test public void testZeroPath_valueNotInGraph_optional_01() {
        testResults(graph4, PREFIX+"SELECT * { VALUES ?s { :absent :a } OPTIONAL { ?s :p* ?v } }",
                    "(table"
                    +"  (row (?s :absent))"
                    +"  (row (?s :a) (?v :a))"
                    +"  (row (?s :a) (?v :b))"
                    +")");
    }

    @Test public void testZeroPath_valueNotInGraph_optional_02() {
        // Same variable at both ends.
        testResults(graph4, PREFIX+"SELECT * { VALUES ?s { :absent :a } OPTIONAL { ?s :p* ?s . BIND(1 AS ?x) } }",
                    "(table"
                    +"  (row (?s :absent))"
                    +"  (row (?s :a) (?x 1))"
                    +")");
    }

    @Test public void testZeroPath_valueNotInGraph_lateral() {
        testResults(graph4, PREFIX+"SELECT * { VALUES ?s { :absent :a } LATERAL { ?s :p* ?v } }",
                    "(table"
                    +"  (row (?s :a) (?v :a))"
                    +"  (row (?s :a) (?v :b))"
                    +")");
    }

    @Test public void testZeroPath_valueNotInGraph_exists() {
        testResults(graph4, PREFIX+"SELECT * { VALUES ?s { :absent :a } FILTER EXISTS { ?s :p* ?v } }",
                    "(table"
                    +"  (row (?s :a))"
                    +")");
    }

    @Test public void testZeroPath_valueNotInGraph_tripleTerm() {
        // The value is for a variable inside a triple term.
        testResults(graph2, PREFIX+"SELECT * { VALUES ?x { :z :c } ?s :p* <<( ?x :p :d )>> }",
                    "(table"
                    +"  (row (?s :a) (?x :c))"
                    +"  (row (?s :b) (?x :c))"
                    +"  (row (?s <<( :c :p :d )>>) (?x :c))"
                    +")");
    }

    @Test public void testZeroPath_termNotInGraph_01() {
        // A term written in the path matches itself, in the graph or not.
        testResults(graph4, PREFIX+"SELECT * { :absent :p* ?v }",
                    "(table"
                    +"  (row (?v :absent))"
                    +")");
    }

    @Test public void testZeroPath_termNotInGraph_02() {
        testResults(graph4, PREFIX+"SELECT * { ?s :p* :absent }",
                    "(table"
                    +"  (row (?s :absent))"
                    +")");
    }

    @Test public void testZeroPath_termNotInGraph_03() {
        // The same with a value for the variable end.
        testResults(graph4, PREFIX+"SELECT * { VALUES ?v { :absent :a } :absent :p* ?v }",
                    "(table"
                    +"  (row (?v :absent))"
                    +")");
    }

    @Test public void testZeroPath_termNotInGraph_04() {
        testResults(graph4, PREFIX+"SELECT * { VALUES ?v { :absent :a } OPTIONAL { :absent :p* ?v . BIND(1 AS ?x) } }",
                    "(table"
                    +"  (row (?v :absent) (?x 1))"
                    +"  (row (?v :a))"
                    +")");
    }

    @Test public void testZeroPath_termNotInGraph_05() {
        testResults(graph4, PREFIX+"SELECT (1 AS ?x) { :absent :p* :absent }",
                    "(table"
                    +"  (row (?x 1))"
                    +")");
    }

    @Test public void testZeroPath_valueNotInGraph_graph() {
        // The nodes are those of the named graph, not of the default graph.
        String data = "PREFIX : <http://example/> :absent :p :z . :g { :a :p :b }";
        DatasetGraph dsg = RDFParser.fromString(data, Lang.TRIG).toDatasetGraph();
        String qs = PREFIX+"SELECT * { VALUES ?s { :absent :a } GRAPH ?g { ?s :p* ?v } }";
        assertEquals(2, RowSetOps.count(QueryExec.dataset(dsg).query(qs).select()));
    }

    // ---- RDF 1.2 triple terms as path endpoints.
    // A triple term containing variables, "<<( ?x :p ?y )>>", is a pattern to be
    // matched by the far end of the path; the nested variables are bound by the match.
    // It is not a graph node, so it can not be used as a path evaluation start point.

    @Test public void testPathTripleTerm_01() {
        // path+ to a triple term pattern. The nested variables must be bound.
        testResults(graph2, PREFIX+"SELECT * { ?s (:p)+ <<( ?x :p ?y )>> }",
                    "(table"
                    +"  (row (?s :a) (?x :c) (?y :d))"
                    +"  (row (?s :b) (?x :c) (?y :d))"
                    +")");
    }

    @Test public void testPathTripleTerm_02() {
        // The same, cross-checked against an equivalent pattern of plain triples.
        String qsPath     = PREFIX+"SELECT ?s ?x ?y { ?s (:p)+ <<( ?x :p ?y )>> }";
        String qsExpected = PREFIX+"SELECT ?s ?x ?y "
                          + "{ { ?s :p <<( ?x :p ?y )>> } UNION { ?s :p ?mid . ?mid :p <<( ?x :p ?y )>> } }";
        test(graph2, qsPath, qsExpected);
    }

    @Test public void testPathTripleTerm_03() {
        // The triple term pattern must constrain the match: ":q", not ":p", inside.
        testResults(graph2, PREFIX+"SELECT * { ?s (:p)+ <<( ?x :q ?y )>> }",
                    "(table (row (?s :g) (?x :h) (?y :i)) )");
    }

    @Test public void testPathTripleTerm_04() {
        // path* : the zero length path match is the triple term itself.
        testResults(graph2, PREFIX+"SELECT * { ?s (:p)* <<( ?x :p ?y )>> }",
                    "(table"
                    +"  (row (?s :a) (?x :c) (?y :d))"
                    +"  (row (?s :b) (?x :c) (?y :d))"
                    +"  (row (?s <<( :c :p :d )>>) (?x :c) (?y :d))"
                    +")");
    }

    @Test public void testPathTripleTerm_05() {
        testResults(graph2, PREFIX+"SELECT * { ?s :p/:p <<( ?x :p ?y )>> }",
                    "(table (row (?s :a) (?x :c) (?y :d)) )");
    }

    @Test public void testPathTripleTerm_06() {
        testResults(graph2, PREFIX+"SELECT * { ?s (:p)? <<( ?x :p ?y )>> }",
                    "(table"
                    +"  (row (?s :b) (?x :c) (?y :d))"
                    +"  (row (?s <<( :c :p :d )>>) (?x :c) (?y :d))"
                    +")");
    }

    @Test public void testPathTripleTerm_07() {
        // Triple term pattern as the start of the path - reverse direction.
        testResults(graph2, PREFIX+"SELECT * { <<( ?x :p ?y )>> (^:p)+ ?s }",
                    "(table"
                    +"  (row (?x :c) (?y :d) (?s :a))"
                    +"  (row (?x :c) (?y :d) (?s :b))"
                    +")");
    }

    @Test public void testPathTripleTerm_08() {
        // A triple term with no variables is a concrete term: unchanged behaviour.
        testResults(graph2, PREFIX+"SELECT * { ?s (:p)+ <<( :c :p :d )>> }",
                    "(table (row (?s :a)) (row (?s :b)) )");
    }

    @Test public void testPathTripleTerm_09() {
        // A triple term is never the subject of a triple: no matches.
        testResults(graph2, PREFIX+"SELECT * { <<( ?x :p ?y )>> (:p)+ ?o }", "(table)");
    }

    @Test public void testPathTripleTerm_10() {
        // Triple term patterns at both ends.
        testResults(graph2, PREFIX+"SELECT * { <<( ?x :p ?y )>> (:p)+ <<( ?a :p ?b )>> }", "(table)");
    }

    @Test public void testPathTripleTerm_11() {
        // The same triple term pattern at both ends.
        testResults(graph2, PREFIX+"SELECT * { <<( ?x :p ?y )>> (:p)+ <<( ?x :p ?y )>> }", "(table)");
    }

    @Test public void testPathTripleTerm_12() {
        // A variable inside the triple term, already bound.
        testResults(graph2, PREFIX+"SELECT * { VALUES ?x { :c } ?s (:p)+ <<( ?x :p ?y )>> }",
                    "(table"
                    +"  (row (?x :c) (?s :a) (?y :d))"
                    +"  (row (?x :c) (?s :b) (?y :d))"
                    +")");
    }

    @Test public void testPathTripleTerm_13() {
        // A variable inside the triple term, already bound to a value that does not match.
        testResults(graph2, PREFIX+"SELECT * { VALUES ?x { :h } ?s (:p)+ <<( ?x :p ?y )>> }", "(table)");
    }

    @Test public void testPathTripleTerm_14() {
        // Nested triple term patterns.
        testResults(graph3, PREFIX+"SELECT * { ?s (:p)+ <<( ?x :p <<( ?y :p ?z )>> )>> }",
                    "(table (row (?s :j) (?x :k) (?y :l) (?z :m)) )");
    }

    /** Check the rows of a query against an SSE table of expected rows. */
    private void testResults(Graph graph, String queryString, String tableString) {
        Table expected = SSE.parseTable(tableString, pmap);
        List<Binding> rows = Iter.iter(QueryExec.graph(graph).query(queryString).select())
                                .map(TestPathQuery::projectNamed).toList();
        List<Binding> rowsExpected = Iter.toList(expected.rows());
        boolean same = ResultsCompare.equalsExact(rows, rowsExpected);

        // Debug. If the test is failing, leave some information around.
        if ( ! same ) {
            System.out.println(queryString);
            System.out.println("Actual:   "+rows);
            System.out.println("Expected: "+rowsExpected);
        }
        assertTrue(same);
    }

    /** Drop internal variables (e.g. the ones introduced by path flattening). */
    private static Binding projectNamed(Binding binding) {
        BindingBuilder builder = Binding.builder();
        binding.vars().forEachRemaining(v -> {
            if ( Var.isNamedVar(v) )
                builder.add(v, binding.get(v));
        });
        return builder.build();
    }

    private long rowCount(Graph graph, String queryString) {
        Query query = QueryFactory.create(queryString);
        RowSet rs = QueryExec.graph(graph).query(query).select();
        return RowSetOps.count(rs);
    }

    private void test(Graph graph, String qsPath, String qsExpected) {
        RowSetRewindable rs1 = exec(graph, qsPath);
        RowSetRewindable rs2 = exec(graph, qsExpected);
        boolean same = rowSetEquals(rs1, rs2);

        // Debug. If the test is failing, leave some information around.
        if ( ! same ) {
            System.out.println(qsPath);
            print("Actual", rs1);
            print("Expected", rs2);
            rowSetEquals(rs1, rs2);
        }
        assertTrue(same);
    }

    private RowSetRewindable exec(Graph g, String qs) {
        Query query = QueryFactory.create(qs);
        RowSet rowset = QueryExec.graph(g).query(query).select();
        return RowSetMem.create(rowset);
    }

    private boolean rowSetEquals(RowSetRewindable rowset1, RowSetRewindable rowset2) {
        return ResultsCompare.equalsExact(rowset1, rowset2);
    }

    private void print(String label, RowSetRewindable rowset) {
        if ( label != null )
            System.out.println(label);
        rowset.reset();
        RowSetOps.out(rowset);
        rowset.reset();
    }
}
