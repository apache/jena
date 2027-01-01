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

package org.apache.jena.sparql.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

import org.apache.jena.graph.Graph;
import org.apache.jena.query.ARQ;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.Syntax;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFParser;
import org.apache.jena.riot.system.Prefixes;
import org.apache.jena.sparql.algebra.Op;
import org.apache.jena.sparql.algebra.Table;
import org.apache.jena.sparql.algebra.TableFactory;
import org.apache.jena.sparql.core.DatasetGraphFactory;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.iterator.QueryIterRoot;
import org.apache.jena.sparql.engine.main.QC;
import org.apache.jena.sparql.engine.main.QueryEngineMain;
import org.apache.jena.sparql.exec.QueryExec;
import org.apache.jena.sparql.resultset.ResultsCompare;
import org.apache.jena.sparql.sse.SSE;
import org.apache.jena.sparql.util.Context;

/**
 * Regression tests for GH-4563: Execution of OpDistinct is expected to operate per input binding.
 *                               Before Jena-6.5.0, OpDistinct was applied across all input bindings.
 * <p>
 * Expected results are given as SSE tables and compared as multisets of rows - duplicate rows matter, their order does not.
 */
public class TestDistinctExecution {

    private static Graph graph = RDFParser.fromString("""
            :a :p :x .
            :b :p :x .
            :c :p :y .
            """, Lang.TURTLE)
        .prefixes(Prefixes.adapt(SSE.getPrefixMapRead()))
        .toGraph();

    @Test public void multiplicity_through_outer_values() {
        // The inner DISTINCT operates per its single input binding; the multiplicity of the outer VALUES survives.
        assertResults("SELECT * { VALUES ?z { 1 1 } { SELECT DISTINCT ?o { ?s :p ?o } } }", """
            (table
              (row (?o :x) (?z 1))
              (row (?o :x) (?z 1))
              (row (?o :y) (?z 1))
              (row (?o :y) (?z 1))
            )""");
    }

    @Test public void inner_distinct_folds_extra_pattern_duplicates() {
        // Duplicate ?o solutions from the second triple pattern are folded by the sub-select's DISTINCT ;
        // multiplicity of the outer VALUES still survives.
        assertResults("SELECT * { VALUES ?z { 1 1 } { SELECT DISTINCT ?o { ?s :p ?o . ?s :p ?o2 } } }", """
            (table
              (row (?o :x) (?z 1))
              (row (?o :x) (?z 1))
              (row (?o :y) (?z 1))
              (row (?o :y) (?z 1))
            )""");
    }

    @Test public void values_group_after_sub_select() {
        // Same as multiplicity_through_outer_values with the group order swapped - placement must not change results.
        assertResults("SELECT * { SELECT DISTINCT ?o { ?s :p ?o } } VALUES ?z { 1 1 }", """
            (table
              (row (?o :x) (?z 1))
              (row (?o :x) (?z 1))
              (row (?o :y) (?z 1))
              (row (?o :y) (?z 1))
            )""");
    }

    @Test public void multiplicity_through_union_bindings() {
        // The UNION branches provide two identical input bindings ; each DISTINCT result row appears once per binding.
        assertResults("SELECT * { { { VALUES ?z { 1 } } UNION { VALUES ?z { 1 } } } { SELECT DISTINCT ?o { ?s :p ?o } } }", """
            (table
              (row (?o :x) (?z 1))
              (row (?o :x) (?z 1))
              (row (?o :y) (?z 1))
              (row (?o :y) (?z 1))
            )""");
    }

    @Test public void nested_values_folded_by_inner_distinct() {
        // VALUES ?k duplicates are folded by the innermost DISTINCT (?k is not projected) ; outer multiplicity survives.
        assertResults("SELECT * { VALUES ?z { 1 1 } { SELECT DISTINCT ?o { VALUES ?k { 1 1 } { SELECT DISTINCT ?o { ?s :p ?o } } } } }", """
            (table
              (row (?o :x) (?z 1))
              (row (?o :x) (?z 1))
              (row (?o :y) (?z 1))
              (row (?o :y) (?z 1))
            )""");
    }

