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

package org.apache.jena.atlas.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.apache.jena.atlas.iterator.Iter;
import org.apache.jena.datatypes.xsd.XSDDatatype;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.graph.Triple;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.binding.BindingFactory;
import org.apache.jena.sparql.system.SerializationFactoryFinder;

public class TestDefaultDataBag {
    @Test
    public void iteratorAtThresholdUsesMemory() {
        Binding binding = BindingFactory.binding(Var.alloc("x"), NodeFactory.createLiteralString("value"));
        DefaultDataBag<Binding> bag = new DefaultDataBag<>(new ThresholdPolicyCount<>(1),
                                                          SerializationFactoryFinder.bindingSerializationFactory());
        try {
            bag.add(binding);
            assertEquals(List.of(binding), Iter.toList(bag.iterator()));
        } finally {
            bag.close();
        }
    }

    @Test
    public void tripleBagBelowThresholdUsesMemory() {
        List<Triple> expected = List.of(
            Triple.create(NodeFactory.createURI("http://example/s1"),
                          NodeFactory.createURI("http://example/p"),
                          NodeFactory.createLiteralDT("01", XSDDatatype.XSDinteger)),
            Triple.create(NodeFactory.createBlankNode("b1"),
                          NodeFactory.createURI("http://example/p"),
                          NodeFactory.createLiteralLang("hello", "en"))
        );

        DefaultDataBag<Triple> bag = new DefaultDataBag<>(new ThresholdPolicyCount<>(10),
                                                          SerializationFactoryFinder.tripleSerializationFactory());
        try {
            bag.addAll(expected);
            assertEquals(0, DataBagExaminer.countTemporaryFiles(bag));
            assertEquals(expected, Iter.toList(bag.iterator()));
        } finally {
            bag.close();
        }
        assertEquals(0, DataBagExaminer.countTemporaryFiles(bag));
    }

    @Test
    public void tripleBagSpillRoundTripAndCleanup() {
        Node p = NodeFactory.createURI("http://example/p");
        Node s1 = NodeFactory.createURI("http://example/s1");
        Node b1 = NodeFactory.createBlankNode("bnode-subject-1");
        Node b2 = NodeFactory.createBlankNode("bnode-object-2");

        List<Triple> expected = new ArrayList<>();
        expected.add(Triple.create(s1, p, NodeFactory.createURI("http://example/o1")));
        expected.add(Triple.create(b1, p, b2));
        expected.add(Triple.create(s1, p, NodeFactory.createLiteralString("plain string")));
        expected.add(Triple.create(s1, p, NodeFactory.createLiteralLang("bonjour", "fr")));
        expected.add(Triple.create(s1, p, NodeFactory.createLiteralDirLang("hello", "en", "ltr")));
        expected.add(Triple.create(s1, p, NodeFactory.createLiteralDirLang("مرحبا", "ar", "rtl")));
        expected.add(Triple.create(s1, p, NodeFactory.createLiteralDT("01", XSDDatatype.XSDinteger)));
        expected.add(Triple.create(s1, p, NodeFactory.createLiteralDT("+0042", XSDDatatype.XSDinteger)));
        expected.add(Triple.create(s1, p, NodeFactory.createLiteralDT("1.00", XSDDatatype.XSDdecimal)));
        expected.add(Triple.create(s1, p, NodeFactory.createLiteralDT("1e0", XSDDatatype.XSDdouble)));
        expected.add(Triple.create(s1, p, NodeFactory.createLiteralDT("custom", NodeFactory.getType("http://example/dt"))));

        Triple inner = Triple.create(b1, p, NodeFactory.createLiteralDT("01", XSDDatatype.XSDinteger));
        Node tripleTerm = NodeFactory.createTripleTerm(inner);
        expected.add(Triple.create(s1, p, tripleTerm));
        expected.add(Triple.create(s1, p, NodeFactory.createTripleTerm(Triple.create(s1, p, tripleTerm))));

        while ( expected.size() < 50 ) {
            int i = expected.size();
            expected.add(Triple.create(
                NodeFactory.createURI("http://example/s/" + i),
                p,
                NodeFactory.createURI("http://example/o/" + i)));
        }

        DefaultDataBag<Triple> bag = new DefaultDataBag<>(new ThresholdPolicyCount<>(10),
                                                          SerializationFactoryFinder.tripleSerializationFactory());
        List<File> spillFiles;
        try {
            bag.addAll(expected);
            assertEquals(expected.size(), bag.size());
            assertEquals(1, DataBagExaminer.countTemporaryFiles(bag));
            spillFiles = List.copyOf(bag.getSpillFiles());
            assertEquals(1, spillFiles.size());
            assertTrue(spillFiles.get(0).exists());

            List<Triple> actual;
            Iterator<Triple> it = bag.iterator();
            try {
                actual = Iter.toList(it);
            } finally {
                Iter.close(it);
            }

            assertEquals(expected, actual);
            // Verify non-canonical lexical forms and blank node labels explicitly.
            assertEquals("bnode-subject-1", actual.get(1).getSubject().getBlankNodeLabel());
            assertEquals("bnode-object-2", actual.get(1).getObject().getBlankNodeLabel());
            assertEquals("01", actual.get(6).getObject().getLiteralLexicalForm());
            assertEquals("1.00", actual.get(8).getObject().getLiteralLexicalForm());
            assertEquals("01", actual.get(11).getObject().getTriple().getObject().getLiteralLexicalForm());
        } finally {
            bag.close();
        }

        assertEquals(0, DataBagExaminer.countTemporaryFiles(bag));
        for ( File f : spillFiles ) {
            assertFalse(f.exists(), "Spill file was not deleted on close: " + f);
        }
    }
}
