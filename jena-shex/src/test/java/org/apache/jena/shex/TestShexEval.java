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

package org.apache.jena.shex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.jena.graph.Graph;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFParser;
import org.apache.jena.riot.system.PrefixMapFactory;
import org.apache.jena.shex.expressions.ShapeExprTripleExpr;
import org.apache.jena.shex.expressions.TripleConstraint;
import org.apache.jena.shex.sys.ValidationContext;
import org.junit.Test;

public class TestShexEval {

    private static final String PREFIX = "PREFIX : <http://a.example/>\n";
    private static final Node SHAPE_S = NodeFactory.createURI("http://a.example/S");
    private static final Node FOCUS_S1 = NodeFactory.createURI("http://a.example/s1");
    private static final Node FOCUS_X = NodeFactory.createURI("http://a.example/x");

    private static boolean validates(String schemaBody, String dataBody, Node shape, Node focus) {
        ShexSchema schema = Shex.schemaFromString(PREFIX + schemaBody);
        Graph graph = RDFParser.fromString(PREFIX + dataBody, Lang.TURTLE).toGraph();
        ShexReport report = ShexValidator.get().validate(graph, schema, shape, focus);
        return report.conforms();
    }

    // ---- Inverse constraint neighbourhood partitioning ----

    private static final String INVERSE_DISCRIM_SCHEMA = """
            :S {
              ^:p1 @:A ;
              ^:p1 @:B
            }
            :A { :p2 [ "A" ] }
            :B { :p2 [ "B" ] }
            """;

    @Test
    public void inverse_eachOf_discrim_pass() {
        String data = """
                _:in1 :p1 :s1 ; :p2 "A" .
                _:in2 :p1 :s1 ; :p2 "B" .
                """;
        assertTrue(validates(INVERSE_DISCRIM_SCHEMA, data, SHAPE_S, FOCUS_S1));
    }

    @Test
    public void inverse_eachOf_discrim_fail_wrong_value() {
        String data = """
                _:in1 :p1 :s1 ; :p2 "A" .
                _:in2 :p1 :s1 ; :p2 "C" .
                """;
        assertFalse(validates(INVERSE_DISCRIM_SCHEMA, data, SHAPE_S, FOCUS_S1));
    }

    @Test
    public void inverse_eachOf_discrim_fail_extra_arc() {
        String data = """
                _:in1 :p1 :s1 ; :p2 "A" .
                _:in2 :p1 :s1 ; :p2 "B" .
                _:in3 :p1 :s1 ; :p2 "A" .
                """;
        assertFalse(validates(INVERSE_DISCRIM_SCHEMA, data, SHAPE_S, FOCUS_S1));
    }

    @Test
    public void inverse_eachOf_discrim_fail_missing_arc() {
        String data = """
                _:in1 :p1 :s1 ; :p2 "A" .
                """;
        assertFalse(validates(INVERSE_DISCRIM_SCHEMA, data, SHAPE_S, FOCUS_S1));
    }

    @Test
    public void inverse_selfLoop_forwardAndInverse_pass() {
        String schema = """
                :S {
                  :p1 [ :s1 ] ;
                  ^:p1 [ :s1 ]
                }
                """;
        String data = ":s1 :p1 :s1 .\n";
        assertTrue(validates(schema, data, SHAPE_S, FOCUS_S1));
    }

    @Test
    public void inverse_selfLoop_forwardAndInverse_fail() {
        String schema = """
                :S {
                  :p1 [ :s1 ] ;
                  ^:p1 [ :other ]
                }
                """;
        String data = ":s1 :p1 :s1 .\n";
        assertFalse(validates(schema, data, SHAPE_S, FOCUS_S1));
    }

    @Test
    public void inverse_selfLoop_forwardOnly_pass() {
        String schema = ":S { :p1 . }\n";
        String data = ":s1 :p1 :s1 .\n";
        assertTrue(validates(schema, data, SHAPE_S, FOCUS_S1));
    }

    @Test
    public void inverse_selfLoop_inverseOnly_pass() {
        String schema = ":S { ^:p1 . }\n";
        String data = ":s1 :p1 :s1 .\n";
        assertTrue(validates(schema, data, SHAPE_S, FOCUS_S1));
    }

    @Test
    public void inverse_closed_allowsUnmentionedIncoming_pass() {
        String schema = """
                :S CLOSED {
                  ^:p1 @:A ;
                  ^:p1 @:B
                }
                :A { :p2 [ "A" ] }
                :B { :p2 [ "B" ] }
                """;
        String data = """
                _:in1 :p1 :s1 ; :p2 "A" .
                _:in2 :p1 :s1 ; :p2 "B" .
                _:in3 :p3 :s1 .
                """;
        assertTrue(validates(schema, data, SHAPE_S, FOCUS_S1));
    }

