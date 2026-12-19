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

package org.apache.jena.system;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;

import org.apache.jena.atlas.iterator.Iter;
import org.apache.jena.atlas.iterator.IteratorConcat;
import org.apache.jena.graph.Graph;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.graph.Triple;
import org.apache.jena.sparql.core.BasicPattern;
import org.apache.jena.sparql.util.graph.GNode;
import org.apache.jena.sparql.util.graph.GraphList;
import org.apache.jena.sys.JenaSystem;
import org.apache.jena.util.iterator.NiceIterator;
import org.apache.jena.vocabulary.RDF;

/**
 * Operations on RDF Collections (RDF Lists).
 * <p>
 * Operations may throw {@link RDFDataException} if the list is not well-formed.
 * <p>
 * Operations check for exactly {@code rdf:first}, and exactly one {@code rdf:rest},
 * but do not check for cycles unless noted in their javadoc.
 * <p>
 * To get a list of all the items in a list, use {@link #members} operations, which
 * does check for cycles, or if the list is known to be well-formed, one of the {@link #elements}
 * operations, which do not check for cycles.
 * <p>
 * The {@link #contains} operation does not check for cycles so that repeated use on
 * a list does not perform duplicate checking work repeatedly.
 * <p>
 * If a list is potentially mal-formed by having a cycle, check first with
 * {@link #isWellformedList(Graph, Node)} or
 * {@link #isWellformedListEx(Graph, Node)}.
 * <p>
 * List validation only needs to be performed once.
 * <p>
 * List arising from parsing Turtle or TriG syntax for lists will be cycle-free.
 * <p>
 * <b>This class is <em>not</em> public API</b>.
 *  <p>
 *  See also {@link GraphList} which uses a "findable" abstraction in combination
 *  with {@link GNode} to work on a graph or lists of triples.
 */
public class GList {

    static { JenaSystem.init(); }

    private static final Node CAR = RDF.Nodes.first;
    private static final Node CDR = RDF.Nodes.rest;
    private static final Node NIL = RDF.Nodes.nil;
    private static final Node RDF_TYPE = RDF.Nodes.type;
    private static final long BAD_LIST = -1;
    private static final Function<String, RuntimeException> stdExceptionMaker = RDFDataException::new;

    // forEach (unchecked).

    /**
     * Check for a valid list; throw a {@link RDFDataException} if the list is bad in some way.
     * The {@link RDFDataException} message indicates the problem with the list.
     * @param graph
     * @param list
     */
    public static void isWellformedListEx(Graph graph, Node list) {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(list);
        forEachMember(graph, list, false, null, stdExceptionMaker);
    }

    /** Check for a valid list; throw a {@link RDFDataException} if the list is bad in some way.
     * The {@link RDFDataException} message indicates the problem with the list.
     * @param graph
     * @param list
     * @param closedCells - whether to check that only {@code rdf:first} and {@code rdf:next} are used on a list cell
     */
    public static void isWellformedListEx(Graph graph, Node list, boolean closedCells) {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(list);
        forEachMember(graph, list, closedCells, null, stdExceptionMaker);
    }

    /**
     * Check for a valid list; return true if well-formed else return false.
     * Use {@link #isWellformedListEx(Graph, Node)} to get an except with an
     * informational message about the problem detected.
     *
     * @param graph
     * @param list
     */
    public static boolean isWellformedList(Graph graph, Node list) {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(list);
        return forEachMember(graph, list, false, null, null) != BAD_LIST;
    }

    /** Check for a valid list; return true if well-formed else return false.
     * Use {@link #isWellformedListEx(Graph, Node, boolean)} to get an except with an
     * informational message about the problem detected.
     * @param graph
     * @param list
     * @param closedCells - whether to check that only rdf:first and rdf:next are used on a list cell
     */
    public static boolean isWellformedList(Graph graph, Node list, boolean closedCells) {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(list);
        return forEachMember(graph, list, closedCells, null, null) != BAD_LIST;
    }

    /**
     * Return the members of a well-formed RDF list.
     * @throws RDFDataException if the list is not well-formed, including if it has a cycle.
     */
    public static List<Node> members(Graph graph, Node list) {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(list);
        if ( list.equals(NIL) )
            return List.of();
        List<Node> acc = new ArrayList<>();
        forEachMember(graph, list, false, acc::add, stdExceptionMaker);
        return acc;
    }

