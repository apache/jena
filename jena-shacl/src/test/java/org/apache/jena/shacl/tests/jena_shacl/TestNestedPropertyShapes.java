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

package org.apache.jena.shacl.tests.jena_shacl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.apache.jena.graph.Graph;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFParser;
import org.apache.jena.shacl.ShaclValidator;
import org.apache.jena.shacl.ValidationReport;
import org.apache.jena.shacl.validation.ReportEntry;
import org.apache.jena.shacl.vocabulary.SHACL;
import org.apache.jena.sparql.path.PathFactory;

public class TestNestedPropertyShapes {
    private static final String PREFIXES = """
            PREFIX ex: <http://example.org/>
            PREFIX sh: <http://www.w3.org/ns/shacl#>
            """;
    private static final String PROPERTY_SHAPES = """
            ex:P sh:path ex:p ; sh:property ex:Q .
            ex:Q sh:path ex:q ; sh:minCount 1 .
            """;

    @ParameterizedTest
    @CsvSource(textBlock = """
            'ex:a ex:p ex:v . ex:v ex:q 1 .', ''
            'ex:a ex:p ex:v ; ex:q 1 .', v
            'ex:a ex:q 1 .', ''
            'ex:a ex:p ex:v, ex:w . ex:v ex:q 1 .', w
            'ex:a ex:p ex:v, ex:w ; ex:q 1 .', 'v w'
            """)
    public void directlyTargetedPropertyShape(String data, String failingNodes) {
        Graph shapes = graph(PROPERTY_SHAPES + "ex:P sh:targetNode ex:a .");
        ValidationReport report = ShaclValidator.get().validate(shapes, graph(data));
        Set<Node> expected = failingNodes.isEmpty() ? Set.of() :
                Arrays.stream(failingNodes.split(" ")).map(TestNestedPropertyShapes::node)
                        .collect(Collectors.toSet());
        assertEquals(expected.isEmpty(), report.conforms());
        assertEquals(expected.size(), report.getEntries().size());
        assertEquals(expected, report.getEntries().stream().map(ReportEntry::focusNode)
                .collect(Collectors.toSet()));
        for ( ReportEntry entry : report.getEntries() ) {
            assertEquals(node("Q"), entry.source());
            assertEquals(PathFactory.pathLink(node("q")), entry.resultPath());
            assertEquals(SHACL.MinCountConstraintComponent, entry.sourceConstraintComponent());
            assertNull(entry.value());
        }
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            'ex:S sh:targetNode ex:a ; sh:property ex:P .', true
            'ex:S sh:targetNode ex:a ; sh:and ( ex:P ) .', true
            'ex:S sh:targetNode ex:a ; sh:or ( ex:P ) .', true
            'ex:S sh:targetNode ex:a ; sh:xone ( ex:P ) .', true
            'ex:S sh:targetNode ex:a ; sh:not ex:P .', false
            'ex:S sh:targetNode ex:root ; sh:property [ sh:path ex:r ; sh:qualifiedValueShape ex:P ; sh:qualifiedMinCount 1 ] .', true
            """)
    public void referencedPropertyShape(String target, boolean conforms) {
        Graph shapes = graph(PROPERTY_SHAPES + target);
        Graph valid = graph("ex:root ex:r ex:a . ex:a ex:p ex:v . ex:v ex:q 1 .");
        Graph invalid = graph("ex:root ex:r ex:a . ex:a ex:p ex:v ; ex:q 1 .");
        assertEquals(conforms, ShaclValidator.get().validate(shapes, valid).conforms());
        assertEquals(!conforms, ShaclValidator.get().validate(shapes, invalid).conforms());
    }

    @Test
    public void emptyValuesStillCheckConstraintsOnTheTargetShape() {
        Graph shapes = graph(PROPERTY_SHAPES + "ex:P sh:targetNode ex:a ; sh:minCount 1 .");
        ValidationReport report = ShaclValidator.get().validate(shapes, graph(""));
        assertEquals(1, report.getEntries().size());
        ReportEntry entry = report.getEntries().iterator().next();
        assertEquals(node("a"), entry.focusNode());
        assertEquals(node("P"), entry.source());
        assertEquals(PathFactory.pathLink(node("p")), entry.resultPath());
        assertEquals(SHACL.MinCountConstraintComponent, entry.sourceConstraintComponent());
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            '', 1
            'ex:P sh:deactivated true .', 0
            'ex:Q sh:deactivated true .', 0
            'ex:R sh:deactivated true .', 0
            """)
    public void deeperPropertyShapes(String deactivated, int results) {
        Graph shapes = graph("""
                ex:P sh:targetNode ex:a ; sh:path ex:p ; sh:property ex:Q .
                ex:Q sh:path ex:q ; sh:property ex:R .
                ex:R sh:path ex:r ; sh:minCount 1 .
                """ + deactivated);
        ValidationReport report = ShaclValidator.get().validate(shapes,
                graph("ex:a ex:p ex:v . ex:v ex:q ex:w ."));
        assertEquals(results == 0, report.conforms());
        assertEquals(results, report.getEntries().size());
        if ( results != 0 ) {
            ReportEntry entry = report.getEntries().iterator().next();
            assertEquals(node("w"), entry.focusNode());
            assertEquals(node("R"), entry.source());
            assertEquals(PathFactory.pathLink(node("r")), entry.resultPath());
        }
    }

    private static Graph graph(String text) {
        return RDFParser.fromString(PREFIXES + text, Lang.TTL).toGraph();
    }

    private static Node node(String localName) {
        return NodeFactory.createURI("http://example.org/" + localName);
    }
}