    @Test
    public void inverse_closed_rejectsOutgoing_fail() {
        String schema = """
                :S CLOSED {
                  ^:p1 @:A ;
                  ^:p1 @:B
                }
                :A { :p2 [ "A" ] }
                :B { :p2 [ "B" ] }
                """;
        String data = """
                _:in1 :p1 :s1 ; :p2 "A" .
                _:in2 :p1 :s1 ; :p2 "B" .
                :s1 :p3 "out" .
                """;
        assertFalse(validates(schema, data, SHAPE_S, FOCUS_S1));
    }

    @Test
    public void inverse_closed_selfLoop_inverseOnly_fail() {
        String schema = ":S CLOSED { ^:p1 . }\n";
        String data = ":s1 :p1 :s1 .\n";
        assertFalse(validates(schema, data, SHAPE_S, FOCUS_S1));
    }

    @Test
    public void inverse_extra_appliesOnlyToOutgoing_fail() {
        String schema = """
                :S EXTRA :p1 {
                  ^:p1 @:A
                }
                :A { :p2 [ "A" ] }
                """;
        String data = """
                _:in1 :p1 :s1 ; :p2 "A" .
                _:in2 :p1 :s1 ; :p2 "B" .
                """;
        assertFalse(validates(schema, data, SHAPE_S, FOCUS_S1));
    }

    @Test
    public void inverse_oneOf_forwardOrInverse() {
        String schema = ":S { :p1 . | ^:p1 . }\n";
        assertTrue(validates(schema, ":s1 :p1 :o1 .\n", SHAPE_S, FOCUS_S1));
        assertTrue(validates(schema, ":s0 :p1 :s1 .\n", SHAPE_S, FOCUS_S1));
        assertFalse(validates(schema, ":s1 :p1 :o1 . :s0 :p1 :s1 .\n", SHAPE_S, FOCUS_S1));
    }

    @Test
    public void inverse_groupCardinality() {
        String schema = ":S { ( ^:p1 . ; ^:p2 . )* }\n";
        assertTrue(validates(schema, "", SHAPE_S, FOCUS_S1));
        assertTrue(validates(schema, "_:a :p1 :s1 . _:b :p2 :s1 .\n", SHAPE_S, FOCUS_S1));
        assertFalse(validates(schema, "_:a :p1 :s1 .\n", SHAPE_S, FOCUS_S1));
    }

    // ---- Zero-minimum group cardinality ----

    @Test
    public void card_zeroOrMore_fail_partial() {
        String schema = ":S { ( :a . ; :b . )* }\n";
        assertFalse(validates(schema, ":x :a \"1\" .\n", SHAPE_S, FOCUS_X));
    }

    @Test
    public void card_zeroOrMore_pass_and_fail() {
        String schema = ":S { ( :a . ; :b . )* }\n";
        assertTrue(validates(schema, "", SHAPE_S, FOCUS_X));
        assertTrue(validates(schema, ":x :a \"1\" ; :b \"1\" .\n", SHAPE_S, FOCUS_X));
        assertTrue(validates(schema, ":x :a \"1\", \"2\" ; :b \"1\", \"2\" .\n", SHAPE_S, FOCUS_X));
        assertFalse(validates(schema, ":x :a \"1\", \"2\" ; :b \"1\" .\n", SHAPE_S, FOCUS_X));
    }

    @Test
    public void card_optional_fail_partial() {
        String schema = ":S { ( :a . ; :b . )? }\n";
        assertFalse(validates(schema, ":x :a \"1\" .\n", SHAPE_S, FOCUS_X));
    }

    @Test
    public void card_optional_pass_and_fail_exceedingMax() {
        String schema = ":S { ( :a . ; :b . )? }\n";
        assertTrue(validates(schema, "", SHAPE_S, FOCUS_X));
        assertTrue(validates(schema, ":x :a \"1\" ; :b \"1\" .\n", SHAPE_S, FOCUS_X));
        assertFalse(validates(schema, ":x :a \"1\", \"2\" ; :b \"1\", \"2\" .\n", SHAPE_S, FOCUS_X));
    }

    @Test
    public void card_zeroToTwo_fail_partialSecond() {
        String schema = ":S { ( :a . ; :b . ){0,2} }\n";
        assertFalse(validates(schema, ":x :a \"1\", \"2\" ; :b \"1\" .\n", SHAPE_S, FOCUS_X));
    }

