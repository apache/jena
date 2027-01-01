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

package org.apache.jena.sparql.path;

import static org.apache.jena.atlas.lib.ListUtils.equalsUnordered;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.apache.jena.atlas.iterator.Iter;
import org.apache.jena.graph.Graph;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.graph.Triple;
import org.apache.jena.query.ARQ;
import org.apache.jena.query.QueryParseException;
import org.apache.jena.shared.PrefixMapping;
import org.apache.jena.shared.impl.PrefixMappingImpl;
import org.apache.jena.sparql.ARQInternalErrorException;
import org.apache.jena.sparql.core.Prologue;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.ExecutionContext;
import org.apache.jena.sparql.engine.QueryIterator;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.binding.BindingFactory;
import org.apache.jena.sparql.graph.GraphFactory;
import org.apache.jena.sparql.path.eval.PathEval;
import org.apache.jena.sparql.serializer.SerializationContext;
import org.apache.jena.sparql.sse.Item;
import org.apache.jena.sparql.sse.SSE;
import org.apache.jena.sparql.sse.builders.BuilderPath;
import org.apache.jena.sparql.sse.writers.WriterPath;

public class TestPath
{
    static Graph graph1 = GraphFactory.createDefaultGraph();
    static Graph graph2 = GraphFactory.createDefaultGraph();
    static Graph graph3 = GraphFactory.createDefaultGraph();
    static Graph graph4 = GraphFactory.createDefaultGraph();
    static Graph graph5 = GraphFactory.createDefaultGraph();
    static Graph graph6 = GraphFactory.createDefaultGraph();
    static Graph graph7 = GraphFactory.createDefaultGraph();

    static Node n1 = NodeFactory.createURI("n1");
    static Node n2 = NodeFactory.createURI("n2");
    static Node n3 = NodeFactory.createURI("n3");
    static Node n4 = NodeFactory.createURI("n4");
    static Node n5 = NodeFactory.createURI("n5");
    static Node n6 = NodeFactory.createURI("n6");
    static Node p = NodeFactory.createURI("http://example/p");
    static Node q = NodeFactory.createURI("http://example/q");
    static PrefixMapping pmap  = new PrefixMappingImpl();

    static {
        pmap.setNsPrefixes(PrefixMapping.Standard);
        pmap.setNsPrefix("", "http://example/");

        // A linear path in the graph
        graph1.add(Triple.create(n1, p, n2));
        graph1.add(Triple.create(n2, p, n3));
        graph1.add(Triple.create(n3, p, n4));

        // A DAG
        graph2.add(Triple.create(n1, p, n2));
        graph2.add(Triple.create(n1, p, n3));
        graph2.add(Triple.create(n2, q, n4));
        graph2.add(Triple.create(n3, q, n4));

        // A DAG, one property
        graph3.add(Triple.create(n1, p, n2));
        graph3.add(Triple.create(n1, p, n3));
        graph3.add(Triple.create(n2, p, n4));
        graph3.add(Triple.create(n3, p, n4));

        // Linear path with spurs
        graph4.add(Triple.create(n1, p, n2));
        graph4.add(Triple.create(n2, p, n3));
        graph4.add(Triple.create(n3, p, n4));
        graph4.add(Triple.create(n2, q, n5));
        graph4.add(Triple.create(n4, q, n6));

        // Tree, fan out at top.
        graph5.add(Triple.create(n1, p, n2));
        graph5.add(Triple.create(n1, p, n3));
        graph5.add(Triple.create(n2, q, n4));
        graph5.add(Triple.create(n3, q, n5));

        // Loop
        graph6.add(Triple.create(n1, p, n2));
        graph6.add(Triple.create(n2, p, n1));

        // Loop + tail
        graph7.add(Triple.create(n1, p, n2));
        graph7.add(Triple.create(n2, p, n1));
        graph7.add(Triple.create(n2, p, n3));
    }

    // ----

    // ----

    @Test public void parsePath_01()           { parse(":p"); }
    @Test public void parsePath_02()           { parse("(:p)"); }
    @Test public void parsePath_03()           { parse("^:p"); }
    @Test public void parsePath_04()           { parse(":p*"); }
    @Test public void parsePath_05()           { parse(":p+"); }
    @Test public void parsePath_06()           { parse(":p?"); }

    @Test public void parsePath_10()           { parse(":p/:q"); }
    @Test public void parsePath_11()           { parse(":p|:q"); }
    @Test public void parsePath_12()           { parse(":p{1}"); }
    @Test public void parsePath_13()           { parse(":p{1,}"); }
    @Test public void parsePath_14()           { parse(":p{,1}"); }
    @Test public void parsePath_15()           { parse(":p{1,2}"); }