    /**
     * Accumulate the members of a well-formed RDF list.
     * @throws RDFDataException if the list is not well-formed, including if it has a cycle.
     */
    public static void members(Graph graph, Node list, Collection<Node> acc) {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(list);
        if ( list.equals(NIL) )
            return;
        forEachMember(graph, list, false, acc::add, stdExceptionMaker);
    }

    /**
     * Return the elements of a well-formed RDF list.
     * This operation does not check for cycles.
     * {@link #members} is has the same result and incorporates a well-formness cycle check.
     */
    public static List<Node> elements(Graph graph, Node list) {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(list);

        if ( list.equals(NIL) )
            return List.of();
        List<Node> acc = new ArrayList<>();
        elements(graph, list, acc);
        return acc;
    }

    /**
     * Accumulate the elements of a well-formed RDF list.
     * This operation does not check for cycles.
     */
    public static void elements(Graph graph, Node list, Collection<Node> acc) {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(list);
        Objects.requireNonNull(acc);
        if ( list.equals(NIL) )
            return;
        Node cell = list;
        while ( ! listEnd(graph, cell) ) {
            Node elt = G.getOneSP(graph, cell, CAR);
            Node next = G.getOneSP(graph, cell, CDR);
            acc.add(elt);
            cell = next;
        }
    }

    /**
     * Run an action on each element of a list, in order.
     * @see #iterator(Graph, Node)
     */
    public static void forEach(Graph graph, Node list, Consumer<Node> action) {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(list);
        Objects.requireNonNull(action);
        if ( list.equals(NIL) )
            return;
        // No cycle checking.
        long countElts = 0;
        Node cell = list;
        while(!listEnd(graph, cell) ) {
            Node elt = G.getOneSP(graph, cell, CAR);
            Node next = G.getOneSP(graph, cell, CDR);
            cell = next;
            action.accept(elt);
        }
    }

    /**
     * Return the length of a well-formed list.
     * This operations assumes the list is well-formed.
     * See {@link #isWellformedList(Graph, Node)} for check a list.
     */
    public static long listLength(Graph graph, Node list) {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(list);
        return forEachMember(graph, list, false, null, stdExceptionMaker);
    }

    /** Return the length of a well-formed list represented by a GNode, or -1 if it is not a list. */
    public static int listLength(GNode gnode) {
        Objects.requireNonNull(gnode);
        if ( !isListNode(gnode) )
            return -1;
        return (int)forEachMember(gnode, false, null, null);
    }

    // --------

    /**
     * Return an iterator over the list.
     * The iterator does not check for well-formed lists.
     * Ensure the list is well-formed - {@link #isWellformedListEx(Graph, Node)}.
     *
     * @see #forEach
     */
    public static Iterator<Node> iterator(Graph graph, Node list) {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(list);
        return new RDFListIterator(graph, list);
    }

    /**
     * Return the first index of an occurrence of a node in a list.
     * Return -1 for not in list.
     * Indexes start at 0.
     * @param graph
     * @param list
     * @param item to check
     */
    public static int indexOf(Graph graph, Node list, Node item) {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(list);
        Objects.requireNonNull(item);
        List<Node> elements = members(graph, list);
        for ( int i = 0; i < elements.size(); i++ ) {
            if ( item.sameTermAs(elements.get(i)) )
                return i;
        }
        return -1;
    }

    /**
     * Return whether an item is in the list.
     * Return for not in list.
     * @param graph
     * @param list
     * @param item to check for
     */
    public static boolean contains(Graph graph, Node list, Node item) {
        return indexOf(graph, list, item) >= 0;
    }

    /**
     * Return the list element at an index (indexes start at 0).
     * <p>
     * Do not use this to iterate over a list - consider using {@link #members} to
     * collect the list in a single pass.
     */
    public static Node get(Graph graph, Node list, int index) {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(list);
        if ( index < 0 )
            return null;
        List<Node> elements = members(graph, list);
        return index < elements.size() ? elements.get(index) : null;
    }

