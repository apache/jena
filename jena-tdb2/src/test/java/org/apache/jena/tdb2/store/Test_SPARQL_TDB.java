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

package org.apache.jena.tdb2.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.apache.jena.atlas.lib.StrUtils;
import org.apache.jena.dboe.base.file.Location;
import org.apache.jena.graph.Graph;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.graph.Triple;
import org.apache.jena.query.*;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.exec.QueryExec;
import org.apache.jena.sparql.exec.RowSet;
import org.apache.jena.sparql.exec.RowSetOps;
import org.apache.jena.sparql.sse.SSE;
import org.apache.jena.system.Txn;
import org.apache.jena.tdb2.DatabaseMgr;
import org.apache.jena.tdb2.TDB2;
import org.apache.jena.tdb2.TDB2Factory;
import org.apache.jena.tdb2.sys.TDBInternal;
import org.apache.jena.update.*;

/**
 * Test SPARQL
 */
public class Test_SPARQL_TDB {
    private static Dataset create() {
        return TDB2Factory.createDataset();
    }

    private static Dataset create(Location location) {
        return TDB2Factory.connectDataset(location);
    }

    private static String graphName = "http://example/";
    private static Triple triple = SSE.parseTriple("(<x> <y> 123)");

    // Standalone graph.
    @Test
    public void sparql1() {
        // Test OpExecutor.execute(OpBGP) for a named graph used as a standalone
        // model
        Dataset ds = create();
        add(ds, graphName, triple);
        Txn.executeRead(ds, () -> {
            Model m = ds.getNamedModel(graphName);
            String qs = "SELECT * { ?s ?p ?o . }";
            Query query = QueryFactory.create(qs);
            QueryExecution qexec = QueryExecutionFactory.create(query, m);
            ResultSet rs = qexec.execSelect();
            ResultSetFormatter.consume(rs);
        });
    }

    // Standalone graph.
    @Test
    public void sparql2() {
        // Test OpExecutor.execute(OpFilter)for a named graph used as a standalone
        // model
        Dataset ds = create();
        add(ds, graphName, triple);

        Txn.executeRead(ds, () -> {
            Model m = ds.getNamedModel(graphName);
            String qs = "SELECT * { ?s ?p ?o . FILTER ( ?o < 456 ) }";
            Query query = QueryFactory.create(qs);
            try (QueryExecution qexec = QueryExecutionFactory.create(query, m)) {
                ResultSet rs = qexec.execSelect();
                ResultSetFormatter.consume(rs);
            }
        });
    }

    // Requires OpDatasetNames
    @Test
    public void sparql3() {
        Dataset dataset = create();
        // No triple added
        Txn.executeRead(dataset, () -> {
            Query query = QueryFactory.create("SELECT ?g { GRAPH ?g {} }");
            QueryExecution qExec = QueryExecutionFactory.create(query, dataset);
            ResultSet rs = qExec.execSelect();
            int n = ResultSetFormatter.consume(rs);
            assertEquals(0, n);
        });
    }

    @Test
    public void sparql4() {
        Dataset dataset = create();
        add(dataset, graphName, triple);
        Txn.executeRead(dataset, () -> {
            Query query = QueryFactory.create("SELECT ?g { GRAPH ?g {} }");
            QueryExecution qExec = QueryExecutionFactory.create(query, dataset);
            ResultSet rs = qExec.execSelect();
            int n = ResultSetFormatter.consume(rs);
            assertEquals(1, n);
        });
    }

    @Test
    public void sparql5() {
        Dataset dataset = create();
        add(dataset, graphName, triple);
        Txn.executeRead(dataset, () -> {
            Query query = QueryFactory.create("ASK { GRAPH <" + graphName + "> {} }");
            boolean b = QueryExecutionFactory.create(query, dataset).execAsk();
            assertEquals(true, b);
        });
    }

    @Test
    public void sparql6() {
        Dataset dataset = create();
        add(dataset, graphName, triple);
        Txn.executeRead(dataset, () -> {
            Query query = QueryFactory.create("ASK { GRAPH <http://example/x> {} }");
            boolean b = QueryExecutionFactory.create(query, dataset).execAsk();
            assertEquals(false, b);
        });
    }

    @Test
    public void sparql7() {
        // https://github.com/apache/jena/issues/3751
        String qs = """
                PREFIX : <http://example/>
                SELECT * { ?x :property+ ?y . ?z :q1 123 . ?z :q2 456 . }
                """;
        DatasetGraph dsg = DatabaseMgr.createDatasetGraph();
        dsg.executeRead(()->{
            RowSet rs = QueryExec.dataset(dsg).query(qs).select();
            RowSetOps.consume(rs);
        });
    }

    private static void add(Dataset dataset, String graphName, Triple triple) {
        Txn.executeWrite(dataset, () -> {
            Graph g2 = dataset.asDatasetGraph().getGraph(NodeFactory.createURI(graphName));
            g2.add(triple);
        });
    }

