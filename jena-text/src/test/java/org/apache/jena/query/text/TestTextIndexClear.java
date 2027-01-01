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

package org.apache.jena.query.text;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import org.apache.jena.atlas.iterator.Iter;
import org.apache.jena.atlas.lib.Creator;
import org.apache.jena.atlas.lib.StrUtils;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.query.*;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.core.Quad;
import org.apache.jena.system.Txn;
import org.apache.jena.tdb2.TDB2Factory;
import org.apache.jena.update.UpdateExecution;
import org.apache.jena.update.UpdateFactory;
import org.apache.jena.update.UpdateRequest;
import org.apache.jena.vocabulary.RDFS;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;

/**
 * Tests that Lucene text index entries stay synchronized across dataset and graph
 * clear/drop/remove/replace operations (GH-1985).
 */
@ParameterizedClass
@MethodSource("provideArgs")
public class TestTextIndexClear {

    private static final String QUERY_PROLOG = StrUtils.strjoinNL(
        "PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>",
        "PREFIX text: <http://jena.apache.org/text#>"
    );

    private static final String GRAPH1 = "http://example.org/g1";
    private static final String GRAPH2 = "http://example.org/g2";

    public static Stream<Arguments> provideArgs() {
        Creator<Dataset> tdb2Factory = () -> TDB2Factory.createDataset();
        Creator<Dataset> memFactory = () -> DatasetFactory.createTxnMem();
        return Stream.of(
            Arguments.of("TDB2-noGraphField", tdb2Factory, false),
            Arguments.of("TDB2-withGraphField", tdb2Factory, true),
            Arguments.of("Mem-noGraphField", memFactory, false),
            Arguments.of("Mem-withGraphField", memFactory, true)
        );
    }

    private final Creator<Dataset> factory;
    private final boolean withGraphField;
    private Dataset dataset;

    public TestTextIndexClear(String name, Creator<Dataset> factory, boolean withGraphField) {
        this.factory = factory;
        this.withGraphField = withGraphField;
    }

    @BeforeEach
    public void beforeEach() {
        Dataset base = factory.create();
        Directory dir = new ByteBuffersDirectory();
        EntityDefinition eDef = new EntityDefinition("uri", "text");
        eDef.setPrimaryPredicate(RDFS.label);
        eDef.setUidField("uid");
        if ( withGraphField ) {
            eDef.setGraphField("graph");
        }
        TextIndex tidx = new TextIndexLucene(dir, new TextIndexConfig(eDef));
        dataset = TextDatasetFactory.create(base, tidx, true);
    }

    @AfterEach
    public void afterEach() {
        if ( dataset != null ) {
            dataset.close();
        }
    }

    private void loadDefaultTurtle(String turtle) {
        Txn.executeWrite(dataset, () ->
            dataset.getDefaultModel().read(new StringReader(turtle), "", "TURTLE")
        );
    }

    private void loadNamedTurtle(String graphUri, String turtle) {
        Txn.executeWrite(dataset, () ->
            dataset.getNamedModel(graphUri).read(new StringReader(turtle), "", "TURTLE")
        );
    }

    private void execUpdate(String updateStr) {
        Txn.executeWrite(dataset, () -> {
            UpdateRequest req = UpdateFactory.create(updateStr);
            UpdateExecution.dataset(dataset).update(req).execute();
        });
    }

    private List<QuerySolution> queryText(String searchTerm) {
        String qs = StrUtils.strjoinNL(
            QUERY_PROLOG,
            "SELECT ?uri ?score WHERE {",
            "  (?uri ?score) text:query (rdfs:label '" + searchTerm + "') .",
            "} ORDER BY DESC(?score)"
        );
        return Txn.calculateRead(dataset, () -> {
            try ( QueryExecution qexec = QueryExecutionFactory.create(qs, dataset) ) {
                return Iter.toList(qexec.execSelect());
            }
        });
    }

