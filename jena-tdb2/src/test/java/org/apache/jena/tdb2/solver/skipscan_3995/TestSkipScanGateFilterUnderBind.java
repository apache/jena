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

package org.apache.jena.tdb2.solver.skipscan_3995;

import static org.apache.jena.tdb2.solver.skipscan_3995.SkipScanTestLib.assertSkipScanAgrees;
import static org.apache.jena.tdb2.solver.skipscan_3995.SkipScanTestLib.reference;
import static org.apache.jena.tdb2.solver.skipscan_3995.SkipScanTestLib.rows;
import static org.apache.jena.tdb2.solver.skipscan_3995.SkipScanTestLib.tdb2;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.LongAdder;

import org.junit.jupiter.api.Test;

import org.apache.jena.atlas.lib.ListUtils;
import org.apache.jena.sparql.algebra.Op;
import org.apache.jena.sparql.sse.SSE;
import org.apache.jena.tdb2.solver.skipscan.SkipScanRewrite;
import org.apache.jena.tdb2.store.DatasetGraphTDB;

/**
 * Review finding 5 (should fix) - {@code SkipScanRewrite.isSkipScanCandidate}.
 *
 * <p>The gate used to peel exactly one {@code OpFilter} and then exactly one
 * {@code OpExtend}, in that order. But ARQ produces
 * {@code extend(filter(bgp))} - the extend <em>above</em> the filter - for the common
 * {@code SELECT DISTINCT ?s ?c { ... FILTER(...) BIND(str(?s) AS ?c) }} shape, so the gate
 * rejected queries that {@code TransformDistinctPlacement} and {@code TransformSkipScan}
 * handle fine. The fix loops over both operator types until neither applies.</p>
 *
 * <p>The unit tests pin the gate itself; the query-level tests require end-to-end agreement
 * between skip-scan on and off - and, for the shape that is now accepted, that the rewrite
 * actually fires (via {@link SkipScanTestLib#assertSkipScanAgrees}).</p>
 */
public class TestSkipScanGateFilterUnderBind {

    private static final String DATA = """
        :s1 :p :o1 .
        :s1 :p :o2 .
        :x  :p :o3 .
        :s2 :px :o4 .
        """;

    // ---- Unit tests: the gate itself ---------------------------------------

    /**
     * The shape from the review: ARQ compiles {@code FILTER ... BIND ...} to
     * {@code (extend (filter (bgp)))} - extend above filter. The old two-{@code if}s peeled
     * filter first, then extend, and so never reached the BGP.
     */
    @Test
    public void extendAboveFilterIsAccepted() {
        Op op = SSE.parseOp("""
            (distinct (project (?s ?c)
              (extend ((?c (str(?s))))
                (filter (!= ?s <urn:x>)
                  (bgp (?s ?p ?o))))))
            """);
        assertTrue(SkipScanRewrite.isSkipScanCandidate(op),
                   "The gate must accept extend(filter(bgp)) - the shape ARQ produces for FILTER ... BIND ...");
    }

    /** Several filters and extends, interleaved in either order, are all peeled. */
    @Test
    public void repeatedFilterAndExtendAreAccepted() {
        Op op = SSE.parseOp("""
            (distinct (project (?s ?c)
              (extend ((?c (str(?s))))
                (filter (!= ?s <urn:x>)
                  (extend ((?z 42))
                    (filter (> ?o 0)
                      (bgp (?s ?p ?o))))))))
            """);
        assertTrue(SkipScanRewrite.isSkipScanCandidate(op));
    }

    /** The gate still requires a single-triple pattern underneath. */
    @Test
    public void multiTriplePatternIsRejected() {
        Op op = SSE.parseOp("""
            (distinct (project (?s)
              (filter (!= ?s <urn:x>)
                (extend ((?c (str(?s))))
                  (bgp (?s ?p ?o) (:a :b :c))))))
            """);
        assertFalse(SkipScanRewrite.isSkipScanCandidate(op),
                   "A two-triple BGP must not be accepted by the gate.");
    }

    /** Without any filter or extend, the simple shape is still accepted (regression guard). */
    @Test
    public void plainPatternIsAccepted() {
        Op op = SSE.parseOp("(distinct (project (?s) (bgp (?s ?p ?o))))");
        assertTrue(SkipScanRewrite.isSkipScanCandidate(op));
    }

    // ---- Query-level tests --------------------------------------------------

    /**
     * The review's reproduction query: before the gate fix the rewrite declined, so this test
     * would not even exercise the skip scan path ({@code assertSkipScanAgrees} requires it to).
     */
    @Test
    public void filterUnderBindFiresAndAgrees() {
        DatasetGraphTDB dsg = tdb2(DATA);
        assertSkipScanAgrees(dsg, """
            SELECT DISTINCT ?s ?c { ?s :p :o FILTER(?s != :x) BIND(str(?s) AS ?c) }
            """);
    }

    /** The same shape reached through the OpGroup (aggregator) rewrite. */
    @Test
    public void filterUnderBindInGroupByFiresAndAgrees() {
        DatasetGraphTDB dsg = tdb2(DATA);
        assertSkipScanAgrees(dsg, """
            SELECT ?p (COUNT(DISTINCT ?o) AS ?n) { ?s ?p ?o FILTER(?p != :px) BIND(str(?o) AS ?l) } GROUP BY ?p
            """);
    }

    /**
     * Widening the gate must not lead to wrong rewrites when the operators turn out to be
     * non-pushable downstream: here {@code BIND(str(?p) AS ?d)} mentions {@code ?p}, which is
     * outside the projection, so {@code TransformDistinctPlacement} declines and the general
     * machinery runs. The answers must still agree - with skip scan never engaged.
     */
    @Test
    public void nonPushableBindStillAgreesWithoutFiring() {
        DatasetGraphTDB dsg = tdb2(DATA);
        String query = """
            SELECT DISTINCT ?d { ?s :p :o FILTER(?s != :x) BIND(str(?s) AS ?c) BIND(str(?p) AS ?d) }
            """;
        LongAdder ok = new LongAdder();
        var expected = reference(dsg, query);
        var actual = rows(dsg, query, true, ok, null);
        assertTrue(ListUtils.equalsUnordered(expected, actual),
                   () -> "Skip scan on and off disagree: " + expected + " vs " + actual);
        assertEquals(0L, ok.longValue(),
                     "The gate accepted the shape but placement must decline it - no skip scan expected.");
    }
}