    // Test transactions effective.

    @Test
    public void sparql_txn_1() {
        Dataset dataset = create();
        Txn.executeWrite(dataset, () -> {
            update(dataset, "INSERT DATA { <x:s> <x:p> <x:o> }");
        });
        // Explicit trasnaction steps.
        dataset.begin(ReadWrite.READ);
        try {
            int n = count(dataset);
            assertEquals(1, n);
            n = count(dataset, "SELECT * { <x:s> <x:p> <x:o>}");
            assertEquals(1, n);
        } finally {
            dataset.end();
        }
    }

    @Test
    public void sparql_txn_2() {
        Dataset dataset1 = create(Location.mem("foo"));
        Dataset dataset2 = create(Location.mem("foo"));

        Txn.executeWrite(dataset1, () -> {
            update(dataset1, "INSERT DATA { <x:s> <x:p> <x:o> }");
        });

        Txn.executeRead(dataset1, () -> {
            assertEquals(1, count(dataset1));
        });

        // Same location.
        Txn.executeRead(dataset2, () -> {
            assertEquals(1, count(dataset2));
        });
    }

    @Test
    public void sparql_update_unionGraph() {
        Dataset ds = TDB2Factory.createDataset();
        // Update concrete default graph
        Txn.executeWrite(ds, () -> {
            ds.asDatasetGraph().add(SSE.parseQuad("(<g> <s> <p> 123)"));
        });
        ds.getContext().setTrue(TDB2.symUnionDefaultGraph);

        Txn.executeWrite(ds, () -> {
            // Update by looking in union graph
            String us = StrUtils.strjoinNL("INSERT { GRAPH <http://example/g2> { ?s ?p 'NEW' } }", "WHERE { ", "?s ?p 123", " }");
            UpdateRequest req = UpdateFactory.create(us);
            UpdateAction.execute(req, ds);
        });

        Txn.executeRead(ds, () -> {
            Model m = ds.getNamedModel("http://example/g2");
            assertEquals(1, m.size(), () -> "Did not find 1 statement in named graph");
        });
    }

    // GH-4407: COPY / MOVE / ADD after earlier write in TDB2 must not lose triples.

    @Test
    public void sparql_update_copy_mem_800() {
        testCopy(DatabaseMgr.createDatasetGraph(), 800);
    }

    @Test
    public void sparql_update_copy_mem_12000() {
        testCopy(DatabaseMgr.createDatasetGraph(), 12_000);
    }

    @Test
    public void sparql_update_copy_disk_800(@TempDir Path dir) {
        DatasetGraph dsg = DatabaseMgr.connectDatasetGraph(Location.create(dir));
        try {
            testCopy(dsg, 800);
        } finally {
            TDBInternal.expel(dsg);
        }
    }

    @Test
    public void sparql_update_copy_disk_12000(@TempDir Path dir) {
        DatasetGraph dsg = DatabaseMgr.connectDatasetGraph(Location.create(dir));
        try {
            testCopy(dsg, 12_000);
        } finally {
            TDBInternal.expel(dsg);
        }
    }

    @Test
    public void sparql_update_move_mem_800() {
        testMove(DatabaseMgr.createDatasetGraph(), 800);
    }

    @Test
    public void sparql_update_move_mem_12000() {
        testMove(DatabaseMgr.createDatasetGraph(), 12_000);
    }

    @Test
    public void sparql_update_move_disk_800(@TempDir Path dir) {
        DatasetGraph dsg = DatabaseMgr.connectDatasetGraph(Location.create(dir));
        try {
            testMove(dsg, 800);
        } finally {
            TDBInternal.expel(dsg);
        }
    }

    @Test
    public void sparql_update_move_disk_12000(@TempDir Path dir) {
        DatasetGraph dsg = DatabaseMgr.connectDatasetGraph(Location.create(dir));
        try {
            testMove(dsg, 12_000);
        } finally {
            TDBInternal.expel(dsg);
        }
    }

    @Test
    public void sparql_update_drop_add_mem_800() {
        testDropThenAdd(DatabaseMgr.createDatasetGraph(), 800);
    }

    @Test
    public void sparql_update_drop_add_mem_12000() {
        testDropThenAdd(DatabaseMgr.createDatasetGraph(), 12_000);
    }

    @Test
    public void sparql_update_drop_add_disk_800(@TempDir Path dir) {
        DatasetGraph dsg = DatabaseMgr.connectDatasetGraph(Location.create(dir));
        try {
            testDropThenAdd(dsg, 800);
        } finally {
            TDBInternal.expel(dsg);
        }
    }

    @Test
    public void sparql_update_drop_add_disk_12000(@TempDir Path dir) {
        DatasetGraph dsg = DatabaseMgr.connectDatasetGraph(Location.create(dir));
        try {
            testDropThenAdd(dsg, 12_000);
        } finally {
            TDBInternal.expel(dsg);
        }
    }