    @Test public void distinct_preserves_duplicate_empty_bindings() {
        // VALUES () provides two identical empty input bindings.
        assertResults("SELECT * { VALUES () { () () } { SELECT DISTINCT ?o { ?s :p ?o } } }", """
            (table
              (row (?o :x))
              (row (?o :x))
              (row (?o :y))
              (row (?o :y))
            )""");
    }

    @Test public void distinct_preserves_shared_variable_multiplicity() {
        // The outer VALUES binds the shared variable ?o, not a fresh one.
        assertResults("SELECT * { VALUES ?o { :x :x } { SELECT DISTINCT ?o { ?s :p ?o } } }", """
            (table
              (row (?o :x))
              (row (?o :x))
            )""");
    }

    @Test public void outer_distinct_removes_join_duplicates() {
        // A DISTINCT applied after the join folds the multiplicity back - deduplication still works at its own level.
        assertResults("SELECT DISTINCT * { VALUES ?z { 1 1 } { SELECT DISTINCT ?o { ?s :p ?o } } }", """
            (table
              (row (?o :x) (?z 1))
              (row (?o :y) (?z 1))
            )""");
    }

    @Test public void count_preserves_join_multiplicity() {
        assertResults("SELECT (COUNT(*) AS ?n) { VALUES ?z { 1 1 } { SELECT DISTINCT ?o { ?s :p ?o } } }", """
            (table
              (row (?n 4))
            )""");
    }

    @Test public void distinct_star_preserves_outer_values() {
        // GH-4563: ?foo is introduced by the outer query. Both occurrences survive the join.
        assertResults("SELECT * { VALUES ?foo { :o1 :o1 } { SELECT DISTINCT * { :a :p ?z } } }", """
            (table
              (row (?foo :o1) (?z :x))
              (row (?foo :o1) (?z :x))
            )""");
    }

    @Test public void outer_values_out_of_scope_in_star_subquery() {
        // The inner FILTER must see ?foo as unbound. The outer DISTINCT removes the duplicate after the join.
        assertResults("""
            SELECT DISTINCT * {
                VALUES ?foo { :o1 :o1 }
                { SELECT * { :a :p ?z FILTER(!BOUND(?foo)) } }
            }
            """, "(table (row (?foo :o1) (?z :x)))");
    }

    @Test public void count_and_count_distinct_after_join() {
        assertResults("""
            SELECT (COUNT(*) AS ?n) (COUNT(DISTINCT ?z) AS ?m) {
                VALUES ?s { :a :a }
                { SELECT DISTINCT ?s ?z { ?s :p ?z } }
            }
            """, "(table (row (?n 2) (?m 1)))");
    }

    // The :a group has one value before the join with the two outer rows.
    @Test public void having_after_distinct_rejects_singleton_group() {
        assertResults("""
            SELECT ?s {
                VALUES ?s { :a :a }
                { SELECT ?s { { SELECT DISTINCT ?s ?z { ?s :p ?z } } }
                  GROUP BY ?s HAVING(COUNT(?z) > 1) }
            }
            """, Syntax.syntaxSPARQL_11, "(table (vars ?s))");
    }

    @Test public void having_after_distinct_preserves_outer_duplicates() {
        assertResults("""
            SELECT ?s {
                VALUES ?s { :a :a }
                { SELECT ?s { { SELECT DISTINCT ?s ?z { ?s :p ?z } } }
                  GROUP BY ?s HAVING(COUNT(?z) = 1) }
            }
            """, Syntax.syntaxSPARQL_11, "(table (row (?s :a)) (row (?s :a)))");
    }