    private List<QuerySolution> queryTextInGraph(String graphUri, String searchTerm) {
        String qs = StrUtils.strjoinNL(
            QUERY_PROLOG,
            "SELECT ?uri ?score WHERE {",
            "  GRAPH <" + graphUri + "> {",
            "    (?uri ?score) text:query (rdfs:label '" + searchTerm + "') .",
            "  }",
            "} ORDER BY DESC(?score)"
        );
        return Txn.calculateRead(dataset, () -> {
            try ( QueryExecution qexec = QueryExecutionFactory.create(qs, dataset) ) {
                return Iter.toList(qexec.execSelect());
            }
        });
    }

    private int countRawLuceneHits(String searchTerm) {
        return Txn.calculateRead(dataset, () -> {
            DatasetGraphText dsgText = (DatasetGraphText) dataset.asDatasetGraph();
            return dsgText.getTextIndex().query(RDFS.label.asNode(), searchTerm, null, null).size();
        });
    }

    private static final String SAMPLE_TTL = StrUtils.strjoinNL(
        "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
        "@prefix ex:   <http://example.org/item/> .",
        "ex:1 rdfs:label \"Ancient History\"@en .",
        "ex:2 rdfs:label \"Classical Ancient History\"@en .",
        "ex:3 rdfs:label \"Medieval Studies\"@en ."
    );

    @Test
    public void testGH1985_putAndDropAllScenario() {
        // 1-2. Initial insert (like GSP POST)
        loadDefaultTurtle(SAMPLE_TTL);
        assertEquals(2, queryText("ancient history").size());
        assertEquals(2, countRawLuceneHits("ancient history"));

        // 3-4. Re-insert identical triples -> still 2 results
        loadDefaultTurtle(SAMPLE_TTL);
        assertEquals(2, queryText("ancient history").size());
        assertEquals(2, countRawLuceneHits("ancient history"));

        // 5-6. Replace default graph (clear + add in one txn, like GSP PUT ?default)
        Txn.executeWrite(dataset, () -> {
            dataset.asDatasetGraph().getDefaultGraph().clear();
            dataset.getDefaultModel().read(new StringReader(SAMPLE_TTL), "", "TURTLE");
        });
        assertEquals(2, queryText("ancient history").size());
        assertEquals(2, countRawLuceneHits("ancient history"));

        // 7-8. DROP ALL -> 0 results
        execUpdate("DROP ALL");
        assertTrue(Txn.calculateRead(dataset, () -> dataset.asDatasetGraph().isEmpty()));
        assertEquals(0, queryText("ancient history").size());
        assertEquals(0, countRawLuceneHits("ancient history"));

        // 9-10. Re-insert -> still 2 results (no accumulated duplicates)
        loadDefaultTurtle(SAMPLE_TTL);
        assertEquals(2, queryText("ancient history").size());
        assertEquals(2, countRawLuceneHits("ancient history"));
    }

    @Test
    public void testDatasetGraphClear() {
        loadDefaultTurtle(SAMPLE_TTL);
        loadNamedTurtle(GRAPH1, StrUtils.strjoinNL(
            "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
            "@prefix ex:   <http://example.org/named/> .",
            "ex:n1 rdfs:label \"Ancient Philosophy\"@en ."
        ));
        assertEquals(3, countRawLuceneHits("ancient"));

        Txn.executeWrite(dataset, () -> dataset.asDatasetGraph().clear());
        assertTrue(Txn.calculateRead(dataset, () -> dataset.asDatasetGraph().isEmpty()));
        assertEquals(0, countRawLuceneHits("ancient"));
        assertEquals(0, queryText("ancient").size());

        // Re-insert and verify no duplicates
        loadDefaultTurtle(SAMPLE_TTL);
        assertEquals(2, countRawLuceneHits("ancient"));
    }

    @Test
    public void testClearDefaultAndDropDefault() {
        loadDefaultTurtle(SAMPLE_TTL);
        loadNamedTurtle(GRAPH1, StrUtils.strjoinNL(
            "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
            "@prefix ex:   <http://example.org/named/> .",
            "ex:n1 rdfs:label \"Ancient Philosophy\"@en ."
        ));
        assertEquals(3, countRawLuceneHits("ancient"));

        execUpdate("CLEAR DEFAULT");
        assertEquals(1, countRawLuceneHits("ancient"));
        assertEquals(1, queryTextInGraph(GRAPH1, "ancient").size());
        if ( withGraphField ) {
            assertEquals(0, queryText("ancient").size());
        }

        // Re-insert into default graph, then DROP DEFAULT
        loadDefaultTurtle(SAMPLE_TTL);
        assertEquals(3, countRawLuceneHits("ancient"));

        execUpdate("DROP DEFAULT");
        assertEquals(1, countRawLuceneHits("ancient"));
        assertEquals(1, queryTextInGraph(GRAPH1, "ancient").size());
    }