    @Test
    public void card_zeroToTwo_pass_and_fail_exceedingMax() {
        String schema = ":S { ( :a . ; :b . ){0,2} }\n";
        assertTrue(validates(schema, "", SHAPE_S, FOCUS_X));
        assertTrue(validates(schema, ":x :a \"1\", \"2\" ; :b \"1\", \"2\" .\n", SHAPE_S, FOCUS_X));
        assertFalse(validates(schema, ":x :a \"1\", \"2\", \"3\" ; :b \"1\", \"2\", \"3\" .\n", SHAPE_S, FOCUS_X));
    }

    @Test
    public void card_exactZero_pass_empty_fail_nonEmpty() {
        String schema = ":S { ( :a . ){0} }\n";
        assertTrue(validates(schema, "", SHAPE_S, FOCUS_X));
        assertFalse(validates(schema, ":x :a \"1\" .\n", SHAPE_S, FOCUS_X));
    }

    @Test
    public void card_nested_zeroMin() {
        String schema = ":S { ( ( :a . ; :b . )* ; :c . )* }\n";
        assertTrue(validates(schema, "", SHAPE_S, FOCUS_X));
        assertTrue(validates(schema, ":x :c \"1\" .\n", SHAPE_S, FOCUS_X));
        assertTrue(validates(schema, ":x :a \"1\" ; :b \"1\" ; :c \"1\" .\n", SHAPE_S, FOCUS_X));
        assertFalse(validates(schema, ":x :a \"1\" ; :c \"1\" .\n", SHAPE_S, FOCUS_X));
        assertFalse(validates(schema, ":x :a \"1\" ; :b \"1\" .\n", SHAPE_S, FOCUS_X));
    }

    @Test
    public void card_nullableTarget_minPositive() {
        assertTrue(validates(":S { ( :a .* )+ }\n", "", SHAPE_S, FOCUS_X));
        assertTrue(validates(":S { ( :a .? ){2} }\n", ":x :a \"1\" .\n", SHAPE_S, FOCUS_X));
        assertFalse(validates(":S { ( :a .? ){2} }\n", ":x :a \"1\", \"2\", \"3\" .\n", SHAPE_S, FOCUS_X));
    }

    @Test
    public void card_zeroOrMore_sharedPredicate_inEachOf() {
        String schema = ":S { ( :a [ :v1 ] ; :b . )* ; :a [ :v2 ] }\n";
        assertTrue(validates(schema, ":x :a :v2 .\n", SHAPE_S, FOCUS_X));
        assertTrue(validates(schema, ":x :a :v1, :v2 ; :b \"1\" .\n", SHAPE_S, FOCUS_X));
        assertFalse(validates(schema, ":x :a :v1, :v2 .\n", SHAPE_S, FOCUS_X));
    }

    @Test
    public void inverse_closed_extra_unmentionedForward_fail() {
        String schema = ":S EXTRA :p1 CLOSED { ^:p1 . }\n";
        assertTrue(validates(schema, "_:in1 :p1 :s1 .\n", SHAPE_S, FOCUS_S1));
        assertFalse(validates(schema, "_:in1 :p1 :s1 . :s1 :p1 :o1 .\n", SHAPE_S, FOCUS_S1));
    }

    @Test
    public void card_zeroMin_withExtra() {
        String star = ":S EXTRA :a { ( :a [ 1 ] ; :b . )* }\n";
        assertTrue(validates(star, ":x :a 2 .\n", SHAPE_S, FOCUS_X));
        assertFalse(validates(star, ":x :a 1 .\n", SHAPE_S, FOCUS_X));
        assertTrue(validates(star, ":x :a 1 ; :b 10 ; :a 2 .\n", SHAPE_S, FOCUS_X));

        String opt = ":S EXTRA :a { ( :a [ 1 ] ; :b . )? }\n";
        assertTrue(validates(opt, ":x :a 2 .\n", SHAPE_S, FOCUS_X));
        assertFalse(validates(opt, ":x :a 1 .\n", SHAPE_S, FOCUS_X));
        assertTrue(validates(opt, ":x :a 1 ; :b 10 ; :a 2 .\n", SHAPE_S, FOCUS_X));

        String exactZero = ":S EXTRA :a { ( :a [ 1 ] ){0} }\n";
        assertTrue(validates(exactZero, ":x :a 2 .\n", SHAPE_S, FOCUS_X));
        assertFalse(validates(exactZero, ":x :a 1 .\n", SHAPE_S, FOCUS_X));

        String closedExtra = ":S CLOSED EXTRA :a { ( :a [ 1 ] ; :b . )* }\n";
        assertTrue(validates(closedExtra, ":x :a 2 .\n", SHAPE_S, FOCUS_X));
        assertFalse(validates(closedExtra, ":x :a 2 ; :c 3 .\n", SHAPE_S, FOCUS_X));
        assertTrue(validates(closedExtra, ":x :a 1 ; :b 10 ; :a 2 .\n", SHAPE_S, FOCUS_X));
    }

