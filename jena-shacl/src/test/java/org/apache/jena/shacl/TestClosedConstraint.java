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

package org.apache.jena.shacl;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import org.apache.jena.graph.Graph;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFParser;
import org.apache.jena.shacl.engine.ValidationContext;
import org.apache.jena.shacl.engine.constraint.ClosedConstraint;
import org.apache.jena.shacl.parser.Shape;
import org.apache.jena.shacl.validation.ReportEntry;
import org.apache.jena.shacl.validation.VLib;
import org.apache.jena.shacl.validation.event.ConstraintEvaluatedEvent;
import org.apache.jena.shacl.validation.event.ConstraintEvaluatedOnFocusNodeEvent;
import org.apache.jena.shacl.validation.event.ConstraintEvaluatedOnSinglePathNodeEvent;
import org.apache.jena.shacl.vocabulary.SHACL;
import org.apache.jena.sparql.path.PathFactory;
import org.apache.jena.sparql.sse.SSE;

public class TestClosedConstraint {
    private static final String PREFIXES = """
            PREFIX ex: <http://example.org/>
            PREFIX sh: <http://www.w3.org/ns/shacl#>
            """;
    private static final String CLOSED = """
            ex:P sh:closed true ;
                sh:ignoredProperties ( ex:ignored ex:parent ) ;
                sh:property [ sh:path ex:allowed ] .
            """;
    private static final Node FOCUS = NodeFactory.createURI("http://example.org/a");
    private static final Node SHAPE = NodeFactory.createURI("http://example.org/P");
    private static final Node EXTRA = NodeFactory.createURI("http://example.org/extra");

