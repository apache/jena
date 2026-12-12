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

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.apache.jena.atlas.io.IndentedLineBuffer;
import org.apache.jena.graph.Graph;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.graph.Triple;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFParser;
import org.apache.jena.shacl.ShaclValidator;
import org.apache.jena.shacl.Shapes;
import org.apache.jena.shacl.ValidationReport;
import org.apache.jena.shacl.compact.writer.CompactWriter;
import org.apache.jena.shacl.parser.Shape;
import org.apache.jena.shacl.validation.ReportEntry;
import org.apache.jena.shacl.vocabulary.SHACL;
import org.apache.jena.sparql.path.PathFactory;

public class TestQualifiedValueShapes {
    private static final String PREFIXES = """
            PREFIX ex: <http://example.org/>
            PREFIX sh: <http://www.w3.org/ns/shacl#>
            """;
    private static final String SHAPES = """
            ex:Root sh:targetNode ex:a ; sh:property ex:Q .
            ex:Q sh:path ex:p ; sh:qualifiedValueShape [ sh:nodeKind sh:IRI ] ;
                sh:qualifiedMinCount 1 ; sh:qualifiedValueShapesDisjoint true .
            ex:Other sh:property ex:Q, ex:Sibling .
            ex:Sibling sh:path ex:p ; sh:qualifiedValueShape ex:ClassShape ; sh:qualifiedMinCount 0 .
            ex:ClassShape sh:class ex:C .
            """;

    @ParameterizedTest
    @CsvSource({"qualifiedMinCount, 1, false, 0", "qualifiedMinCount, 1, true, 1",
                "qualifiedMaxCount, 0, false, 1", "qualifiedMaxCount, 0, true, 0"})
    public void siblingFromUntypedParent(String parameter, int limit, boolean member, int results) {
        Graph shapes = graph(SHAPES.replace("sh:qualifiedMinCount 1", "sh:" + parameter + " " + limit));
        Graph data = graph("ex:a ex:p ex:v ." + (member ? "ex:v a ex:C ." : ""));
        ValidationReport report = ShaclValidator.get().validate(shapes, data);
        assertEquals(results == 0, report.conforms());
        assertEquals(results, report.getEntries().size());
        for ( ReportEntry entry : report.getEntries() ) {
            assertEquals(node("a"), entry.focusNode());
            assertEquals(node("Q"), entry.source());
            assertEquals(PathFactory.pathLink(node("p")), entry.resultPath());
            assertEquals(parameter.equals("qualifiedMinCount") ? SHACL.QualifiedMinCountConstraintComponent
                                                             : SHACL.QualifiedMaxCountConstraintComponent,
                         entry.sourceConstraintComponent());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "; sh:qualifiedValueShapesDisjoint false"})
    public void nonDisjointDoesNotRequireSiblings(String disjoint) {
        Shapes shapes = Shapes.parse(graph(SHAPES.replace("; sh:qualifiedValueShapesDisjoint true", disjoint)));
        assertNull(shapes.getShape(node("ClassShape")));
        assertTrue(ShaclValidator.get().validate(shapes, graph("ex:a ex:p ex:v . ex:v a ex:C .")).conforms());
    }

    @Test
    public void emptyValuesStillReportQualifiedMinimum() {
        ValidationReport report = ShaclValidator.get().validate(graph(SHAPES), graph(""));
        assertEquals(1, report.getEntries().size());
        assertEquals(SHACL.QualifiedMinCountConstraintComponent,
                     report.getEntries().iterator().next().sourceConstraintComponent());
    }

