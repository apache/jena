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

package org.apache.jena.tdb2.solver;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;

import org.junit.jupiter.api.Test;

import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.query.Dataset;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QuerySolution;
import org.apache.jena.query.ResultSet;
import org.apache.jena.sparql.core.Quad;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.binding.BindingBuilder;
import org.apache.jena.sparql.engine.binding.BindingFactory;
import org.apache.jena.system.Txn;
import org.apache.jena.tdb2.junit.TL;
import org.apache.jena.tdb2.store.DatasetGraphTDB;
import org.apache.jena.tdb2.store.NodeId;
import org.apache.jena.tdb2.store.NodeIdFactory;
import org.apache.jena.tdb2.store.nodetable.NodeTable;
import org.apache.jena.tdb2.sys.TDBInternal;

public class TestBindingNodeId {

    private static NodeId id(long v) {
        return NodeIdFactory.createPtr(v);
    }

    private static Set<Var> iterVars(BindingNodeId bnid) {
        List<Var> list = new ArrayList<>();
        for ( Var v : bnid )
            list.add(v);
        Set<Var> set = new HashSet<>(list);
        assertEquals(set.size(), list.size(), "Duplicate variables in iterator: " + list);
        return set;
    }

    @Test
    public void root_is_empty() {
        BindingNodeId root = BindingNodeId.root;
        Var vx = Var.alloc("x");

        assertTrue(root.isEmpty());
        assertEquals(0, root.size());
        assertFalse(root.containsKey(vx));
        assertFalse(root.containsKey(null));
        assertNull(root.get(vx));
        assertNull(root.get(null));
        assertNull(root.getParentBinding());
        assertEquals("<root>", root.toString());

        Iterator<Var> iter = root.iterator();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    @Test
    public void binding_0_to_6() {
        for ( int target = 0 ; target <= 6 ; target++ ) {
            BindingNodeId b = new BindingNodeId();
            assertTrue(b.isEmpty());
            assertEquals(0, b.size());
            assertFalse(b.containsKey(Var.alloc("missing")));
            assertNull(b.get(Var.alloc("missing")));
            Iterator<Var> emptyIter = b.iterator();
            assertFalse(emptyIter.hasNext());
            assertThrows(NoSuchElementException.class, emptyIter::next);

            Set<Var> expectedVars = new HashSet<>();
            for ( int n = 1 ; n <= target ; n++ ) {
                Var v = Var.alloc("v" + n);
                NodeId nid = id(100 + n);
                expectedVars.add(v);
                b.put(v, nid);
                assertFalse(b.isEmpty());
                assertEquals(n, b.size());
                assertTrue(b.containsKey(v));
                assertEquals(nid, b.get(v));
                assertFalse(b.containsKey(Var.alloc("other")));
            }
            if ( target == 0 )
                assertTrue(b.isEmpty());
            for ( int n = 1 ; n <= target ; n++ ) {
                Var v = Var.alloc("v" + n);
                assertTrue(b.containsKey(v));
                assertEquals(id(100 + n), b.get(v));
            }
            assertEquals(expectedVars, iterVars(b));
        }
    }

    @Test
    public void overwrite_existing_local_key() {
        BindingNodeId b = new BindingNodeId();
        Var v1 = Var.alloc("v1");
        Var v2 = Var.alloc("v2");
        Var v3 = Var.alloc("v3");
        Var v4 = Var.alloc("v4");

        b.put(v1, id(1));
        b.put(v2, id(2));
        b.put(v3, id(3));
        b.put(v4, id(4));

        b.put(Var.alloc("v1"), id(11));
        b.put(Var.alloc("v2"), id(22));
        b.put(Var.alloc("v3"), id(33));
        b.put(Var.alloc("v4"), id(44));

        assertEquals(4, b.size());
        assertEquals(id(11), b.get(v1));
        assertEquals(id(22), b.get(v2));
        assertEquals(id(33), b.get(v3));
        assertEquals(id(44), b.get(v4));
        assertEquals(Set.of(v1, v2, v3, v4), iterVars(b));

        Var v5 = Var.alloc("v5");
        b.put(v5, id(5));
        b.put(Var.alloc("v3"), id(333));
        b.put(Var.alloc("v5"), id(55));
        assertEquals(5, b.size());
        assertEquals(id(333), b.get(v3));
        assertEquals(id(55), b.get(v5));
        assertEquals(Set.of(v1, v2, v3, v4, v5), iterVars(b));
    }

    @Test
    public void reject_nulls() {
        BindingNodeId b = new BindingNodeId();
        Var vx = Var.alloc("x");

        assertThrows(IllegalArgumentException.class, () -> b.put(null, id(1)));
        assertThrows(IllegalArgumentException.class, () -> b.put(vx, null));
        assertThrows(IllegalArgumentException.class, () -> b.put(null, null));

        assertFalse(b.containsKey(null));
        assertNull(b.get(null));
    }

    @Test
    public void parent_chaining_inline_and_spilled_levels() {
        Binding parentBinding = BindingFactory.binding(Var.alloc("ext"), NodeFactory.createURI("http://example/ext"));
        // Root level with 5 entries (spilled)
        BindingNodeId cur = new BindingNodeId(parentBinding);
        for ( int i = 0 ; i < 5 ; i++ )
            cur.put(Var.alloc("r" + i), id(100 + i));

        // Second spilled level directly above a spilled parent (exercises consecutive mapIter transitions)
        cur = new BindingNodeId(cur);
        for ( int i = 0 ; i < 5 ; i++ )
            cur.put(Var.alloc("s" + i), id(200 + i));

        // Chain of 8 more inline & empty levels
        for ( int depth = 1 ; depth <= 8 ; depth++ ) {
            cur = new BindingNodeId(cur);
            if ( depth % 3 != 0 )
                cur.put(Var.alloc("v" + depth), id(10 + depth));
        }

        assertSame(parentBinding, cur.getParentBinding());
        assertFalse(cur.isEmpty());
        // 5 + 5 + 6 (depths 1,2,4,5,7,8) = 16 entries
        assertEquals(16, cur.size());

        assertTrue(cur.containsKey(Var.alloc("r0")));
        assertEquals(id(100), cur.get(Var.alloc("r0")));
        assertTrue(cur.containsKey(Var.alloc("s4")));
        assertEquals(id(204), cur.get(Var.alloc("s4")));
        assertTrue(cur.containsKey(Var.alloc("v8")));
        assertEquals(id(18), cur.get(Var.alloc("v8")));
        assertFalse(cur.containsKey(Var.alloc("v3")));
        assertNull(cur.get(Var.alloc("v3")));

        // Reject inserting a key already present in any ancestor (r0, s2, v7 are in ancestors; v8 is local to leaf)
        BindingNodeId leaf = cur;
        assertThrows(IllegalArgumentException.class, () -> leaf.put(Var.alloc("r0"), id(999)));
        assertThrows(IllegalArgumentException.class, () -> leaf.put(Var.alloc("s2"), id(999)));
        assertThrows(IllegalArgumentException.class, () -> leaf.put(Var.alloc("v7"), id(17)));

        assertEquals(16, iterVars(leaf).size());
        Iterator<Var> iter = leaf.iterator();
        while ( iter.hasNext() )
            iter.next();
        assertThrows(NoSuchElementException.class, iter::next);
    }

    @Test
    public void empty_chain_iterator_exhaustion() {
        BindingNodeId a = new BindingNodeId(BindingNodeId.root);
        BindingNodeId b = new BindingNodeId(a);
        assertTrue(b.isEmpty());
        assertEquals(0, b.size());
        Iterator<Var> iter = b.iterator();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    private static void drainRemaining(Iterator<Var> iter, Set<Var> acc) {
        while ( iter.hasNext() ) {
            Var v = iter.next();
            assertNotNull(v);
            assertTrue(acc.add(v), "Duplicate variable from iterator: " + v);
        }
    }

    @Test
    public void iterator_spill_during_iteration() {
        Var v1 = Var.alloc("v1");
        Var v2 = Var.alloc("v2");
        Var v3 = Var.alloc("v3");
        Var v4 = Var.alloc("v4");
        Var v5 = Var.alloc("v5");

        BindingNodeId b = new BindingNodeId();
        b.put(v1, id(1));
        b.put(v2, id(2));
        b.put(v3, id(3));
        b.put(v4, id(4));

        Iterator<Var> iter = b.iterator();

        Set<Var> all = new HashSet<>();
        assertTrue(all.add(iter.next()));
        assertTrue(all.add(iter.next()));

        // Fifth variable spills inline slots into a HashMap mid-iteration.
        b.put(v5, id(5));

        drainRemaining(iter, all);
        assertEquals(Set.of(v1, v2, v3, v4, v5), all);
    }

    @Test
    public void iterator_spill_on_parent_during_iteration() {
        Var p1 = Var.alloc("p1");
        Var p2 = Var.alloc("p2");
        Var p3 = Var.alloc("p3");
        Var p4 = Var.alloc("p4");
        Var p5 = Var.alloc("p5");
        Var c1 = Var.alloc("c1");
        Var c2 = Var.alloc("c2");

        BindingNodeId parent = new BindingNodeId();
        parent.put(p1, id(11));
        parent.put(p2, id(12));
        parent.put(p3, id(13));
        parent.put(p4, id(14));

        BindingNodeId child = new BindingNodeId(parent);
        child.put(c1, id(21));
        child.put(c2, id(22));

        Iterator<Var> iter = child.iterator();
        Set<Var> all = new HashSet<>();
        assertTrue(all.add(iter.next()));

        parent.put(p5, id(15));

        drainRemaining(iter, all);
        assertEquals(Set.of(c1, c2, p1, p2, p3, p4, p5), all);
    }

    @Test
    public void putAll_copies_entire_chain_and_checks_parent() {
        BindingNodeId srcParent = new BindingNodeId();
        srcParent.put(Var.alloc("a"), id(1));
        srcParent.put(Var.alloc("b"), id(2));

        BindingNodeId srcChild = new BindingNodeId(srcParent);
        srcChild.put(Var.alloc("c"), id(3));

        BindingNodeId dst = new BindingNodeId();
        dst.putAll(srcChild);

        assertEquals(3, dst.size());
        assertEquals(id(1), dst.get(Var.alloc("a")));
        assertEquals(id(2), dst.get(Var.alloc("b")));
        assertEquals(id(3), dst.get(Var.alloc("c")));

        // Conflict with dst's parent must throw
        BindingNodeId dstParent = new BindingNodeId();
        dstParent.put(Var.alloc("a"), id(99));
        BindingNodeId dstWithParent = new BindingNodeId(dstParent);
        assertThrows(IllegalArgumentException.class, () -> dstWithParent.putAll(srcChild));
    }

    @Test
    public void solverLib_convert_binding_including_wide_binding() {
        Dataset ds = TL.createTestDatasetMem();
        try {
            Txn.executeWrite(ds, () -> {
                DatasetGraphTDB dsg = TDBInternal.getDatasetGraphTDB(ds);
                Node s = NodeFactory.createURI("http://example/s");
                Node p = NodeFactory.createURI("http://example/p");
                Node o = NodeFactory.createURI("http://example/o");
                Node missing = NodeFactory.createURI("http://example/missing");
                dsg.add(Quad.defaultGraphNodeGenerated, s, p, o);
                NodeTable nt = dsg.getTripleTable().getNodeTupleTable().getNodeTable();

                // Empty binding
                BindingNodeId empty = SolverLibTDB.convert(BindingFactory.empty(), nt);
                assertTrue(empty.isEmpty());
                assertEquals(0, empty.size());
                assertSame(BindingFactory.empty(), empty.getParentBinding());

                // Wide binding (>4 variables) exercising spill in SolverLibTDB.convert
                BindingBuilder bb = Binding.builder();
                bb.add(Var.alloc("s"), s);
                bb.add(Var.alloc("p"), p);
                bb.add(Var.alloc("o"), o);
                bb.add(Var.alloc("m1"), missing);
                bb.add(Var.alloc("s2"), s);
                bb.add(Var.alloc("o2"), o);
                Binding wide = bb.build();

                BindingNodeId converted = SolverLibTDB.convert(wide, nt);
                assertEquals(6, converted.size());
                assertEquals(nt.getNodeIdForNode(s), converted.get(Var.alloc("s")));
                assertEquals(nt.getNodeIdForNode(o), converted.get(Var.alloc("o2")));
                assertEquals(NodeId.NodeDoesNotExist, converted.get(Var.alloc("m1")));
                assertSame(wide, converted.getParentBinding());

                // BindingTDB shortcut returns underlying BindingNodeId
                BindingTDB btdb = new BindingTDB(converted, nt);
                assertSame(converted, SolverLibTDB.convert(btdb, nt));
            });
        } finally {
            TL.expel(ds);
        }
    }

    @Test
    public void sparql_queries_exercise_0var_4var_wideValues_repeatedVar_and_deep_bgp() {
        Dataset ds = TL.createTestDatasetMem();
        try {
            Node g1 = NodeFactory.createURI("http://example/g1");
            Node p = NodeFactory.createURI("http://example/p");
            Node q = NodeFactory.createURI("http://example/q");
            Node self = NodeFactory.createURI("http://example/self");
            Node other = NodeFactory.createURI("http://example/other");

            Node[] nodes = new Node[9];
            for ( int i = 0 ; i < nodes.length ; i++ )
                nodes[i] = NodeFactory.createURI("http://example/n" + i);

            Txn.executeWrite(ds, () -> {
                DatasetGraphTDB dsg = TDBInternal.getDatasetGraphTDB(ds);
                for ( int i = 0 ; i < nodes.length - 1 ; i++ )
                    dsg.add(Quad.defaultGraphNodeGenerated, nodes[i], p, nodes[i + 1]);

                dsg.add(Quad.defaultGraphNodeGenerated, self, q, self);
                dsg.add(Quad.defaultGraphNodeGenerated, self, q, other);

                dsg.add(g1, nodes[0], p, nodes[1]);
            });

            Txn.executeRead(ds, () -> {
                // 1. 0-var ground match (ASK) and ground match after >4-column VALUES
                try ( QueryExecution qe = QueryExecution.dataset(ds)
                        .query("ASK { <http://example/n0> <http://example/p> <http://example/n1> }").build() ) {
                    assertTrue(qe.execAsk());
                }
                String wideValuesQuery = """
                    PREFIX ex: <http://example/>
                    SELECT ?s ?o WHERE {
                      VALUES (?s ?a ?b ?c ?d ?e) {
                        (ex:n0 ex:n1 ex:n2 ex:n3 ex:n4 ex:n5)
                      }
                      ?s ex:p ?o .
                    }
                    """;
                try ( QueryExecution qe = QueryExecution.dataset(ds).query(wideValuesQuery).build() ) {
                    ResultSet rs = qe.execSelect();
                    assertTrue(rs.hasNext());
                    QuerySolution sol = rs.next();
                    assertEquals(nodes[0], sol.get("s").asNode());
                    assertEquals(nodes[1], sol.get("o").asNode());
                    assertFalse(rs.hasNext());
                }

                // 2. 4-var quad match
                try ( QueryExecution qe = QueryExecution.dataset(ds)
                        .query("SELECT ?g ?s ?p ?o WHERE { GRAPH ?g { ?s ?p ?o } }").build() ) {
                    ResultSet rs = qe.execSelect();
                    assertTrue(rs.hasNext());
                    QuerySolution sol = rs.next();
                    assertEquals(g1, sol.get("g").asNode());
                    assertEquals(nodes[0], sol.get("s").asNode());
                    assertEquals(p, sol.get("p").asNode());
                    assertEquals(nodes[1], sol.get("o").asNode());
                    assertFalse(rs.hasNext());
                }

                // 3. Repeated-variable match (?x :q ?x)
                try ( QueryExecution qe = QueryExecution.dataset(ds)
                        .query("SELECT ?x WHERE { ?x <http://example/q> ?x }").build() ) {
                    ResultSet rs = qe.execSelect();
                    assertTrue(rs.hasNext());
                    assertEquals(self, rs.next().get("x").asNode());
                    assertFalse(rs.hasNext());
                }

                // 4. Deep multi-triple BGP join (8 chained triple patterns)
                String deepQuery = """
                    PREFIX ex: <http://example/>
                    SELECT ?x0 ?x4 ?x8 WHERE {
                      ?x0 ex:p ?x1 .
                      ?x1 ex:p ?x2 .
                      ?x2 ex:p ?x3 .
                      ?x3 ex:p ?x4 .
                      ?x4 ex:p ?x5 .
                      ?x5 ex:p ?x6 .
                      ?x6 ex:p ?x7 .
                      ?x7 ex:p ?x8 .
                    }
                    """;
                try ( QueryExecution qe = QueryExecution.dataset(ds).query(deepQuery).build() ) {
                    ResultSet rs = qe.execSelect();
                    assertTrue(rs.hasNext());
                    QuerySolution sol = rs.next();
                    assertEquals(nodes[0], sol.get("x0").asNode());
                    assertEquals(nodes[4], sol.get("x4").asNode());
                    assertEquals(nodes[8], sol.get("x8").asNode());
                    assertFalse(rs.hasNext());
                }
            });
        } finally {
            TL.expel(ds);
        }
    }
}