    private static Stream<Arguments> propertyValues() {
        return Stream.of(
                Arguments.of("allowed and ignored", "ex:p", "ex:a ex:p ex:v . ex:v ex:allowed 1 ; ex:ignored 2 .", List.of()),
                Arguments.of("outer properties", "ex:p", "ex:a ex:p ex:v ; ex:extra 9 .", List.of()),
                Arguments.of("forbidden property", "ex:p", "ex:a ex:p ex:v . ex:v ex:extra 2 .", List.of(2)),
                Arguments.of("empty values", "ex:p", "ex:a ex:extra 9 .", List.of()),
                Arguments.of("ignored outer property", "ex:ignored", "ex:a ex:ignored ex:v . ex:v ex:extra 2 .", List.of(2)),
                Arguments.of("several objects", "ex:p", "ex:a ex:p ex:v . ex:v ex:extra 2, 3 .", List.of(2, 3)),
                Arguments.of("several values", "ex:p", "ex:a ex:p ex:v, ex:w . ex:v ex:extra 2 . ex:w ex:extra 2 .", List.of(2, 2)),
                Arguments.of("blank value", "ex:p", "ex:a ex:p [ ex:extra 2 ] .", List.of(2)),
                Arguments.of("literal value", "ex:p", "ex:a ex:p 1 .", List.of()),
                Arguments.of("inverse path", "[ sh:inversePath ex:parent ]", "ex:v ex:parent ex:a ; ex:extra 2 .", List.of(2)),
                Arguments.of("sequence path", "( ex:link ex:p )", "ex:a ex:link ex:middle . ex:middle ex:p ex:v . ex:v ex:extra 2 .", List.of(2)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("propertyValues")
    public void closed_propertyValues(String name, String path, String data, List<Integer> expected) {
        for ( String target : List.of("ex:P sh:targetNode ex:a .", "ex:S sh:targetNode ex:a ; sh:property ex:P .") ) {
            Graph shapes = graph(target + CLOSED + "ex:P sh:path " + path + " .");
            ValidationReport report = ShaclValidator.get().validate(shapes, graph(data));
            checkReport(report, expected);
        }
    }

    @Test public void closed_nodeShape() {
        Graph shapes = graph("ex:P sh:targetNode ex:a ." + CLOSED);
        checkReport(ShaclValidator.get().validate(shapes, graph("ex:a ex:allowed 1 ; ex:ignored 2 .")), List.of());
        checkReport(ShaclValidator.get().validate(shapes, graph("ex:a ex:extra 2, 3 .")), List.of(2, 3));
    }

    @Test public void closed_false() {
        String shapes = "ex:P sh:targetNode ex:a ; sh:path ex:p ; sh:closed false .";
        String data = "ex:a ex:p ex:v . ex:v ex:extra 2 .";
        checkReport(ShaclValidator.get().validate(graph(shapes), graph(data)), List.of());
        assertTrue(events(shapes, data).isEmpty());
    }

    @Test public void closed_complexAllowedPath() {
        Graph shapes = graph("""
                ex:P sh:targetNode ex:a ; sh:path ex:p ; sh:closed true ;
                    sh:property [ sh:path ( ex:extra ex:next ) ] .
                """);
        checkReport(ShaclValidator.get().validate(shapes, graph("ex:a ex:p ex:v . ex:v ex:extra 2 .")), List.of(2));
    }

    @Test public void closed_propertySuccessEvents() {
        String shapes = "ex:P sh:targetNode ex:a ; sh:path ex:p ." + CLOSED;
        List<ConstraintEvaluatedEvent> events = events(shapes, "ex:a ex:p ex:v, ex:w .");
        assertEquals(2, events.size());
        Set<Node> values = Set.of(NodeFactory.createURI("http://example.org/v"), NodeFactory.createURI("http://example.org/w"));
        assertEquals(values, events.stream().flatMap(e->e.getValueNodes().stream()).collect(java.util.stream.Collectors.toSet()));
        events.forEach(e->{
            var event = assertInstanceOf(ConstraintEvaluatedOnSinglePathNodeEvent.class, e);
            assertTrue(event.isValid());
            assertEquals(FOCUS, event.getFocusNode());
            assertEquals(PathFactory.pathLink(NodeFactory.createURI("http://example.org/p")), event.getPath());
        });
    }

    @Test public void closed_propertyFailureEvents() {
        List<ConstraintEvaluatedEvent> events = events("ex:P sh:targetNode ex:a ; sh:path ex:p ." + CLOSED,
                                                     "ex:a ex:p ex:v, ex:w . ex:v ex:extra 2 . ex:w ex:extra 2 .");
        assertEquals(2, events.size());
        events.forEach(e->{
            var event = assertInstanceOf(ConstraintEvaluatedOnSinglePathNodeEvent.class, e);
            assertFalse(event.isValid());
            assertEquals(FOCUS, event.getFocusNode());
            assertEquals(PathFactory.pathLink(EXTRA), event.getPath());
            assertEquals(SSE.parseNode("2"), event.getValueNode());
        });
    }

    @Test public void closed_emptyValueEvents() {
        assertTrue(events("ex:P sh:targetNode ex:a ; sh:path ex:p ." + CLOSED, "ex:a ex:extra 9 .").isEmpty());
    }

    @Test public void closed_selfValueEvent() {
        String shapes = "ex:P sh:targetNode ex:a ; sh:path [ sh:zeroOrMorePath ex:p ] ." + CLOSED;
        List<ConstraintEvaluatedEvent> events = events(shapes, "");
        assertEquals(1, events.size());
        var event = assertInstanceOf(ConstraintEvaluatedOnSinglePathNodeEvent.class, events.get(0));
        assertTrue(event.isValid());
        assertEquals(FOCUS, event.getFocusNode());
        assertEquals(FOCUS, event.getValueNode());
        assertNotNull(event.getPath());
    }

    @Test public void closed_nodeSuccessEvent() {
        List<ConstraintEvaluatedEvent> events = events("ex:P sh:targetNode ex:a ." + CLOSED, "ex:a ex:allowed 1 .");
        assertEquals(1, events.size());
        var event = assertInstanceOf(ConstraintEvaluatedOnFocusNodeEvent.class, events.get(0));
        assertTrue(event.isValid());
        assertEquals(FOCUS, event.getFocusNode());
    }

    private void checkReport(ValidationReport report, List<Integer> expected) {
        assertEquals(expected.isEmpty(), report.conforms());
        assertEquals(expected.size(), report.getEntries().size());
        List<Node> values = new ArrayList<>();
        for ( ReportEntry entry : report.getEntries() ) {
            assertEquals(FOCUS, entry.focusNode());
            assertEquals(PathFactory.pathLink(EXTRA), entry.resultPath());
            assertEquals(SHAPE, entry.source());
            assertEquals(SHACL.ClosedConstraintComponent, entry.sourceConstraintComponent());
            assertEquals(SHACL.Violation, entry.severity().level());
            values.add(entry.value());
        }
        for ( int value : expected )
            assertTrue(values.remove(SSE.parseNode(Integer.toString(value))));
        assertTrue(values.isEmpty());
    }

    private List<ConstraintEvaluatedEvent> events(String shapesText, String dataText) {
        Shapes shapes = Shapes.parse(graph(shapesText));
        Graph data = graph(dataText);
        List<ConstraintEvaluatedEvent> events = new ArrayList<>();
        ValidationContext context = ValidationContext.create(shapes, data, e->{
            if ( e instanceof ConstraintEvaluatedEvent event && event.getConstraint() instanceof ClosedConstraint )
                events.add(event);
        });
        for ( Shape shape : shapes.getTargetShapes() )
            VLib.validateShape(context, data, shape, FOCUS);
        return events;
    }

    private Graph graph(String text) {
        return RDFParser.fromString(PREFIXES + text, Lang.TTL).toGraph();
    }
}
