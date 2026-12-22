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

package org.apache.jena.shex.eval;

import static org.apache.jena.atlas.lib.StreamOps.toSet;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;

import org.apache.jena.atlas.lib.NotImplemented;
import org.apache.jena.graph.Graph;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.Triple;
import org.apache.jena.shex.ShexException;
import org.apache.jena.shex.ShexSchema;
import org.apache.jena.shex.expressions.*;
import org.apache.jena.shex.sys.ReportItem;
import org.apache.jena.shex.sys.ValidationContext;
import org.apache.jena.system.G;
import org.apache.jena.util.iterator.ExtendedIterator;

public class ShapeEval {

    static boolean DEBUG = false;
    static boolean DEBUG_eachOf = DEBUG;
    static boolean DEBUG_cardinalityOf = DEBUG;

    public static void debug(boolean debug) {
        DEBUG = debug;
        DEBUG_eachOf = debug;
        DEBUG_cardinalityOf = debug;
    }

    // With help from the ideas (not code) of:
    // https://github.com/hsolbrig/PyShEx/blob/master/pyshex/shape_expressions_language/p5_5_shapes_and_triple_expressions.py

    public static boolean matchesShapeExpr(ValidationContext vCxt, ShapeExpression shapeExpr, Node node) {
        return shapeExpr.satisfies(vCxt, node);
    }

    /*package*/ record DirectedArc(Triple triple, boolean reverse) {
        Node predicate() { return triple.getPredicate(); }
        ArcKey arcKey() { return new ArcKey(triple.getPredicate(), reverse); }
    }

    /*package*/ record ArcKey(Node predicate, boolean reverse) {}

    /*package*/ static Set<Triple> triples(Set<DirectedArc> arcs) {
        return toSet(arcs.stream().map(DirectedArc::triple));
    }

    /*package*/ public static boolean matchesTripleExpr(ValidationContext vCxt, TripleExpression tripleExpr, Node node, Set<Node> extras, boolean closed) {
        Set<Triple> arcsOut = new HashSet<>();
        arcsOut(arcsOut, vCxt.getData(), node);
        Set<Triple> arcsIn = new HashSet<>();
        arcsIn(arcsIn, vCxt.getData(), node);

        Set<ArcKey> arcKeys = findArcKeys(vCxt, tripleExpr);
        Set<TripleConstraint> outgoingExtraConstraints = null;
        if ( extras != null && ! extras.isEmpty() ) {
            outgoingExtraConstraints = toSet(findTripleConstraint(vCxt, tripleExpr).stream()
                .filter(tc -> ! tc.reverse() && extras.contains(tc.getPredicate())));
        }

        Set<DirectedArc> matchables = new HashSet<>();
        Set<Triple> matchablesOut = new HashSet<>();
        for ( Triple t : arcsOut ) {
            Node pred = t.getPredicate();
            if ( arcKeys.contains(new ArcKey(pred, false)) ) {
                matchablesOut.add(t);
                if ( outgoingExtraConstraints != null && extras.contains(pred)
                     && ! matchesAnyConstraint(vCxt, outgoingExtraConstraints, t) ) {
                    // ShEx 2.1 §5.5.1: outgoing EXTRA arc matching no outgoing TripleConstraint
                    // belongs in remainder rather than matched.
                    continue;
                }
                matchables.add(new DirectedArc(t, false));
            }
        }
        for ( Triple t : arcsIn ) {
            if ( arcKeys.contains(new ArcKey(t.getPredicate(), true)) ) {
                matchables.add(new DirectedArc(t, true));
            }
        }

        boolean b = matches(vCxt, matchables, node, tripleExpr, extras);
        if ( ! b )
            return false;
        if ( closed ) {
            // CLOSED : no other outgoing triples.
            Set<Triple> non_matchables = toSet(arcsOut.stream().filter(t -> !matchablesOut.contains(t)));
            if ( ! non_matchables.isEmpty() )
                return false;
        }
        return true;
    }

    private static boolean matchesAnyConstraint(ValidationContext vCxt, Set<TripleConstraint> constraints, Triple t) {
        Node pred = t.getPredicate();
        Node obj = t.getObject();
        for ( TripleConstraint tc : constraints ) {
            if ( pred.equals(tc.getPredicate()) ) {
                ShapeExpression shExpr = tc.getShapeExpression();
                if ( shExpr == null || shExpr.satisfies(vCxt.create(), obj) )
                    return true;
            }
        }
        return false;
    }