    private static Triple makeTriple(int i) {
        return Triple.create(
            NodeFactory.createURI("http://example/s/" + i),
            NodeFactory.createURI("http://example/p"),
            NodeFactory.createURI("http://example/o/" + i));
    }

    private static void populateGraph(DatasetGraph dsg, Node graph, int count) {
        Graph g = dsg.getGraph(graph);
        for ( int i = 0; i < count; i++ ) {
            g.add(makeTriple(i));
        }
    }

    private static void testCopy(DatasetGraph dsg, int count) {
        Node gSrc = NodeFactory.createURI("http://example/a");
        Node gDst = NodeFactory.createURI("http://example/b");
        Triple oldTriple = Triple.create(
            NodeFactory.createURI("http://example/old"),
            NodeFactory.createURI("http://example/p"),
            NodeFactory.createLiteralString("old"));

        Txn.executeWrite(dsg, () -> {
            populateGraph(dsg, gSrc, count);
            dsg.getGraph(gDst).add(oldTriple);
        });

        Txn.executeWrite(dsg, () -> {
            UpdateAction.parseExecute("COPY <http://example/a> TO <http://example/b>", dsg);
        });

        Txn.executeRead(dsg, () -> {
            Graph src = dsg.getGraph(gSrc);
            Graph dst = dsg.getGraph(gDst);
            assertEquals(count, src.size());
            assertEquals(count, dst.size());
            assertFalse(dst.contains(oldTriple));
            for ( int i = 0; i < count; i++ ) {
                assertTrue(dst.contains(makeTriple(i)), "Missing triple " + i);
            }
        });
    }

    private static void testMove(DatasetGraph dsg, int count) {
        Node gSrc = NodeFactory.createURI("http://example/a");
        Node gDst = NodeFactory.createURI("http://example/b");
        Triple oldTriple = Triple.create(
            NodeFactory.createURI("http://example/old"),
            NodeFactory.createURI("http://example/p"),
            NodeFactory.createLiteralString("old"));

        Txn.executeWrite(dsg, () -> {
            populateGraph(dsg, gSrc, count);
            dsg.getGraph(gDst).add(oldTriple);
        });

        Txn.executeWrite(dsg, () -> {
            UpdateAction.parseExecute("MOVE <http://example/a> TO <http://example/b>", dsg);
        });

        Txn.executeRead(dsg, () -> {
            assertFalse(dsg.containsGraph(gSrc));
            Graph dst = dsg.getGraph(gDst);
            assertEquals(count, dst.size());
            assertFalse(dst.contains(oldTriple));
            for ( int i = 0; i < count; i++ ) {
                assertTrue(dst.contains(makeTriple(i)), "Missing triple " + i);
            }
        });
    }

    private static void testDropThenAdd(DatasetGraph dsg, int count) {
        Node gA = NodeFactory.createURI("http://example/a");
        Node gB = NodeFactory.createURI("http://example/b");
        Node gC = NodeFactory.createURI("http://example/c");
        Triple existingB = Triple.create(
            NodeFactory.createURI("http://example/existing"),
            NodeFactory.createURI("http://example/p"),
            NodeFactory.createLiteralString("keep"));
        Triple existingC = Triple.create(
            NodeFactory.createURI("http://example/dropme"),
            NodeFactory.createURI("http://example/p"),
            NodeFactory.createLiteralString("drop"));

        Txn.executeWrite(dsg, () -> {
            populateGraph(dsg, gA, count);
            dsg.getGraph(gB).add(existingB);
            dsg.getGraph(gC).add(existingC);
        });

        Txn.executeWrite(dsg, () -> {
            UpdateAction.parseExecute(
                "DROP GRAPH <http://example/c> ; ADD <http://example/a> TO <http://example/b>", dsg);
        });

        Txn.executeRead(dsg, () -> {
            assertFalse(dsg.containsGraph(gC));
            assertEquals(count, dsg.getGraph(gA).size());
            Graph dst = dsg.getGraph(gB);
            assertEquals(count + 1, dst.size());
            assertTrue(dst.contains(existingB));
            for ( int i = 0; i < count; i++ ) {
                assertTrue(dst.contains(makeTriple(i)), "Missing triple " + i);
            }
        });
    }

    private int count(Dataset dataset) {
        return count(dataset, "SELECT * { ?s ?p ?o }");
    }

    private int count(Dataset dataset, String queryString)

    {
        Query query = QueryFactory.create(queryString);
        QueryExecution qExec = QueryExecutionFactory.create(query, dataset);
        ResultSet rs = qExec.execSelect();
        return ResultSetFormatter.consume(rs);
    }

    private void update(Dataset dataset, String string) {
        UpdateRequest req = UpdateFactory.create(string);
        UpdateExecution proc = UpdateExecutionFactory.create(req, dataset);
        proc.execute();
    }
}