    @Test
    public void testClearAllAndDropAll() {
        loadDefaultTurtle(SAMPLE_TTL);
        loadNamedTurtle(GRAPH1, StrUtils.strjoinNL(
            "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
            "@prefix ex:   <http://example.org/named/> .",
            "ex:n1 rdfs:label \"Ancient Philosophy\"@en ."
        ));
        assertEquals(3, countRawLuceneHits("ancient"));

        execUpdate("CLEAR ALL");
        assertEquals(0, countRawLuceneHits("ancient"));
        assertTrue(Txn.calculateRead(dataset, () -> dataset.asDatasetGraph().isEmpty()));

        loadDefaultTurtle(SAMPLE_TTL);
        loadNamedTurtle(GRAPH1, StrUtils.strjoinNL(
            "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
            "@prefix ex:   <http://example.org/named/> .",
            "ex:n1 rdfs:label \"Ancient Philosophy\"@en ."
        ));
        assertEquals(3, countRawLuceneHits("ancient"));

        execUpdate("DROP ALL");
        assertEquals(0, countRawLuceneHits("ancient"));
        assertTrue(Txn.calculateRead(dataset, () -> dataset.asDatasetGraph().isEmpty()));
    }

    @Test
    public void testClearGraphAndDropGraphAndClearNamed() {
        loadDefaultTurtle(SAMPLE_TTL);
        loadNamedTurtle(GRAPH1, StrUtils.strjoinNL(
            "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
            "@prefix ex:   <http://example.org/g1/> .",
            "ex:1 rdfs:label \"Ancient Art\"@en ."
        ));
        loadNamedTurtle(GRAPH2, StrUtils.strjoinNL(
            "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
            "@prefix ex:   <http://example.org/g2/> .",
            "ex:1 rdfs:label \"Ancient Music\"@en ."
        ));
        assertEquals(4, countRawLuceneHits("ancient"));

        execUpdate("CLEAR GRAPH <" + GRAPH1 + ">");
        assertEquals(3, countRawLuceneHits("ancient"));
        assertEquals(0, countRawLuceneHits("art"));

        execUpdate("DROP GRAPH <" + GRAPH2 + ">");
        assertEquals(2, countRawLuceneHits("ancient"));
        assertEquals(0, countRawLuceneHits("music"));

        // Re-populate both named graphs and CLEAR NAMED
        loadNamedTurtle(GRAPH1, StrUtils.strjoinNL(
            "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
            "@prefix ex:   <http://example.org/g1/> .",
            "ex:1 rdfs:label \"Ancient Art\"@en ."
        ));
        loadNamedTurtle(GRAPH2, StrUtils.strjoinNL(
            "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
            "@prefix ex:   <http://example.org/g2/> .",
            "ex:1 rdfs:label \"Ancient Music\"@en ."
        ));
        assertEquals(4, countRawLuceneHits("ancient"));

        execUpdate("CLEAR NAMED");
        assertEquals(2, countRawLuceneHits("ancient"));
        assertEquals(2, queryText("ancient").size());
    }

    @Test
    public void testDefaultGraphRemoveDoesNotWipeNamedGraph() {
        loadDefaultTurtle(SAMPLE_TTL);
        loadNamedTurtle(GRAPH1, StrUtils.strjoinNL(
            "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
            "@prefix ex:   <http://example.org/named/> .",
            "ex:n1 rdfs:label \"Ancient Philosophy\"@en ."
        ));
        assertEquals(3, countRawLuceneHits("ancient"));

        Txn.executeWrite(dataset, () ->
            dataset.asDatasetGraph().getDefaultGraph().remove(Node.ANY, Node.ANY, Node.ANY)
        );

        Txn.executeRead(dataset, () -> {
            assertTrue(dataset.asDatasetGraph().getDefaultGraph().isEmpty());
            assertFalse(dataset.asDatasetGraph().getGraph(NodeFactory.createURI(GRAPH1)).isEmpty());
        });
        assertEquals(1, countRawLuceneHits("ancient"));
        assertEquals(1, countRawLuceneHits("philosophy"));
        assertEquals(0, countRawLuceneHits("history"));
    }