    /** Return the member at an index, or null if the node is not a list or the index is out of range. */
    public static Node get(GNode gnode, int index) {
        Objects.requireNonNull(gnode);
        if ( index < 0 || !isListNode(gnode) )
            return null;
        List<Node> elements = members(gnode);
        return index < elements.size() ? elements.get(index) : null;
    }

    /** Return the first index of an item, or -1 if the node is not a list or the item is absent. */
    public static int indexOf(GNode gnode, Node item) {
        Objects.requireNonNull(gnode);
        Objects.requireNonNull(item);
        if ( !isListNode(gnode) )
            return -1;
        List<Node> elements = members(gnode);
        for ( int i = 0; i < elements.size(); i++ ) {
            if ( item.sameTermAs(elements.get(i)) )
                return i;
        }
        return -1;
    }

    /** Return whether an item occurs in a list represented by a GNode. */
    public static boolean contains(GNode gnode, Node item) {
        return indexOf(gnode, item) >= 0;
    }

    /** Return every index of an item in a list represented by a GNode. */
    public static List<Integer> indexes(GNode gnode, Node item) {
        Objects.requireNonNull(gnode);
        Objects.requireNonNull(item);
        if ( !isListNode(gnode) )
            return List.of();
        List<Node> elements = members(gnode);
        List<Integer> indexes = new ArrayList<>();
        for ( int i = 0; i < elements.size(); i++ ) {
            if ( item.sameTermAs(elements.get(i)) )
                indexes.add(i);
        }
        return indexes;
    }

    /** Return the number of times an item occurs in a list represented by a GNode. */
    public static int occurs(GNode gnode, Node item) {
        return indexes(gnode, item).size();
    }

    public static boolean isListNode(Graph graph, Node node) {
        if ( node.equals(NIL) )
            return true;
        // Well-formedness check.
        return isCons(graph, node);
    }

    /** Check whether a GNode is an RDF list node. */
    public static boolean isListNode(GNode gnode) {
        Objects.requireNonNull(gnode);
        return gnode.node.equals(NIL) || isCons(gnode);
    }

    /** Return the members of a well-formed RDF list represented by a GNode. */
    public static List<Node> members(GNode gnode) {
        Objects.requireNonNull(gnode);
        if ( gnode.node.equals(NIL) )
            return List.of();
        List<Node> acc = new ArrayList<>();
        forEachMember(gnode, false, acc::add, stdExceptionMaker);
        return acc;
    }

    /** Accumulate the members of a well-formed RDF list represented by a GNode. */
    public static void members(GNode gnode, Collection<Node> acc) {
        Objects.requireNonNull(gnode);
        Objects.requireNonNull(acc);
        if ( !gnode.node.equals(NIL) )
            forEachMember(gnode, false, acc::add, stdExceptionMaker);
    }

    /** Return the triples that form a well-formed RDF list represented by a GNode. */
    public static List<Triple> allTriples(GNode gnode) {
        List<Triple> acc = new ArrayList<>();
        allTriples(gnode, acc);
        return acc;
    }

    /** Return the triples that form a well-formed RDF list. */
    public static List<Triple> allTriples(Graph graph, Node list) {
        return allTriples(new GNode(graph, list));
    }

    /** Accumulate the triples that form a well-formed RDF list. */
    public static void allTriples(Graph graph, Node list, Collection<Triple> acc) {
        allTriples(new GNode(graph, list), acc);
    }

    /** Accumulate the triples that form a well-formed RDF list represented by a GNode. */
    public static void allTriples(GNode gnode, Collection<Triple> acc) {
        Objects.requireNonNull(gnode);
        Objects.requireNonNull(acc);
        members(gnode); // Validate shape and cycles before walking the cells.
        Node cell = gnode.node;
        while ( !listEnd(cell) ) {
            Triple first = getTriple(gnode, cell, CAR);
            Triple rest = getTriple(gnode, cell, CDR);
            acc.add(first);
            acc.add(rest);
            cell = rest.getObject();
        }
    }

    /** Return the index of every occurrence of {@code item} in a well-formed list. */
    public static List<Integer> indexes(Graph graph, Node list, Node item) {
        Objects.requireNonNull(item);
        List<Integer> indexes = new ArrayList<>();
        List<Node> elements = members(graph, list);
        for ( int i = 0; i < elements.size(); i++ ) {
            if ( item.sameTermAs(elements.get(i)) )
                indexes.add(i);
        }
        return indexes;
    }