    @Test
    public void noSiblingDoesNotExcludeOwnQualifiedShape() {
        Graph shapes = graph(SHAPES.replace("ex:Q, ex:Sibling", "ex:Q"));
        assertTrue(ShaclValidator.get().validate(shapes, graph("ex:a ex:p ex:v .")).conforms());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void customConstraintsOnSiblingDependencies(boolean nested) {
        String constraint = nested ? "ex:ClassShape sh:node ex:Custom . ex:Custom ex:mustFail true ."
                                   : "ex:ClassShape ex:mustFail true .";
        Graph shapes = graph(SHAPES.replace("ex:ClassShape sh:class ex:C .", constraint) + """
                ex:Never a sh:ConstraintComponent ;
                    sh:parameter [ sh:path ex:mustFail ] ;
                    sh:validator [ a sh:SPARQLAskValidator ; sh:ask "ASK { FILTER(false) }" ] .
                """);
        // The custom constraint rejects the sibling, so the value still counts for Q.
        assertTrue(ShaclValidator.get().validate(shapes, graph("ex:a ex:p ex:v .")).conforms());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void siblingsOfNewlyDiscoveredShapes(boolean member) {
        Graph shapes = graph(SHAPES.replace("ex:ClassShape sh:class ex:C .", "") + """
                ex:ClassShape sh:property ex:R .
                ex:R sh:path ex:q ; sh:qualifiedValueShape [ sh:nodeKind sh:IRI ] ;
                    sh:qualifiedMinCount 1 ; sh:qualifiedValueShapesDisjoint true .
                ex:AnotherParent sh:property ex:R, ex:AnotherSibling .
                ex:AnotherSibling sh:path ex:q ; sh:qualifiedValueShape [ sh:class ex:C ] ;
                    sh:qualifiedMinCount 0 .
                """);
        Graph data = graph("ex:a ex:p ex:v . ex:v ex:q ex:w ." + (member ? "ex:w a ex:C ." : ""));
        assertEquals(member, ShaclValidator.get().validate(shapes, data).conforms());
    }

    @Test
    public void siblingsFromMultipleParentsAndRepeatedValidation() {
        Graph shapesGraph = graph(SHAPES + """
                ex:ThirdParent sh:property ex:Q, ex:SecondSibling .
                ex:SecondSibling sh:path ex:p ; sh:qualifiedValueShape ex:SecondClass ; sh:qualifiedMinCount 0 .
                ex:SecondClass sh:class ex:D .
                ex:RepeatedParent sh:property ex:Q, ex:Sibling .
                """);
        Shapes shapes = Shapes.parse(shapesGraph);
        Map<Node, Shape> parsed = new HashMap<>(shapes.getShapeMap());
        Set<Triple> original = shapesGraph.find().toSet();
        for ( String type : new String[]{"C", "D", "C"} ) {
            ValidationReport report = ShaclValidator.get().validate(shapes, graph("ex:a ex:p ex:v . ex:v a ex:" + type + " ."));
            assertFalse(report.conforms());
            assertEquals(1, report.getEntries().size());
            assertEquals(parsed, shapes.getShapeMap());
            parsed.forEach((node, shape)->assertSame(shape, shapes.getShape(node)));
            assertEquals(original, shapesGraph.find().toSet());
        }
    }

    @Test
    public void declaredSiblingRemainsInCompactOutput() {
        Shapes shapes = Shapes.parse(graph(SHAPES + "ex:ClassShape a sh:NodeShape ."));
        Set<Node> names = new HashSet<>();
        shapes.iteratorAll().forEachRemaining(shape->names.add(shape.getShapeNode()));
        assertEquals(Set.of(node("Root"), node("ClassShape")), names);
        IndentedLineBuffer out = new IndentedLineBuffer();
        CompactWriter.print(out, shapes);
        assertTrue(out.asString().contains("shape ex:ClassShape"));
    }

    @Test
    public void siblingDiscoveryCycleReusesParsedRoot() {
        Shapes shapes = Shapes.parse(graph(SHAPES.replace("ex:ClassShape sh:class ex:C .", "") + """
                ex:ClassShape sh:property ex:R .
                ex:R sh:path ex:q ; sh:qualifiedValueShape [ sh:nodeKind sh:IRI ] ;
                    sh:qualifiedMinCount 0 ; sh:qualifiedValueShapesDisjoint true .
                ex:CycleParent sh:property ex:R, ex:CycleSibling .
                ex:CycleSibling sh:path ex:q ; sh:qualifiedValueShape ex:Root ; sh:qualifiedMinCount 0 .
                """));
        assertEquals(1, shapes.numRootShapes());
        assertFalse(ShaclValidator.get().validate(shapes, graph("ex:a ex:p ex:v .")).conforms());
    }

    @Test
    public void unrelatedImplicitShapeIsNotParsed() {
        Shapes shapes = Shapes.parse(graph(SHAPES + "ex:Unused sh:minLength 2 ."));
        assertNull(shapes.getShape(node("Unused")));
        assertEquals(1, shapes.numRootShapes());
    }

    private static Graph graph(String text) {
        return RDFParser.fromString(PREFIXES + text, Lang.TTL).toGraph();
    }

    private static Node node(String localName) {
        return NodeFactory.createURI("http://example.org/" + localName);
    }
}