    @Test public void having_count_distinct_preserves_outer_duplicates() {
        assertResults("""
            SELECT ?s {
                VALUES ?s { :a :a }
                { SELECT ?s { ?s :p ?z } GROUP BY ?s HAVING(COUNT(DISTINCT ?z) = 1) }
            }
            """, Syntax.syntaxSPARQL_11, "(table (row (?s :a)) (row (?s :a)))");
    }

    @Test public void having_count_distinct_rejects_singleton_group() {
        assertResults("""
            SELECT ?s {
                VALUES ?s { :a :a }
                { SELECT ?s { ?s :p ?z } GROUP BY ?s HAVING(COUNT(DISTINCT ?z) > 1) }
            }
            """, Syntax.syntaxSPARQL_11, "(table (vars ?s))");
    }

    // ARQ extension: SPARQL disallows SELECT * at the same query level as GROUP BY.
    // These should agree with projecting the group key explicitly.
    @Test public void arq_grouped_star_after_distinct_rejects_singleton_group() {
        assertResults("""
            SELECT ?s {
                VALUES ?s { :a :a }
                { SELECT * { { SELECT DISTINCT ?s ?z { ?s :p ?z } } }
                  GROUP BY ?s HAVING(COUNT(?z) > 1) }
            }
            """, Syntax.syntaxARQ, "(table (vars ?s))");
    }

    @Test public void arq_grouped_star_after_distinct_preserves_outer_duplicates() {
        assertResults("""
            SELECT ?s {
                VALUES ?s { :a :a }
                { SELECT * { { SELECT DISTINCT ?s ?z { ?s :p ?z } } }
                  GROUP BY ?s HAVING(COUNT(?z) = 1) }
            }
            """, Syntax.syntaxARQ, "(table (row (?s :a)) (row (?s :a)))");
    }

    @Test public void arq_grouped_star_count_rejects_singleton_group() {
        // Reproduces the grouping problem even without a DISTINCT operator.
        assertResults("""
            SELECT ?s {
                VALUES ?s { :a :a }
                { SELECT * { ?s :p ?z } GROUP BY ?s HAVING(COUNT(?z) > 1) }
            }
            """, Syntax.syntaxARQ, "(table (vars ?s))");
    }

    @Test public void arq_grouped_star_count_distinct_rejects_singleton_group() {
        assertResults("""
            SELECT ?s {
                VALUES ?s { :a :a }
                { SELECT * { ?s :p ?z } GROUP BY ?s HAVING(COUNT(DISTINCT ?z) > 1) }
            }
            """, Syntax.syntaxARQ, "(table (vars ?s))");
    }

    @Test public void arq_grouped_star_count_distinct_preserves_outer_duplicates() {
        assertResults("""
            SELECT ?s {
                VALUES ?s { :a :a }
                { SELECT * { ?s :p ?z } GROUP BY ?s HAVING(COUNT(DISTINCT ?z) = 1) }
            }
            """, Syntax.syntaxARQ, "(table (row (?s :a)) (row (?s :a)))");
    }

    @Test public void arq_grouped_star_hides_having_aggregate() {
        // Inspect the bindings themselves. The declared result variables already omit the internal COUNT variable.
        assertResults("SELECT * { ?s :p ?z } GROUP BY ?z HAVING(COUNT(?s) > 1)",
                      Syntax.syntaxARQ, "(table (row (?z :x)))");
    }

    @Test public void arq_implicit_group_star_hides_having_aggregate() {
        // Without a named group key the surviving group projects to one empty binding.
        assertResults("SELECT * { ?s :p ?z } HAVING(COUNT(?s) > 1)",
                      Syntax.syntaxARQ, "(table (row))");
    }

    // Characterize QueryEngineMain's initial binding API separately from SPARQL projection.
    // ?foo is absent from the query. Without an OpProject it survives in the raw bindings.
    private static final String WITH_INITIAL = """
        (table
          (row (?s :a) (?z :x) (?foo :o1))
          (row (?s :b) (?z :x) (?foo :o1))
          (row (?s :c) (?z :y) (?foo :o1))
        )""";