    /** Return the number of occurrences of {@code item} in a well-formed list. */
    public static int occurs(Graph graph, Node list, Node item) {
        return indexes(graph, list, item).size();
    }

    /** Find all candidate list heads in a graph. */
    public static Set<Node> findAllLists(Graph graph) {
        Objects.requireNonNull(graph);
        return findAllLists(new GNode(graph, Node.ANY));
    }

    /** Find all candidate list heads in a graph or a findable collection of triples. */
    public static Set<Node> findAllLists(GNode gnode) {
        Objects.requireNonNull(gnode);
        Set<Node> acc = new HashSet<>();
        Iterator<Triple> iter = gnode.findable.find(Node.ANY, CDR, Node.ANY);
        try {
            while ( iter.hasNext() ) {
                Node node = iter.next().getSubject();
                if ( !gnode.findable.contains(Node.ANY, CDR, node) )
                    acc.add(node);
            }
        } finally {
            NiceIterator.close(iter);
        }

        iter = gnode.findable.find(Node.ANY, Node.ANY, NIL);
        try {
            while ( iter.hasNext() ) {
                Triple triple = iter.next();
                if ( !triple.getPredicate().equals(CDR) ) {
                    acc.add(NIL);
                    break;
                }
            }
        } finally {
            NiceIterator.close(iter);
        }
        if ( gnode.findable.contains(NIL, Node.ANY, Node.ANY) )
            acc.add(NIL);
        return acc;
    }

    /** Find the list heads containing a given member. */
    public static List<Node> listFromMember(Graph graph, Node member) {
        Objects.requireNonNull(graph);
        return listFromMember(new GNode(graph, member), member);
    }

    /** Find list heads containing the node stored in {@code gnode}. */
    public static List<Node> listFromMember(GNode gnode) {
        Objects.requireNonNull(gnode);
        return listFromMember(gnode, gnode.node);
    }

    /** Find list heads containing a member in a graph or findable collection of triples. */
    public static List<Node> listFromMember(GNode gnode, Node member) {
        Objects.requireNonNull(gnode);
        Objects.requireNonNull(member);
        Set<Node> heads = new LinkedHashSet<>();
        Iterator<Triple> iter = gnode.findable.find(Node.ANY, CAR, member);
        try {
            while ( iter.hasNext() ) {
                Node cell = iter.next().getSubject();
                Set<Node> visited = new HashSet<>();
                while ( cell != null && !cell.equals(NIL) ) {
                    if ( !visited.add(cell) )
                        throw new RDFDataException("Cyclic list: " + cell);
                    Node previous = null;
                    Iterator<Triple> reverse = gnode.findable.find(Node.ANY, CDR, cell);
                    try {
                        if ( reverse.hasNext() )
                            previous = reverse.next().getSubject();
                    } finally {
                        NiceIterator.close(reverse);
                    }
                    if ( previous == null ) {
                        heads.add(cell);
                        break;
                    }
                    cell = previous;
                }
            }
        } finally {
            NiceIterator.close(iter);
        }
        return new ArrayList<>(heads);
    }

    /** Calculate {@code ?s list:member ?o} as if it were a graph find. */
    public static Iterator<Triple> listMember(Graph graph, Node subject, Node object) {
        Objects.requireNonNull(graph);
        return listMember(new GNode(graph, subject), subject, object);
    }

    /** Calculate {@code ?s list:member ?o} over a graph or findable collection of triples. */
    public static Iterator<Triple> listMember(GNode gnode, Node subject, Node object) {
        Objects.requireNonNull(gnode);
        if ( isAny(subject) ) {
            IteratorConcat<Triple> results = new IteratorConcat<>();
            for ( Node list : findAllLists(gnode) )
                results.add(listMember(gnode, list, object));
            return results;
        }
        GNode subjectNode = new GNode(gnode, subject);
        // Property-function argument lists produced by listToTriples have the
        // legacy empty head cell used by GraphList. Keep supporting that form
        // here without weakening the RDF-list validation APIs.
        if ( !isListNode(subjectNode) && !gnode.findable.contains(subject, CDR, Node.ANY) )
            return Iter.nullIterator();
        List<Node> listMembers = listMembersForPropertyFunction(subjectNode);
        if ( !isAny(object) ) {
            return listMembers.contains(object)
                    ? Iter.singletonIterator(Triple.create(subject, org.apache.jena.sparql.vocabulary.ListPFunction.nListMember, object))
                    : Iter.nullIterator();
        }
        return Iter.map(listMembers.iterator(), member ->
                Triple.create(subject, org.apache.jena.sparql.vocabulary.ListPFunction.nListMember, member));
    }

