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

package org.apache.jena.rdfpatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.apache.jena.atlas.lib.Bytes;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.graph.Triple;
import org.apache.jena.rdfpatch.changes.RDFChangesBase;
import org.apache.jena.riot.system.ErrorHandler;
import org.apache.jena.riot.system.ErrorHandlerFactory;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.core.DatasetGraphFactory;
import org.apache.jena.sparql.core.Quad;

public class TestPatchIO_Text extends AbstractTestPatchIO {

    private static void noWarning(Runnable action) {
    }

    @Override
    protected void write(OutputStream out, RDFPatch path) {
        RDFPatchOps.write(out, path);
    }

    @Override
    protected RDFPatch read(InputStream in) {
        return RDFPatchOps.read(in, ErrorHandlerFactory.errorHandlerExceptionOnError());
    }

    private static String DIR = "testing/files/";

    @Test
    public void readPatch_1() {
        RDFPatchOps.read(DIR+"syntax-1.rdfp");
    }

    private static ErrorHandler ehExceptions = ErrorHandlerTestLib.asExceptions();

    private static RDFPatch parseSyntax(String string) {
        byte[] bytes = Bytes.string2bytes(string);
        InputStream input = new ByteArrayInputStream(bytes);
        RDFPatch patch = RDFPatchOps.read(input, ehExceptions);
        return patch;
    }

    @Test public void read_tripleTerm_01() {
        String str = "A <http://example/s1> <http://example/p1> <<( <http://example/s> <http://example/p> <http://example/o> )>> .";
        parseSyntax(str);
    }

    @Test public void read_warning_01() {
        String str = "A <http://example/s1> <http://example/p1> 'abc\uFFFDdef' <http://example/g1> .";
        parseSyntax(str);
    }

    @Test public void read_no_warning_01() {
        // Explicit escape - accepted.
        String str = "A <http://example/s1> <http://example/p1> 'abc\\uFFFDdef' <http://example/g1> .";
        parseSyntax(str);
    }

    private static List<Quad> collectAdds(RDFPatch patch) {
        List<Quad> quads = new ArrayList<>();
        patch.apply(new RDFChangesBase() {
            @Override
            public void add(Node g, Node s, Node p, Node o) {
                quads.add(Quad.create(g == null ? Quad.defaultGraphNodeGenerated : g, s, p, o));
            }
        });
        return quads;
    }

    @Test public void read_bnode_labels_01() {
        String str = """
            A _:b1 <http://example/p> "1" .
            A _:a1 <http://example/p> "2" .
            A <_:b1> <http://example/p> "3" .
            """;
        RDFPatch patch = parseSyntax(str);
        List<Quad> quads = collectAdds(patch);
        assertEquals(3, quads.size());

        Node s0 = quads.get(0).getSubject();
        Node s1 = quads.get(1).getSubject();
        Node s2 = quads.get(2).getSubject();

        assertTrue(s0.isBlank());
        assertTrue(s1.isBlank());
        assertTrue(s2.isBlank());
        assertEquals("b1", s0.getBlankNodeLabel());
        assertEquals("a1", s1.getBlankNodeLabel());
        assertEquals("b1", s2.getBlankNodeLabel());
        assertEquals(s0, s2);
        assertNotEquals(s0, s1);
    }

    @Test public void read_bnode_singleChar_02() {
        String str = """
            A _:x <http://example/p> _:y .
            A _:_z <http://example/p> _:0 .
            """;
        RDFPatch patch = parseSyntax(str);
        List<Quad> quads = collectAdds(patch);
        assertEquals(2, quads.size());

        Node s0 = quads.get(0).getSubject();
        Node o0 = quads.get(0).getObject();
        assertTrue(s0.isBlank());
        assertTrue(o0.isBlank());
        assertEquals("x", s0.getBlankNodeLabel());
        assertEquals("y", o0.getBlankNodeLabel());

        Node s1 = quads.get(1).getSubject();
        Node o1 = quads.get(1).getObject();
        assertTrue(s1.isBlank());
        assertTrue(o1.isBlank());
        assertEquals("_z", s1.getBlankNodeLabel());
        assertEquals("0", o1.getBlankNodeLabel());
    }

    @Test public void read_bnode_positions_03() {
        String str = """
            A _:s1 <http://example/p> _:o1 _:g1 .
            A _:s2 <http://example/p> <<( _:ts <http://example/tp> _:to )>> _:g2 .
            """;
        RDFPatch patch = parseSyntax(str);
        List<Quad> quads = collectAdds(patch);
        assertEquals(2, quads.size());

        Quad q0 = quads.get(0);
        assertEquals("s1", q0.getSubject().getBlankNodeLabel());
        assertEquals("o1", q0.getObject().getBlankNodeLabel());
        assertEquals("g1", q0.getGraph().getBlankNodeLabel());

        Quad q1 = quads.get(1);
        assertEquals("s2", q1.getSubject().getBlankNodeLabel());
        assertEquals("g2", q1.getGraph().getBlankNodeLabel());
        assertTrue(q1.getObject().isTripleTerm());
        Triple t = q1.getObject().getTriple();
        assertEquals("ts", t.getSubject().getBlankNodeLabel());
        assertEquals("to", t.getObject().getBlankNodeLabel());
    }

    @Test public void read_bnode_applyChange_04() {
        String str = """
            TX .
            A _:b1 <http://example/p> "v1" .
            A _:a1 <http://example/p> "v2" .
            A <_:b1> <http://example/q> "v3" .
            D <_:b1> <http://example/p> "v1" .
            TC .
            """;
        DatasetGraph dsg = DatasetGraphFactory.createTxnMem();
        RDFPatchOps.applyChange(dsg, new ByteArrayInputStream(Bytes.string2bytes(str)));

        Node b1 = NodeFactory.createBlankNode("b1");
        Node a1 = NodeFactory.createBlankNode("a1");
        Node p = NodeFactory.createURI("http://example/p");
        Node q = NodeFactory.createURI("http://example/q");

        assertFalse(dsg.contains(Quad.defaultGraphNodeGenerated, b1, p, NodeFactory.createLiteralString("v1")));
        assertTrue(dsg.contains(Quad.defaultGraphNodeGenerated, a1, p, NodeFactory.createLiteralString("v2")));
        assertTrue(dsg.contains(Quad.defaultGraphNodeGenerated, b1, q, NodeFactory.createLiteralString("v3")));
        assertEquals(2, dsg.getDefaultGraph().size());
    }
}
