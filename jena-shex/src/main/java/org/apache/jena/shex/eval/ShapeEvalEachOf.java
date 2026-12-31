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

import java.util.*;

import org.apache.commons.collections4.ListValuedMap;
import org.apache.commons.collections4.MultiMapUtils;
import org.apache.jena.atlas.lib.InternalErrorException;
import org.apache.jena.graph.Node;
import org.apache.jena.shex.eval.ShapeEval.ArcKey;
import org.apache.jena.shex.eval.ShapeEval.DirectedArc;
import org.apache.jena.shex.expressions.TripleExprEachOf;
import org.apache.jena.shex.expressions.TripleExpression;
import org.apache.jena.shex.sys.ValidationContext;

/*package*/ class ShapeEvalEachOf {
    // Sufficiently large and complex so separated from ShapeEval.

    /*package*/ static boolean matchesEachOf(ValidationContext vCxt, Set<DirectedArc> matchables, Node node,
                                             TripleExprEachOf eachOf, Set<Node> extras) {
        /*
         * https://github.com/hsolbrig/PyShEx/blob/master/pyshex/utils/matchesEachOfEvaluator.py
         * Special cases:
            #       Case 1: predicate occurs in exactly one expression and expression references exactly one predicate
            #                   Evaluate and return false if fail
            #       Case 2: predicate occurs two or more expressions and all expressions reference exactly one predicate
            #                   Permute predicate over expressions until a passing condition is found
            #       Case 3: expression references two or more predicates and all referenced predicates occur only once
            #                   Evaluate with set of all predicates and return false if fail
            #       Case 4: predicate occurs in two or more expressions and at least one of the referenced expressions
         */

        // ---- Preparation
        // This can be done once on parsing except that imports must have been done.
        // Unused: List<Set<Node>> exprIdxToPredicates = new ArrayList<>();

        // We use indexing for expressions because a triple expression may occur twice in the list.
        ListValuedMap<ArcKey, Integer> arcKeyToTripleExprs = MultiMapUtils.newListValuedHashMap();
        List<TripleExpression> tripleExprs = eachOf.expressions();

        int N = tripleExprs.size();
        for ( int i = 0 ; i < N ; i++ ) {
            TripleExpression tExpr = tripleExprs.get(i);
            Set<ArcKey> arcKeys = ShapeEval.findArcKeys(vCxt, tExpr);
            for ( ArcKey k : arcKeys )
                arcKeyToTripleExprs.put(k, i);
        }
        // -- end preparation.

        List<List<Set<DirectedArc>>> partitions = partition(matchables, tripleExprs, arcKeyToTripleExprs);
        if ( ShapeEval.DEBUG_eachOf ) {
            System.out.println("EachOf: "+eachOf);
            if ( partitions == null  )
                System.out.println("<null>");
            else if ( partitions.isEmpty() )
                System.out.println("<empty>");
        }

        if ( partitions == null )
            // No partition possible. e.g.triple that can't be placed.
            return false;

        // And now eval.
        boolean singlePartition = (partitions.size() == 1);
        for ( List<Set<DirectedArc>> partition : partitions ) {
            ValidationContext vCxtPartition = singlePartition ? vCxt : vCxt.create();
            boolean success = true;
            for ( int i = 0 ; i < N ; i++ ) {
                Set<DirectedArc> arcs = partition.get(i);
                TripleExpression tripleExpr = tripleExprs.get(i);

                if ( ShapeEval.DEBUG_eachOf )
                    System.out.println("Partition: "+partition);

                boolean b = ShapeEval.matches(vCxtPartition, arcs, node, tripleExpr, extras);
                if ( ShapeEval.DEBUG_eachOf )
                    System.out.println("    "+b);
                if ( !b ) {
                    success = false;
                    break;
                }
            }

            // If this partition satisfies the nested expressions, test SemActs.
            if ( success && eachOf.testSemanticActions(vCxtPartition, ShapeEval.triples(matchables)) )
                return true;
        }
        return false;
    }

    // ---- Partition generation
    // We have to use indexes for TripleExpression because a TripleExpression may occur twice so
    // a logical Map<TripleExpression instance, Set<DirectedArc>> is List<Set<DirectedArc>>

    private static List<List<Set<DirectedArc>>> partition(Collection<DirectedArc> arcs,
                                                          List<TripleExpression> tripleExprs,
                                                          ListValuedMap<ArcKey, Integer> arcKeyToTripleExprs) {
        // Any unallocateables?
        // Can each arc be placed somewhere?
        for ( DirectedArc arc : arcs ) {
            // Could do in the loop below.
            if ( ! arcKeyToTripleExprs.containsKey(arc.arcKey()) )
                // Arc predicate/direction can't be placed.
                return null;
        }

        // Start. One empty partition
        List<Set<DirectedArc>> emptyPartial = emptyPartition(tripleExprs);
        List<List<Set<DirectedArc>>> partials = new ArrayList<>();
        partials.add(emptyPartial);

        for ( DirectedArc arc : arcs ) {
            List<List<Set<DirectedArc>>> partials2 = new ArrayList<>();
            // foreach partial partition, create new partitions with the arc allocated to a slot.
            for ( List<Set<DirectedArc>> onePartial : partials ) {
                List<List<Set<DirectedArc>>> p = partition(arc, onePartial, arcKeyToTripleExprs);
                partials2.addAll(p);
            }
            partials = partials2;
        }
        return partials;
    }

    private static List<List<Set<DirectedArc>>> partition(DirectedArc arc, List<Set<DirectedArc>> partial,
                                                          ListValuedMap<ArcKey, Integer> arcKeyToTripleExprs) {
        // Places arc can go.
        List<Integer> places = arcKeyToTripleExprs.get(arc.arcKey());
        if ( places == null || places.isEmpty() )
            throw new InternalErrorException();
        List<List<Set<DirectedArc>>> result = new ArrayList<>();

        for ( int i : places ) {
            // Copy backbone.
            List<Set<DirectedArc>> partial2 = new ArrayList<>(partial);
            // Clone slot.
            Set<DirectedArc> x = partial2.get(i);
            Set<DirectedArc> x2 = new HashSet<>(x);
            // Add.
            x2.add(arc);
            partial2.set(i, x2);
            result.add(partial2);
        }
        return result;
    }

    private static List<Set<DirectedArc>> emptyPartition(List<TripleExpression> tripleExprs) {
        int N = tripleExprs.size();
        List<Set<DirectedArc>> partition = new ArrayList<>(N);
        for ( int i = 0 ; i < N ; i++ ) {
            partition.add(new HashSet<>());
        }
        return partition;
    }
}