    /** Return members using the legacy property-function list encoding. */
    public static List<Node> listMembersForPropertyFunction(GNode gnode) {
        Objects.requireNonNull(gnode);
        List<Node> acc = new ArrayList<>();
        Set<Node> visited = new HashSet<>();
        Node cell = gnode.node;
        while ( !listEnd(cell) ) {
            if ( !visited.add(cell) )
                throw new RDFDataException("Cyclic list: " + cell);
            Triple first = getTriple(gnode, cell, CAR);
            Triple rest = getTriple(gnode, cell, CDR);
            if ( first != null )
                acc.add(first.getObject());
            if ( rest == null )
                break;
            cell = rest.getObject();
        }
        return acc;
    }

    /** Convert list elements to triples in a basic graph pattern and return the head. */
    public static Node listToTriples(List<Node> list, BasicPattern bgp) {
        Objects.requireNonNull(list);
        Objects.requireNonNull(bgp);
        if ( list.isEmpty() )
            return NIL;
        Node head = NodeFactory.createBlankNode();
        Node cell = head;
        for ( Node element : list ) {
            Node consCell = NodeFactory.createBlankNode();
            bgp.add(Triple.create(cell, CDR, consCell));
            bgp.add(Triple.create(consCell, CAR, element));
            cell = consCell;
        }
        // Keep the empty head cell used by property-function argument lists.
        // This is the established GraphList encoding and is not a plain RDF collection.
        bgp.add(Triple.create(cell, CDR, NIL));
        return head;
    }

    /**
     * Run over a list, checking for cycles and well-formed list cons cells.
     * Call an action on each element if {@ocde elementAction} is not null.
     * For a bad list, throw an exception or return -1 if {@code exceptionMaker} is null.
     */
    private static long forEachMember(Graph graph, Node node,
                                      boolean closedCells,
                                      Consumer<Node> elementAction,
                                      Function<String, RuntimeException> exceptionMaker) {
        return forEachMember(new GNode(graph, node), closedCells, elementAction, exceptionMaker);
    }

    private static long forEachMember(GNode gnode,
                                      boolean closedCells,
                                      Consumer<Node> elementAction,
                                      Function<String, RuntimeException> exceptionMaker) {
        Node cell = gnode.node;
        Set<Node> visited = new HashSet<>();
        long numListElements = 0 ;
        while (!listEnd(cell)) {
            if ( visited.contains(cell) ) {
                badListEx("Cyclic list", cell, exceptionMaker);
                return -1;
            }
            visited.add(cell);
            // rdf:first elt;  rdf:rest next;
            Node elt = null;
            Node next = null;
            Iterator<Triple> iterSP = gnode.findable.find(cell, Node.ANY, Node.ANY);
            try {
                while(iterSP.hasNext()) {
                    Triple t = iterSP.next();
                    Node predicate = t.getPredicate();

                    if ( CAR.equals(predicate) ) {
                        if ( elt != null ) {
                            badListEx("List contains an element with two rdf:first", cell, exceptionMaker);
                            return -1;
                        }
                        elt = t.getObject();
                        continue;
                    }
                    if ( CDR.equals(predicate) ) {
                        if ( next != null ) {
                            badListEx("List contains an element with two rdf:next", cell, exceptionMaker);
                            return -1;
                        }
                        next = t.getObject();
                        continue;
                    }
                    if ( RDF_TYPE.equals(predicate) ) {
                        // Allow rdf:type on a list cons cell.
                        continue;
                    }

                    if ( closedCells ) {
                        badListEx("List contains non-list triples", cell, exceptionMaker);
                        return -1;
                    }
                }

                if ( elt == null ) {
                    badListEx("List contains an element with no rdf:first", gnode.node, exceptionMaker);
                    return -1;
                }
                if ( next == null ) {
                    badListEx("List contains an element with no rdf:next", gnode.node, exceptionMaker);
                    return -1;
                }
                // Valid list element
                numListElements++;
                if ( elementAction != null )
                    elementAction.accept(elt);
                cell = next;
            } finally { NiceIterator.close(iterSP); }
        }
        return numListElements;
    }