    private static void assertSatisfiesWithoutReportPollution(String schemaBody, String dataBody, Node shapeLabel, Node focus) {
        ShexSchema schema = Shex.schemaFromString(PREFIX + schemaBody);
        Graph graph = RDFParser.fromString(PREFIX + dataBody, Lang.TURTLE).toGraph();
        ValidationContext vCxt = new ValidationContext(graph, schema);
        ShexShape shape = schema.get(shapeLabel);
        assertTrue(shape.satisfies(vCxt, focus));
        assertFalse("Expected no report entries after conforming backtracking evaluation: " + vCxt.getReportItems(),
                    vCxt.hasEntries());
        assertTrue(vCxt.getReportItems().isEmpty());
    }

    @Test
    public void backtracking_doesNotPolluteValidationContext() {
        // Multi-partition EachOf (forward shared predicate and inverse shared predicate)
        assertSatisfiesWithoutReportPollution(
                ":S { ( :a [ :v1 ] ; :b . )* ; :a [ :v2 ] }\n",
                ":x :a :v1, :v2 ; :b \"1\" .\n",
                SHAPE_S, FOCUS_X);
        assertSatisfiesWithoutReportPollution(
                INVERSE_DISCRIM_SCHEMA,
                "_:in1 :p1 :s1 ; :p2 \"A\" .\n_:in2 :p1 :s1 ; :p2 \"B\" .\n",
                SHAPE_S, FOCUS_S1);

        // Multi-partition and empty-padded Cardinality
        assertSatisfiesWithoutReportPollution(
                ":S { ( :a [ 1 ] | :a [ 2 ] ){2} }\n",
                ":x :a 1, 2 .\n",
                SHAPE_S, FOCUS_X);
        assertSatisfiesWithoutReportPollution(
                ":S { ( :a .? ){2} }\n",
                ":x :a \"1\" .\n",
                SHAPE_S, FOCUS_X);

        // Multi-branch OneOf
        assertSatisfiesWithoutReportPollution(
                ":S { :a [ 1 ] {2} | :a [ 2 ] }\n",
                ":x :a 2 .\n",
                SHAPE_S, FOCUS_X);

        // EXTRA with non-matching sibling arcs evaluated in same predicate bucket
        assertSatisfiesWithoutReportPollution(
                ":S EXTRA :a { :a [ 1 ] ; :a IRI }\n",
                ":x :a 1, <http://a.example/u> .\n",
                SHAPE_S, FOCUS_X);

        // CLOSED failure after an earlier OneOf branch failed and second branch succeeded:
        // report reason must not leak the discarded branch's NodeConstraint error.
        ShexSchema closedSchema = Shex.schemaFromString(PREFIX + ":S CLOSED { ( :a [ 1 ] | :a [ 2 ] ) }\n");
        Graph closedData = RDFParser.fromString(PREFIX + ":x :a 2 ; :unmentioned 9 .\n", Lang.TURTLE).toGraph();
        ShexReport report = ShexValidator.get().validate(closedData, closedSchema, SHAPE_S, FOCUS_X);
        assertFalse(report.conforms());
        List<ShexRecord> records = new ArrayList<>();
        report.forEachReport(records::add);
        assertEquals(1, records.size());
        assertEquals("Failed", records.get(0).reason);
    }

    @Test
    public void tripleConstraint_nullValueExpr_programmatic() {
        Node pred = NodeFactory.createURI("http://a.example/p1");
        TripleConstraint tc = new TripleConstraint(null, pred, false, null, null, null);
        ShapeExprTripleExpr shapeExpr = ShapeExprTripleExpr.newBuilder().shapeExpr(tc).build();
        ShexShape shape = new ShexShape(SHAPE_S, shapeExpr);
        ShexSchema schema = ShexSchema.shapes(null, null, PrefixMapFactory.emptyPrefixMap(), null,
                                              List.of(shape), List.of(), List.of(), Map.of());

        Graph conforming = RDFParser.fromString(PREFIX + ":s1 :p1 :o1 .\n", Lang.TURTLE).toGraph();
        assertTrue(ShexValidator.get().validate(conforming, schema, SHAPE_S, FOCUS_S1).conforms());

        Graph empty = RDFParser.fromString(PREFIX, Lang.TURTLE).toGraph();
        assertFalse(ShexValidator.get().validate(empty, schema, SHAPE_S, FOCUS_S1).conforms());
    }
}