    @Test public void parsePath_20()           { parse(":p^:q"); }
    @Test public void parsePath_21()           { parse("^:p^:q"); }
    @Test public void parsePath_22()           { parse("^:p/:q"); }
    @Test public void parsePath_23()           { parse("^(:p/:q)"); }
    @Test public void parsePath_24()           { parse("^(:p^:q)"); }
    @Test public void parsePath_25()           { parse(":p^(:q/:r)"); }

    @Test public void parsePath_30()           { parse("!(:q|:r)"); }
    @Test public void parsePath_31()           { parse(":p/!:q/:r"); }
    @Test public void parsePath_32()           { parse("!:q/:r"); }

    @Test public void parsePathErr_01()        { parse("", false); }
    @Test public void parsePathErr_02()        { parse("()", false); }
    @Test public void parsePathErr_03()        { parse(":p :q", false); }

    // Check we get the form on the right for the expression on the left.
    @Test public void parseEquals_1()         {  parse("(:p)",        ":p"); }
    @Test public void parseEquals_2()         {  parse(":p/:q/:r",    "(:p/:q)/:r"); }
    @Test public void parseEquals_3()         {  parse("^:p^:q^:r",   "(^:p^:q)^:r"); }
    @Test public void parseEquals_4()         {  parse(":p/(:q/:r)",  ":p/(:q/:r)"); }
    @Test public void parseEquals_5()         {  parse("(:p/:q)|:r",  ":p/:q|:r"); }
    @Test public void parseEquals_6()         {  parse(":p|(:q/:r)",  ":p|:q/:r"); }
    @Test public void parseEquals_7()         {  parse("^:p/:q",      "(^:p)/:q"); }
    @Test public void parseEquals_8()         {  parse("!:q/:r",      "(!:q)/:r"); }
    @Test public void parseEquals_9()         {  parse("!:q/:r",      "(!:q)/:r"); }

    @Test public void parsePathDistinct1()    {  parse("distinct(:p)", "distinct(:p)"); }
    @Test public void parsePathDistinct2()    {  parse("distinct(:p*)", "distinct(:p*)"); }
    @Test public void parsePathDistinct3()    {  parse("distinct((:p)*)", "distinct(:p*)"); }
    @Test public void parsePathDistinct4()    {  parse(":p/distinct(:p*)/:q", ":p/distinct(:p*)/:q"); }
    @Test public void parsePathDistinct5()    {  parse(":p/distinct(:p)*/:q", ":p/distinct(:p)*/:q"); }

    @Test public void parsePathShortest1()    {  parse("shortest(:p)", "shortest(:p)"); }
    @Test public void parsePathShortest2()    {  parse("shortest(:p*)", "shortest(:p*)"); }
    @Test public void parsePathShortest3()    {  parse("shortest(:p+)", "shortest(:p+)"); }
    @Test public void parsePathShortest4()    {  parse("shortest((:p)*)", "shortest(:p*)"); }
    @Test public void parsePathShortest5()    {  parse(":p/shortest(:p*)/:q", ":p/shortest(:p*)/:q"); }
    @Test public void parsePathShortest6()    {  parse(":p/shortest(:p)*/:q", ":p/shortest(:p)*/:q"); }

    // ----

    private void parse(String string) { parse(string, true); }

    private void parse(String string, boolean expectLegal) {
        Prologue prologue = new Prologue(pmap);
        Path p = null;
        try {
            p = PathParser.parse(string, prologue);
//            System.out.println(string+" ==> "+p.toString(new Prologue(pmap)));
//            System.out.println(PathWriterSSE.asString(p, new Prologue(pmap)));
            if ( ! expectLegal )
                fail("Expected error; "+string);
        } catch (QueryParseException ex)
        {
            if ( expectLegal )
                fail("Expected success: "+string+": "+ex.getMessage());
            return;
        }
        String x = p.toString(prologue);
        Path p2 = PathParser.parse(x, prologue);
        assertEquals(p, p2);

        String sse = WriterPath.asString(p, new SerializationContext(pmap));
        Item item = SSE.parseItem(sse, pmap);
        p2 = BuilderPath.buildPath(item);
        assertEquals(p, p2);
    }

    private static void parse(String path1, String path2) {
        Prologue prologue = new Prologue(pmap);
        Path p1 = PathParser.parse(path1, prologue);
        Path p2 = PathParser.parse(path2, prologue);
        assertEquals(p1, p2);
    }

    // graphs 1 is linear so order is preserved (ARQ convenience for RDF paths), otherwise not.

