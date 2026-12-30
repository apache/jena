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

package org.apache.jena.tdb2.store.nodetable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;

import org.apache.jena.graph.Node;
import org.apache.jena.sparql.util.NodeFactoryExtra;
import org.apache.jena.tdb2.store.NodeId;

public abstract class AbstractTestNodeTable
{
    protected abstract NodeTable createEmptyNodeTable();

    protected void testNode(String str) {
        testNode(NodeFactoryExtra.parseNode(str));
    }

    protected void testNode(Node n) {
        NodeTable nt = createEmptyNodeTable();
        writeNode(nt, n);
    }

    protected static void writeNode(NodeTable nt, String str) {
        writeNode(nt, NodeFactoryExtra.parseNode(str));
    }

    protected static void writeNode(NodeTable nt, Node n) {
        NodeId nodeId = nt.getAllocateNodeId(n);
        assertNotNull(nodeId);
        assertNotEquals(NodeId.NodeDoesNotExist, nodeId);
        assertNotEquals(NodeId.NodeIdAny, nodeId);

        Node n2 = nt.getNodeForNodeId(nodeId);
        assertEquals(n, n2);

        NodeId nodeId2 = nt.getNodeIdForNode(n);
        assertEquals(nodeId, nodeId2);
    }

    @Test public void nodetable_01()    { testNode("<http://example/x>"); }
    @Test public void nodetable_02()    { testNode("1"); }
    @Test public void nodetable_03()    { testNode("_:x"); }
    @Test public void nodetable_04()    { testNode("'x'"); }
    @Test public void nodetable_05()    { testNode("'x'@en"); }
    @Test public void nodetable_06()    { testNode("'x'@en--ltr"); }
    @Test public void nodetable_07()    { testNode("'x'^^<http://example/dt>"); }
    @Test public void nodetable_08()    { testNode("'نواف'"); }
    @Test public void nodetable_09()    { testNode("'نواف'"); }

    // Integers at, and beyond, the limits of a 64 bit signed long.
    @Test public void nodetable_10()    { testNode("9223372036854775807"); }
    @Test public void nodetable_11()    { testNode("-9223372036854775808"); }
    @Test public void nodetable_12()    { testNode("9223372036854775808"); }
    @Test public void nodetable_13()    { testNode("-9223372036854775809"); }
    @Test public void nodetable_14()    { testNode("123456789012345678901230"); }
    @Test public void nodetable_15()    { testNode("-123456789012345678901230"); }

    // Derived type, at and beyond the 56 bit limits of an inline NodeId.
    @Test public void nodetable_16()    { testNode("'36028797018963967'^^xsd:long"); }
    @Test public void nodetable_17()    { testNode("'36028797018963968'^^xsd:long"); }
    @Test public void nodetable_18()    { testNode("'-36028797018963968'^^xsd:long"); }
    @Test public void nodetable_19()    { testNode("'-36028797018963969'^^xsd:long"); }

    // A triple term is not inlined, whatever the size of the numbers in it.
    @Test public void nodetable_20()    { testNode("<<( :s :p '1'^^xsd:int )>>"); }

    // Too large to be inlined, with a lexical form that is not canonical.
    @Test public void nodetable_21()    { testNode("'+36028797018963968'^^xsd:integer"); }
    @Test public void nodetable_22()    { testNode("'+3.14159265358979'^^xsd:decimal"); }
    @Test public void nodetable_23()    { testNode("'1e300'^^xsd:double"); }
}