    private static final String PROJECTED = """
        (table
          (row (?s :a) (?z :x))
          (row (?s :b) (?z :x))
          (row (?s :c) (?z :y))
        )""";

    @Test public void initial_binding_with_star() {
        assertInitialBinding("SELECT * { ?s :p ?z }", WITH_INITIAL);
    }

    @Test public void initial_binding_with_distinct_star() {
        assertInitialBinding("SELECT DISTINCT * { ?s :p ?z }", WITH_INITIAL);
    }

    @Test public void initial_binding_with_distinct_over_star_subquery() {
        assertInitialBinding("SELECT DISTINCT * { { SELECT * { ?s :p ?z } } }", WITH_INITIAL);
    }

    @Test public void initial_binding_with_distinct_star_subquery() {
        assertInitialBinding("SELECT * { { SELECT DISTINCT * { ?s :p ?z } } }", WITH_INITIAL);
    }

    @Test public void initial_binding_with_explicit_projection() {
        assertInitialBinding("SELECT DISTINCT ?s ?z { ?s :p ?z }", PROJECTED);
    }

    @Test public void explicit_projection_over_star_subquery() {
        assertInitialBinding("SELECT DISTINCT ?s ?z { { SELECT * { ?s :p ?z } } }", PROJECTED);
    }

    @Test public void explicit_projection_inside_distinct_star() {
        assertInitialBinding("SELECT DISTINCT * { { SELECT ?s ?z { ?s :p ?z } } }", PROJECTED);
    }

    private static void assertInitialBinding(String queryString, String expectedTable) {
        Query query = parse(queryString, Syntax.syntaxSPARQL_11);
        assertEquals(Set.of("s", "z"), Set.copyOf(query.getResultVars()));
        var dataset = DatasetGraphFactory.wrap(graph);
        var context = Context.setupContextForDataset(ARQ.getContext(), dataset);
        Binding initial = SSE.parseBinding("(row (?foo :o1))");
        Plan plan = QueryEngineMain.getFactory().create(query, dataset, initial, context);
        try {
            assertTable(expectedTable, TableFactory.create(plan.iterator()));
        } finally {
            plan.close();
        }
    }

    @Test public void op_distinct_over_initial_bindings() {
        // Engine level (Op) execution over a root iterator with initial bindings - the QueryIterRoot aspect of GH-4563.
        ExecutionContext execCxt = ExecutionContext.createForGraph(graph);
        Binding initial = SSE.parseBinding("(row (?z 'initial'))");
        Op op = SSE.parseOp("(distinct (project (?o) (bgp (?s :p ?o))))");
        QueryIterator qIter = QC.execute(op, QueryIterRoot.create(initial, execCxt), execCxt);
        Table actualTable = TableFactory.create(qIter);
        assertTable("""
            (table
              (row (?o :x))
              (row (?o :y))
            )""", actualTable);
    }

    // ---

    private static void assertResults(String queryString, String expectedTable) {
        assertResults(queryString, Syntax.defaultSyntax, expectedTable);
    }

    private static void assertResults(String queryString, Syntax syntax, String expectedTable) {
        Query query = parse(queryString, syntax);
        Table actualTable = QueryExec.graph(graph).query(query).table();
        assertTable(expectedTable, actualTable);
    }

    private static Query parse(String queryString, Syntax syntax) {
        Query query = new Query();
        query.setPrefixMapping(SSE.getPrefixMapRead());
        return QueryFactory.parse(query, queryString, null, syntax);
    }

    /** Compare rows as a multiset : duplicate sensitive, order insensitive. */
    private static void assertTable(String expectedSSE, Table actual) {
        Table expected = SSE.parseTable(expectedSSE);
        assertTrue(ResultsCompare.equalsByTerm(actual.toRowSet(), expected.toRowSet()),
            ()->"Expected results:\n"+expected+"\nActual results:\n"+actual);
    }
}