    @Test public void path_01()   { testOrdered(graph1, n1,   ":p",          n2); }
    @Test public void path_02()   { testOrdered(graph1, n1,   ":p{0}",       n1); }
    @Test public void path_03()   { testOrdered(graph1, n1,   ":p{1}",       n2); }
    @Test public void path_04()   { testOrdered(graph1, n1,   ":p{2}",       n3); }
    @Test public void path_05()   { testOrdered(graph1, n1,   ":p{0,1}",     n1, n2); }
    @Test public void path_06()   { testOrdered(graph1, n1,   ":p{0,2}",     n1,n2,n3); }
    @Test public void path_07()   { testOrdered(graph1, n1,   ":p{1,2}",     n2, n3); }
    @Test public void path_08()   { testOrdered(graph1, n1,   ":p{9,9}"      ); }
    @Test public void path_09()   { testOrdered(graph1, n1,   ":p{0,9}",     n1,n2,n3,n4); }
    @Test public void path_10()   { testOrdered(graph1, n1,   ":p*",         n1,n2,n3,n4); }
    @Test public void path_11()   { testOrdered(graph1, n1,   ":p+",         n2,n3,n4); }
    @Test public void path_12()   { testOrdered(graph1, n1,   ":p?",         n1,n2); }
    @Test public void path_13()   { testOrdered(graph1, n1,   ":p/:p",       n3); }
    @Test public void path_14()   { testOrdered(graph1, n2,   "^:p",         n1); }
    @Test public void path_15()   { testOrdered(graph1, n2,   "^:p^:p"       ); }
    @Test public void path_16()   { testOrdered(graph1, n4,   "^:p^:p",      n2); }
    @Test public void path_17()   { testOrdered(graph1, n4,   "^(:p/:p)",    n2); }

    @Test public void path_18()   { testOrdered(graph1, n2,   "^:p/:p",      n2); }

    @Test public void path_20()   { test(graph2, n1,   ":p",          n2,n3); }
    @Test public void path_21()   { test(graph2, n1,   ":p/:q",       n4, n4); }
    @Test public void path_22()   { test(graph2, n2,   "^:p|:q",      n1,n4); }
    @Test public void path_23()   { test(graph2, n2,   "^(:p|^:q)*",  n1,n2,n4); }

    @Test public void path_24()   { testReverseOrdered(graph1, n2,   ":p",          n1); }
    @Test public void path_25()   { testReverseOrdered(graph1, n3,   ":p/:p",       n1); }

    @Test public void path_30()   { test(graph1, n1,   ":p*",       n1,n2,n3,n4); }
    @Test public void path_31()   { test(graph2, n1,   ":p*",       n1,n2,n3); }

//    // A DAG, one property
//    graph3.add(Triple.create(n1, p, n2));
//    graph3.add(Triple.create(n1, p, n3));
//    graph3.add(Triple.create(n2, p, n4));
//    graph3.add(Triple.create(n3, p, n4));


    @Test public void path_32()   { test(graph3, n1,   ":p{*}",     n1,n2,n3,n4,n4); }
    @Test public void path_33()   { test(graph3, n1,   ":p*",       n1,n2,n3,n4); }
    @Test public void path_34()   { test(graph3, n1,   ":p+",       n2,n3,n4); }

    @Test
    public void ungroundedInverseSequenceAlternative() {
        testUngroundedInverseSequence("^(:p/:q)|:r");
    }

    @Test
    public void ungroundedInverseSequenceAlternativeReversed() {
        testUngroundedInverseSequence(":r|^(:p/:q)");
    }

    @Test
    public void ungroundedNestedInverseSequenceAlternative() {
        testUngroundedInverseSequence("^(:p/^(^:q))|:r");
    }

    private static void testUngroundedInverseSequence(String pathStr) {
        Graph graph = GraphFactory.createDefaultGraph();
        graph.add(Triple.create(n1, p, n2));
        graph.add(Triple.create(n2, q, n3));
        Node r = NodeFactory.createURI("http://example/r");
        graph.add(Triple.create(n4, r, n5));
        Path path = PathParser.parse(pathStr, pmap);
        Var x = Var.alloc("x");
        Var y = Var.alloc("y");
        QueryIterator qIter = PathLib.execTriplePath(BindingFactory.root(), x, path, y,
                                                   ExecutionContext.createForGraph(graph));
        List<Binding> results = Iter.toList(qIter);
        List<Binding> expected = List.of(BindingFactory.binding(x, n3, y, n1),
                                        BindingFactory.binding(x, n4, y, n5));
        assertTrue(equalsUnordered(expected, results), () -> "expected:" + expected + ", got:" + results);
    }


    private static List<Binding> eval(Graph graph, String start$, String pathStr, String finish$) {
        return eval(graph, SSE.parseNode(start$, pmap), pathStr, SSE.parseNode(finish$, pmap));
    }

    private static List<Binding> eval(Graph graph, Node start, String pathStr, Node finish) {
        Path path = SSE.parsePath(pathStr, pmap);
        QueryIterator qIter = PathLib.execTriplePath(BindingFactory.root(), start, path, finish,
                                                     ExecutionContext.createForGraph(graph));
        return Iter.toList(qIter);
    }