    @Test
    public void testCopyAndMove() {
        loadDefaultTurtle(StrUtils.strjoinNL(
            "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .",
            "@prefix ex:   <http://example.org/dft/> .",
            "ex:d1 rdfs:label \"Old Default Entry\"@en ."
        ));
        loadNamedTurtle(GRAPH1, SAMPLE_TTL);

        // COPY GRAPH <g1> TO DEFAULT overwrites default graph
        execUpdate("COPY GRAPH <" + GRAPH1 + "> TO DEFAULT");
        assertEquals(0, countRawLuceneHits("old"));
        // 2 hits in g1 + 2 hits in default
        assertEquals(4, countRawLuceneHits("ancient"));
        if ( withGraphField ) {
            assertEquals(2, queryText("ancient").size());
            assertEquals(2, queryTextInGraph(GRAPH1, "ancient").size());
        }

        // Repeating COPY GRAPH <g1> TO DEFAULT must not accumulate duplicates
        execUpdate("COPY GRAPH <" + GRAPH1 + "> TO DEFAULT");
        assertEquals(4, countRawLuceneHits("ancient"));

        // MOVE GRAPH <g1> TO DEFAULT removes g1 entries and keeps default entries
        execUpdate("MOVE GRAPH <" + GRAPH1 + "> TO DEFAULT");
        assertEquals(2, countRawLuceneHits("ancient"));
        assertEquals(2, queryText("ancient").size());

        // MOVE DEFAULT TO GRAPH <g2> removes default entries and populates g2
        execUpdate("MOVE DEFAULT TO GRAPH <" + GRAPH2 + ">");
        assertEquals(2, countRawLuceneHits("ancient"));
        assertEquals(2, queryTextInGraph(GRAPH2, "ancient").size());
        if ( withGraphField ) {
            assertEquals(0, queryText("ancient").size());
        }
    }

    @Test
    public void testDefaultGraphNodeVariantsAndClear() {
        Node s1 = NodeFactory.createURI("http://example.org/s1");
        Node s2 = NodeFactory.createURI("http://example.org/s2");
        Node s3 = NodeFactory.createURI("http://example.org/s3");
        Node p = RDFS.label.asNode();

        Txn.executeWrite(dataset, () -> {
            DatasetGraph dsg = dataset.asDatasetGraph();
            dsg.add(Quad.defaultGraphNodeGenerated, s1, p, NodeFactory.createLiteralString("Alpha Variant"));
            dsg.add(Quad.defaultGraphIRI, s2, p, NodeFactory.createLiteralString("Beta Variant"));
            dsg.add(Quad.tripleInQuad, s3, p, NodeFactory.createLiteralString("Gamma Variant"));
        });

        assertEquals(3, countRawLuceneHits("variant"));
        assertEquals(3, queryText("variant").size());

        execUpdate("CLEAR DEFAULT");
        assertEquals(0, countRawLuceneHits("variant"));
        assertEquals(0, queryText("variant").size());
    }

    @Test
    public void testClearExceedingSliceSize() {
        // Exceed DatasetGraphTextMonitor.SLICE (1000) to verify multi-slice deletion
        int count = 1150;
        Txn.executeWrite(dataset, () -> {
            DatasetGraph dsg = dataset.asDatasetGraph();
            Node p = RDFS.label.asNode();
            for ( int i = 0 ; i < count ; i++ ) {
                Node s = NodeFactory.createURI("http://example.org/bulk/" + i);
                dsg.add(Quad.defaultGraphNodeGenerated, s, p, NodeFactory.createLiteralString("BulkItem " + i));
            }
        });
        assertEquals(count, countRawLuceneHits("bulkitem"));

        execUpdate("CLEAR DEFAULT");
        assertEquals(0, countRawLuceneHits("bulkitem"));
        assertTrue(Txn.calculateRead(dataset, () -> dataset.asDatasetGraph().isEmpty()));
    }
}