    private static class RDFListIterator implements Iterator<Node> {

        private Function<String, RuntimeException> exceptionMaker = RDFDataException::new;
        private final Graph graph;
        private Node current = null;

        RDFListIterator(Graph graph, Node node) {
            this.graph = graph;
            this.current = node;
            //isWellformedListEx(graph, node);
        }

        @Override
        public boolean hasNext() {
            return ! listEnd(graph, current);
        }

        @Override
        public Node next() {
            // Assume well-formed.
            Node elt = G.getOneSP(graph, current, CAR);
            Node next = G.getOneSP(graph, current, CDR);
            current = next;
            return elt;
        }

        // Very complicated for the sake of walking the list once.
        // Instead, expect the caller to have validated the list once before list operations.
//        @Override
//        public Node next() {
//            if ( listEnd(graph, current) )
//                throw new NoSuchElementException();
//            if ( true ) {
//                // Checking.
//                ExtendedIterator<Triple> iterSP = G.find(graph, current, null, null);
//                try {
//                    Node elt = null;
//                    Node next = null;
//                    boolean closedCells = true;
//
//                    while(iterSP.hasNext()) {
//                        Triple t = iterSP.next();
//                        Node predicate = t.getPredicate();
//
//                        if ( CAR.equals(predicate) ) {
//                            if ( elt != null ) {
//                                badListEx("List contains an element with two rdf:first", null, exceptionMaker);
//                                throw new NoSuchElementException();
//                            }
//                            elt = t.getObject();
//                            continue;
//                        }
//                        if ( CDR.equals(predicate) ) {
//                            if ( next != null ) {
//                                badListEx("List contains an element with two rdf:next", null, exceptionMaker);
//                                throw new NoSuchElementException();
//                            }
//                            next = t.getObject();
//                            continue;
//                        }
//                        if ( RDF_TYPE.equals(predicate) ) {
//                            // Allow rdf:type on a list cons cell.
//                            continue;
//                        }
//
//                        if ( closedCells ) {
//                            badListEx("List contains non-list triples", null, exceptionMaker);
//                            throw new NoSuchElementException();
//                        }
//                    }
//                    current = next;
//                    return elt;
//                } finally { iterSP.close(); }
//
//            } else {
//                // Assume well-formed.
//                Node elt = G.getOneSP(graph, current, CAR);
//                Node next = G.getOneSP(graph, current, CDR);
//                current = next;
//                return elt;
//            }
//        }
    }

    private static boolean isCons (Graph graph, Node node) {
        return G.hasOneSP(graph, node, CDR) && G.hasOneSP(graph, node, CAR);
    }

    private static boolean isCons(GNode gnode) {
        return gnode.findable.count(gnode.node, CDR, Node.ANY) == 1
                && gnode.findable.count(gnode.node, CAR, Node.ANY) == 1;
    }

    private static Triple getTriple(GNode gnode, Node subject, Node predicate) {
        Iterator<Triple> iter = gnode.findable.find(subject, predicate, Node.ANY);
        try {
            return iter.hasNext() ? iter.next() : null;
        } finally {
            NiceIterator.close(iter);
        }
    }

    private static boolean isAny(Node node) {
        return node == null || Node.ANY.equals(node);
    }

    private static boolean listEnd(Node node) {
        return node == null || node.equals(NIL);
    }

    private static boolean listEnd(Graph graph, Node node) {
        return listEnd(node);
    }

    /** Check for a valid list; return true if the list is well-formed else return false
     * @param graph
     * @param node
     * @param closedCells - whether to check that only rdf:first and rdf:next are used on a list cell
     */
    private static void badListEx(String msg, Node node, Function<String, RuntimeException> exceptionMaker ) {
        if ( exceptionMaker != null )
            throw exceptionMaker.apply(msg);
    }
}