    static boolean matches(ValidationContext vCxt, Set<DirectedArc> matchables, Node node, TripleExpression tripleExpr, Set<Node> extras) {
        return matchesExpr(vCxt, matchables, node, tripleExpr, extras);
    }

    private static boolean matchesExpr(ValidationContext vCxt, Set<DirectedArc> T, Node node, TripleExpression tripleExpr, Set<Node> extras) {
        if ( tripleExpr instanceof TripleExprEachOf eachOf ) {
            return ShapeEvalEachOf.matchesEachOf(vCxt, T, node, eachOf, extras);
        }
        else if ( tripleExpr instanceof TripleExprOneOf oneOf ) {
            return ShapeEvalOneOf.matchesOneOf(vCxt, T, node, oneOf, extras);
        }
        else if ( tripleExpr instanceof TripleExprRef ref ) {
            return matchesTripleExprRef(vCxt, T, node, ref, extras);
        }
        else if ( tripleExpr instanceof TripleExprCardinality card) {
            return ShapeEvalCardinality.matchesCardinality(vCxt, T, node, card, extras);
        }
        else if ( tripleExpr instanceof TripleConstraint constraint) {
            return ShapeEvalTripleConstraint.matchesCardinalityTC(vCxt, T, node, constraint, extras);
        }
        else if ( tripleExpr instanceof TripleExprNone ) {
            return T.isEmpty();
        }
        throw new NotImplemented(tripleExpr.getClass().getSimpleName());
    }

    private static boolean matchesTripleExprRef(ValidationContext vCxt, Set<DirectedArc> matchables, Node node, TripleExprRef ref, Set<Node> extras) {
        Node label = ref.ref();
        if ( label == null ) {}
        TripleExpression tripleExpr = vCxt.getTripleExpression(label);
        if ( tripleExpr == null ) {
            ReportItem rItem = new ReportItem("Failed to get triple expression from reference", label);
            vCxt.reportEntry(rItem);
        }
        return matches(vCxt, matchables, node, tripleExpr, extras);
    }

    // Recursive.
    private static TripleExprVisitor walk(ShexSchema shapes, TripleExprVisitor step) {
        //Walker
        return new TripleExprVisitor() {
            @Override
            public void visit(TripleExprCardinality expr) {
                expr.visit(step);
                expr.target().visit(this);
            }

            @Override
            public void visit(TripleExprEachOf expr) {
                expr.visit(step);
                expr.expressions().forEach(ex -> ex.visit(this));
            }

            @Override
            public void visit(TripleExprOneOf expr) {
                expr.visit(step);
                expr.expressions().forEach(ex -> ex.visit(this));
            }

            @Override
            public void visit(TripleExprNone expr) {
                expr.visit(step);
            }

            @Override
            public void visit(TripleExprRef expr) {
                expr.visit(step);
                if ( expr.ref() == null )
                    throw new ShexException("Failed to dereference : "+expr.ref());
                shapes.getTripleExpression(expr.ref()).visit(this);
            }

            @Override
            public void visit(TripleConstraint expr) {
                expr.visit(step);
            }
        };
    }

    /*package*/ static Set<TripleConstraint> findTripleConstraint(ValidationContext vCxt, TripleExpression tripleExpr) {
        Set<TripleConstraint> constraints = new HashSet<>();
        tripleExpr.visit(accumulator(vCxt.getShapes(), constraints, Function.identity()));
        return constraints;
    }

    /*package*/ static Set<ArcKey> findArcKeys(ValidationContext vCxt, TripleExpression tripleExpr) {
        Set<ArcKey> arcKeys = new HashSet<>();
        tripleExpr.visit(accumulator(vCxt.getShapes(), arcKeys, tc -> new ArcKey(tc.getPredicate(), tc.reverse())));
        return arcKeys;
    }

    private static <X> TripleExprVisitor accumulator(ShexSchema shapes, Set<X> acc, Function<TripleConstraint, X> mapper) {
        TripleExprVisitor step = new TripleExprVisitor() {
            @Override
            public void visit(TripleConstraint tripleConstraint) {
                acc.add(mapper.apply(tripleConstraint));
            }
        };
        return walk(shapes, step);
    }

    private static void arcsOut(Set<Triple> neigh, Graph graph, Node node) {
        ExtendedIterator<Triple> x = G.find(graph, node, null, null);
        x.forEach(neigh::add);
    }

    private static void arcsIn(Set<Triple> neigh, Graph graph, Node node) {
        ExtendedIterator<Triple> x = G.find(graph, null, null, node);
        x.forEach(neigh::add);
    }
}
