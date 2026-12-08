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

package org.apache.jena.shacl.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.apache.jena.atlas.iterator.Iter;
import org.apache.jena.graph.Graph;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.graph.Triple;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFParser;
import org.apache.jena.shacl.ShaclValidator;
import org.apache.jena.shacl.Shapes;
import org.apache.jena.shacl.engine.Targets;
import org.apache.jena.shacl.parser.ShapesParser;
import org.apache.jena.shacl.sys.C;
import org.apache.jena.shacl.validation.ReportEntry;
import org.apache.jena.shacl.vocabulary.SHACL;
import org.apache.jena.sparql.graph.NodeConst;
import org.apache.jena.sparql.path.P_Link;

public class TestImplicitClassTargets {
    private static final String PREFIXES = """
            PREFIX ex: <http://example.org/>
            PREFIX sh: <http://www.w3.org/ns/shacl#>
            PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
            """;
    private static final Node PERSON = node("Person");
    private static final Node BAD = node("bad");
    private static final Node EXPLICIT = node("explicit");

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void directTypes(boolean propertyShape) {
        check(propertyShape, "ex:Person a rdfs:Class, " + shapeType(propertyShape) + " .", BAD);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void inheritedShapeType(boolean propertyShape) {
        check(propertyShape, """
                ex:ShapeType rdfs:subClassOf %s .
                ex:Person a rdfs:Class, ex:ShapeType .
                """.formatted(shapeType(propertyShape)), BAD);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void inheritedShapeAndClassTypes(boolean propertyShape) {
        check(propertyShape, """
                ex:ShapeClass rdfs:subClassOf rdfs:Class, %s .
                ex:Person a ex:ShapeClass .
                """.formatted(shapeType(propertyShape)), BAD);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void transitiveShapeType(boolean propertyShape) {
        check(propertyShape, """
                ex:ShapeType rdfs:subClassOf %s .
                ex:SpecialShapeType rdfs:subClassOf ex:ShapeType .
                ex:Person a rdfs:Class, ex:SpecialShapeType .
                """.formatted(shapeType(propertyShape)), BAD);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void cyclicShapeTypes(boolean propertyShape) {
        check(propertyShape, """
                ex:ShapeType rdfs:subClassOf ex:SpecialShapeType, %s .
                ex:SpecialShapeType rdfs:subClassOf ex:ShapeType .
                ex:Person a rdfs:Class, ex:SpecialShapeType .
                """.formatted(shapeType(propertyShape)), BAD);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void multipleTypesDoNotDuplicateTargets(boolean propertyShape) {
        Shapes shapes = check(propertyShape, """
                ex:ShapeClass rdfs:subClassOf rdfs:Class, %s .
                ex:Person a ex:ShapeClass, %s .
                """.formatted(shapeType(propertyShape), shapeType(propertyShape)), BAD);
        assertEquals(1, shapes.getShape(PERSON).getTargets().size());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void explicitAndImplicitTargets(boolean propertyShape) {
        check(propertyShape, """
                ex:ShapeClass rdfs:subClassOf rdfs:Class, %s .
                ex:Person a ex:ShapeClass ; sh:targetNode ex:explicit .
                """.formatted(shapeType(propertyShape)), BAD, EXPLICIT);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void nestedShapeRetainsItsImplicitTarget(boolean propertyShape) {
        Shapes shapes = check(propertyShape, """
                ex:ShapeClass rdfs:subClassOf rdfs:Class, %s .
                ex:Person a ex:ShapeClass .
                ex:Outer a sh:NodeShape ; sh:targetNode ex:good ; %s ex:Person .
                """.formatted(shapeType(propertyShape), propertyShape ? "sh:property" : "sh:node"), BAD);
        assertEquals(2, shapes.getTargetShapes().size());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void shapeWithoutClassHasNoImplicitTarget(boolean propertyShape) {
        check(propertyShape, """
                ex:ShapeType rdfs:subClassOf %s .
                ex:Person a ex:ShapeType ; sh:targetNode ex:explicit .
                """.formatted(shapeType(propertyShape)), EXPLICIT);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void classWithoutShapeTypeHasNoImplicitTarget(boolean propertyShape) {
        check(propertyShape, "ex:Person a rdfs:Class ; sh:targetNode ex:explicit .", EXPLICIT);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void declaredShapeWithoutClassHasNoTarget(boolean propertyShape) {
        Shapes shapes = parse(propertyShape, """
                ex:ShapeType rdfs:subClassOf %s .
                ex:Person a ex:ShapeType .
                """.formatted(shapeType(propertyShape)));
        var shape = shapes.getShape(PERSON);
        assertNotNull(shape);
        assertFalse(shape.hasTarget());
        assertEquals(0, shapes.numRootShapes());
        assertFalse(shapes.iterator().hasNext());
        assertEquals(List.of(shape), Iter.toList(shapes.iteratorAll()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"sh:node ex:Person", "sh:not ex:Person", "sh:and (ex:Person)",
                            "sh:or (ex:Person)", "sh:xone (ex:Person)",
                            "sh:property [ sh:path ex:name ; sh:qualifiedValueShape ex:Person ; sh:qualifiedMinCount 1 ]"})
    public void nestedConstraintRetainsImplicitTarget(String constraint) {
        Shapes shapes = parse(false, """
                ex:ShapeClass rdfs:subClassOf rdfs:Class, sh:NodeShape .
                ex:Person a ex:ShapeClass .
                ex:Outer sh:targetNode ex:good ; %s .
                """.formatted(constraint));
        assertEquals(1, shapes.getShape(PERSON).getTargets().size());
        assertEquals(2, shapes.numRootShapes());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void standaloneParsingUsesInheritedShapeType(boolean propertyShape) {
        Graph graph = graph("""
                ex:ShapeClass rdfs:subClassOf rdfs:Class, %s .
                ex:Person a ex:ShapeClass .
                """.formatted(shapeType(propertyShape))
                + (propertyShape ? "ex:Person sh:path ex:name ." : ""));
        var shape = ShapesParser.parseShape(new HashMap<>(), graph, PERSON);
        assertEquals(1, shape.getTargets().size());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void selectedRootsDoNotRestrictNestedImplicitTargets(boolean inherited) {
        Graph graph = graph("""
                ex:ShapeClass rdfs:subClassOf rdfs:Class, sh:NodeShape .
                ex:Person a %s .
                ex:Outer sh:targetNode ex:good ; sh:node ex:Person .
                """.formatted(inherited ? "ex:ShapeClass" : "rdfs:Class, sh:NodeShape"));
        Targets targets = ShapesParser.targets(graph);
        targets.implicitClassTargets.remove(PERSON);
        targets.allTargets.remove(PERSON);
        var parsed = ShapesParser.parseShapes(graph, targets);
        assertEquals(1, parsed.get(PERSON).getTargets().size());
    }

    @Test
    public void selectedParsingUsesCurrentGraphTypes() {
        Graph graph = graph("""
                ex:Person a rdfs:Class, sh:NodeShape .
                ex:Outer sh:targetNode ex:good ; sh:node ex:Person .
                """);
        Targets targets = ShapesParser.targets(graph);
        graph.delete(Triple.create(PERSON, NodeConst.nodeRDFType, C.rdfsClass));
        assertFalse(ShapesParser.parseShapes(graph, targets).get(PERSON).hasTarget());
        graph.add(Triple.create(PERSON, NodeConst.nodeRDFType, C.rdfsClass));
        assertEquals(1, ShapesParser.parseShapes(graph, targets).get(PERSON).getTargets().size());
    }

    @Test
    public void reparsingRefreshesInheritedTypes() {
        Graph graph = graph("""
                ex:ShapeClass rdfs:subClassOf rdfs:Class, sh:NodeShape .
                ex:Person a ex:ShapeClass .
                """);
        Shapes first = Shapes.parse(graph);
        assertEquals(1, first.numRootShapes());
        Triple classType = Triple.create(node("ShapeClass"), NodeConst.rdfsSubclassOf, C.rdfsClass);
        graph.delete(classType);
        assertEquals(0, Shapes.parse(graph).numRootShapes());
        assertEquals(1, first.getShape(PERSON).getTargets().size());
        graph.add(classType);
        assertEquals(1, Shapes.parse(graph).numRootShapes());
    }

    private static Shapes parse(boolean propertyShape, String declarations) {
        String constraints = propertyShape
                ? "ex:Person sh:path ex:name ; sh:minCount 1 ."
                : "ex:Person sh:property ex:PersonName . ex:PersonName sh:path ex:name ; sh:minCount 1 .";
        return Shapes.parse(graph(declarations + "\n" + constraints));
    }

    private static Shapes check(boolean propertyShape, String declarations, Node... expectedFocusNodes) {
        Shapes shapes = parse(propertyShape, declarations);
        Graph data = graph("""
                ex:bad a ex:Person .
                ex:good a ex:Person ; ex:name "Name" .
                ex:unrelated a ex:Other .
                """);
        var report = ShaclValidator.get().validate(shapes, data);
        assertFalse(report.conforms());
        assertEquals(expectedFocusNodes.length, report.getEntries().size());
        assertEquals(Set.of(expectedFocusNodes), report.getEntries().stream()
                .map(ReportEntry::focusNode).collect(Collectors.toSet()));
        for ( ReportEntry entry : report.getEntries() ) {
            assertEquals(new P_Link(node("name")), entry.resultPath());
            assertEquals(propertyShape ? PERSON : node("PersonName"), entry.source());
            assertEquals(SHACL.MinCountConstraintComponent, entry.sourceConstraintComponent());
        }
        assertTrue(shapes.getTargetShapes().contains(shapes.getShape(PERSON)));
        return shapes;
    }

    private static String shapeType(boolean propertyShape) {
        return propertyShape ? "sh:PropertyShape" : "sh:NodeShape";
    }

    private static Graph graph(String text) {
        return RDFParser.fromString(PREFIXES + text, Lang.TTL).toGraph();
    }

    private static Node node(String localName) {
        return NodeFactory.createURI("http://example.org/" + localName);
    }
}