    @Test
    public void path_35() {
        List<Binding> x = eval(graph6, "?x", "(path+ :p)", "?y");
        assertEquals(4, x.size());
    }

    @Test
    public void path_36() {
        // Same end points.
        List<Binding> x = eval(graph6, "?x", "(path+ :p)", "?x");
        assertEquals(2, x.size());
    }

    @Test
    public void path_37() {
        List<Binding> x = eval(graph6, "?x", "(path* :p)", "?x");
        assertEquals(2, x.size());
        Node node1 = x.get(0).get(Var.alloc("x"));
        Node node2 = x.get(1).get(Var.alloc("x"));
        assertFalse(node1.equals(node2));
        assertTrue(node1.equals(n1) || node1.equals(n2));
        assertTrue(node2.equals(n1) || node2.equals(n2));
    }

    @Test
    public void path_38() {
        // Same end points.
        List<Binding> x = eval(graph6, "?x", "(pathN+ :p)", "?x");

        assertEquals(2, x.size());
        Node node1 = x.get(0).get(Var.alloc("x"));
        Node node2 = x.get(1).get(Var.alloc("x"));
        assertFalse(node1.equals(node2));
        assertTrue(node1.equals(n1) || node1.equals(n2));
        assertTrue(node2.equals(n1) || node2.equals(n2));
    }

    @Test
    public void path_39() {
        List<Binding> x = eval(graph6, "?x", "(pathN* :p)", "?x");
        assertEquals(2, x.size());
    }

    @Test
    public void path_eval_startNode_notConcrete() {
        // A triple term with variables is a pattern to be matched, not a node of the
        // graph: it can not be a path evaluation start point. PathLib.execTriplePath
        // is responsible for matching it against the far end of the path.
        Node start = SSE.parseNode("<<( ?x :p ?y )>>", pmap);
        Path path = SSE.parsePath("(path+ :p)", pmap);
        assertThrows(ARQInternalErrorException.class, ()->PathEval.eval(graph1, start, path, ARQ.getContext()));
        assertThrows(ARQInternalErrorException.class, ()->PathEval.evalReverse(graph1, start, path, ARQ.getContext()));
    }

    @Test
    public void path_50() {
        List<Binding> x = eval(graph1, "?x", "(notoneof :DoesNotExist)", "<n4>");
        assertEquals(1, x.size());
    }

    @Test
    public void path_51() {
        List<Binding> x = eval(graph1, "?x", "(notoneof :DoesNotExist)", "?z");
        assertEquals(3, x.size());
    }

    @Test
    public void path_52() {
        List<Binding> x = eval(graph1, "<n1>", "(notoneof :DoesNotExist)", "?z");
        assertEquals(1, x.size());
    }

    // Shortest path is not implemented.  These also need to be verified that they are correct.
//    @Ignore @Test public void path_40()   { test(graph1, n1,   "shortest(:p*)",       n1); }
//    @Ignore @Test public void path_41()   { test(graph1, n1,   "shortest(:p+)",       n2); }
//    @Ignore @Test public void path_42()   { test(graph2, n1,   "shortest(:p*/:q)",    n4); }
//    @Ignore @Test public void path_43()   { test(graph2, n1,   "shortest(:p{*}/:q)",  n4, n4); }
//    @Ignore @Test public void path_44()   { test(graph4, n1,   "shortest(:p*/:q)",    n5); }
//    @Ignore @Test public void path_45()   { test(graph4, n1,   "shortest(:p{2,}/:q)", n6); }
//    @Ignore @Test public void path_46()   { test(graph5, n1,   "shortest(:p*/:q)",    n4, n5); }

    // ----
    private static void testOrdered(Graph graph, Node start, String string, Node...expectedNodes) {
        test(graph, start, string, expectedNodes, true, true);
    }

    private static void test(Graph graph, Node start, String string, Node...expectedNodes) {
        test(graph, start, string, expectedNodes, true, false);
    }

    private static void testReverseOrdered(Graph graph, Node start, String string, Node...expectedNodes) {
        test(graph, start, string, expectedNodes, false, true);
    }

    private static void test(Graph graph, Node start, String string, Node[] expectedNodes, boolean directionForward, boolean ordered) {
        Path p = PathParser.parse(string, pmap);
        Iterator<Node> resultsIter = directionForward
            ? PathEval.eval(graph, start, p, ARQ.getContext()) : PathEval.evalReverse(graph, start, p, ARQ.getContext());
        List<Node> results = Iter.toList(resultsIter);
        List<Node> expected = Arrays.asList(expectedNodes);
        assertTrue(equalsUnordered(expected, results), ()->"expected:" + expected + ", got:" + results);
        if ( ordered )
            assertEquals(expected, results, ()->"expected(ordered)");
    }
}
