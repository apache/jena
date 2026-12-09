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
 * software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 *
 *   SPDX-License-Identifier: Apache-2.0
 */

package org.apache.jena.tdb2.solver.skipscan_3995;

import static org.apache.jena.tdb2.solver.skipscan_3995.SkipScanTestLib.assertSkipScanAgrees;
import static org.apache.jena.tdb2.solver.skipscan_3995.SkipScanTestLib.tdb2;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import org.apache.jena.atlas.lib.ListUtils;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.binding.BindingFactory;
import org.apache.jena.tdb2.store.DatasetGraphTDB;

/**
 * Review finding 1 (blocking) - {@code PatternQuery}: the synthetic union-graph variable.
 *
 * <p>The graph slot of a union-graph pattern used to be allocated as an ordinary, user-writable
 * name: {@code new VarAlloc("G").allocVar()} is always {@code ?G0}. A query that really uses
 * {@code ?G0} then produced two identical variables in slots 0 and 1, so
 * {@code TuplePatternSpec.create} built an equality link forcing <em>graph = subject</em> - and
 * rows were silently dropped. The fix allocates the synthetic variable under the anonymous
 * marker: {@code ??G}, which cannot be written in SPARQL.</p>
 *
 * <p>The data deliberately includes a self-named graph - one whose name is also the subject URI
 * of a triple it contains - so that the old code's "graph = subject" constraint yields wrong,
 * non-empty answers rather than none at all. Each query runs with skip scan on and off via
 * {@link SkipScanTestLib#assertSkipScanAgrees}, which requires the rewrite to actually fire.</p>
 */
public class TestUnionGraphVariableCollision {

    private static final String DATA = """
        <http://example/g1>   { :s2 :p :b1 . }
        <http://example/s1>   { :a :p :x . }
        <http://example/self> { <http://example/self> :p :self . }
        """;

    private static final String UNION = "GRAPH <urn:x-arq:UnionGraph>";

    /** The review's first reproduction: ?G0 as the only projected variable. */
    @Test
    public void distinctSubjectNamedG0() {
        DatasetGraphTDB dsg = tdb2(DATA);
        assertSkipScanAgrees(dsg, "SELECT DISTINCT ?G0 { " + UNION + " { ?G0 ?p ?o } }");
    }

    /** Two projected variables including the colliding name. */
    @Test
    public void distinctSubjectAndPredicateNamedG0() {
        DatasetGraphTDB dsg = tdb2(DATA);
        assertSkipScanAgrees(dsg, "SELECT DISTINCT ?G0 ?p { " + UNION + " { ?G0 ?p ?o } }");
    }

    /** The colliding name projected away entirely. */
    @Test
    public void distinctObjectWithUnprojectedG0() {
        DatasetGraphTDB dsg = tdb2(DATA);
        assertSkipScanAgrees(dsg, "SELECT DISTINCT ?o { " + UNION + " { ?G0 ?p ?o } }");
    }

    /** The collision in the predicate position (the review saw zero rows there). */
    @Test
    public void distinctSubjectWithG0AsPredicate() {
        DatasetGraphTDB dsg = tdb2(DATA);
        assertSkipScanAgrees(dsg, "SELECT DISTINCT ?s { " + UNION + " { ?s ?G0 ?o } }");
    }

    /** The collision through the OpGroup (aggregator) rewrite: GROUP BY ?G0. */
    @Test
    public void groupBySubjectNamedG0() {
        DatasetGraphTDB dsg = tdb2(DATA);
        assertSkipScanAgrees(dsg, """
            SELECT ?G0 (COUNT(DISTINCT ?o) AS ?n) { GRAPH <urn:x-arq:UnionGraph> { ?G0 ?p ?o } } GROUP BY ?G0
            """);
    }

    /** Control: a non-colliding name (?G1) agreed even before the fix - guard against regressions. */
    @Test
    public void distinctSubjectNamedG1Control() {
        DatasetGraphTDB dsg = tdb2(DATA);
        assertSkipScanAgrees(dsg, "SELECT DISTINCT ?G1 { " + UNION + " { ?G1 ?p ?o } }");
    }

    /**
     * Sanity check on the data itself: the union spans all three named graphs and the reference
     * (skip scan off) answer is the expected subject set - so the agreement tests above are not
     * comparing two equally-wrong empty answers.
     */
    @Test
    public void datasetSanity() {
        DatasetGraphTDB dsg = tdb2(DATA);
        List<Binding> rows = SkipScanTestLib.reference(dsg,
            "SELECT DISTINCT ?s { " + UNION + " { ?s ?p ?o } }");
        List<Binding> expected = List.of(
            BindingFactory.binding(Var.alloc("s"), NodeFactory.createURI("http://example/s2")),
            BindingFactory.binding(Var.alloc("s"), NodeFactory.createURI("http://example/a")),
            BindingFactory.binding(Var.alloc("s"), NodeFactory.createURI("http://example/self")));
        assertTrue(ListUtils.equalsUnordered(expected, rows),
                   () -> "Reference answer over the union graph is not { :s2, :a, :self }: " + rows);
    }
}