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

import static org.apache.jena.atlas.lib.CollectionUtils.oneElt;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.apache.jena.graph.Node;
import org.apache.jena.shex.eval.ShapeEval.DirectedArc;
import org.apache.jena.shex.expressions.TripleExprCardinality;
import org.apache.jena.shex.sys.ValidationContext;

public class ShapeEvalCardinality {

    /*package*/ static boolean matchesCardinality(ValidationContext vCxt, Set<DirectedArc> matchables, Node node,
                                                  TripleExprCardinality tripleExprCard, Set<Node> extras) {
        int min = tripleExprCard.min();
        int max = tripleExprCard.max();
        if ( max >= 0 && min > max )
            return false;

        if ( min == 1 && max == 1 )
            // Direct
            return ShapeEval.matches(vCxt, matchables, node, tripleExprCard.target(), extras)
                && tripleExprCard.testSemanticActions(vCxt, ShapeEval.triples(matchables));

        if ( matchables.isEmpty() ) {
            if ( min == 0 )
                return tripleExprCard.testSemanticActions(vCxt, Set.of());
            // min > 0: empty set can be partitioned into min empty subsets iff target matches empty.
            return ShapeEval.matches(vCxt, matchables, node, tripleExprCard.target(), extras)
                && tripleExprCard.testSemanticActions(vCxt, Set.of());
        }

        // matchables is non-empty: k = 0 repetitions cannot consume any triples.
        if ( max == 0 )
            return false;

        int maxK = (max < 0) ? matchables.size() : Math.min(max, matchables.size());
        int minNonEmpty = Math.max(1, min);

        if ( matchesAnyPartition(vCxt, matchables, node, tripleExprCard, extras, minNonEmpty, maxK) )
            return true;

        // If min > 1 and target can match empty, fewer than min non-empty subsets
        // can be padded with empty subsets to reach min repetitions.
        if ( min > 1 && ShapeEval.matches(vCxt.create(), Set.of(), node, tripleExprCard.target(), extras) ) {
            int maxPadded = Math.min(min - 1, maxK);
            if ( matchesAnyPartition(vCxt, matchables, node, tripleExprCard, extras, 1, maxPadded) )
                return true;
        }
        return false;
    }

    private static boolean matchesAnyPartition(ValidationContext vCxt, Set<DirectedArc> matchables, Node node,
                                               TripleExprCardinality tripleExprCard, Set<Node> extras,
                                               int minK, int maxK) {
        if ( minK > maxK )
            return false;
        for ( int k = minK ; k <= maxK ; k++ ) {
            List<List<Set<DirectedArc>>> partitions = partition(matchables, k);
            if ( partitions == null )
                continue;

            if ( ShapeEval.DEBUG_cardinalityOf ) {
                System.out.println("Cardinality: "+tripleExprCard);
                if ( partitions.isEmpty() ) {
                    System.out.println("--");
                    System.out.println("<empty>");
                }
                System.out.println("----");
            }

            for ( List<Set<DirectedArc>> partition : partitions ) {
                ValidationContext vCxtPartition = vCxt.create();
                boolean OK = true;

                if ( ShapeEval.DEBUG_cardinalityOf )
                    System.out.println(partition);

                // One partition
                for ( Set<DirectedArc> part : partition ) {
                    boolean b = ShapeEval.matches(vCxtPartition, part, node, tripleExprCard.target(), extras);
                    if ( ShapeEval.DEBUG_cardinalityOf )
                        System.out.println("  "+b);
                    if ( !b ) {
                        OK = false;
                        break;
                    }
                }
                if ( OK && tripleExprCard.testSemanticActions(vCxtPartition, ShapeEval.triples(matchables)) )
                    return true;
            }
        }
        return false;
    }

    // Consider using Algorithm H : Knuth using integers for the triples ()i.e. copyeds to a list)
    // so that we can use "a1 < a2"

    /* The ways to partition into exactly k boxes.<br/> The algorithm (induction):
     *
     * In a partition involving "A" we have:
     *
     * 1/ either A is a singleton, and the rest is a permutation of the set without A
     * in k-1 slots
     *
     * 2/ or A is one of the permutations, and if removed, the rest are a permutation
     *    of the set without A in k slots.
     *
     * Do the remainder cases and build this case.
     */
    private static <X> List<List<Set<X>>> partition(Set<X> collection, int k) {
        if ( k <= 0 )
            return null;
        if ( collection.size() < k )
            return null;
        if ( k == 1 )
            return List.of(List.of(collection));
        // Choose an element.
        if ( collection.size() == k ) {
            // Only one way. Explode.
            // Explode matches.
            List<Set<X>> result1 = new ArrayList<>();
            collection.forEach(item->{
                Set<X> xs = new HashSet<>();
                xs.add(item);
                result1.add(xs);
            });
            return List.of(result1);
        }

        X item = oneElt(collection);
        Set<X> processing = new HashSet<>(collection);
        processing.remove(item);

        List<List<Set<X>>> results = new ArrayList<>();


        // Case 1: singleton item.
        // For all permutations of the rest in (k-1) slots,
        //    add a singleton set to each list of partitions.
        List<List<Set<X>>> x2 = partition(processing, k-1);
        if ( x2 != null ) {
            for ( List<Set<X>> partition : x2 ) {
                List<Set<X>> partition2 = new ArrayList<>(partition);
                partition2.add(Set.of(item));
                results.add(partition2);
            }
        }

        // Case 2: item in each partition not as a singleton.
        // For all permutations of the rest
        //    add the removed element to one of the partition sets.
        List<List<Set<X>>> x = partition(processing, k);

        for ( int i = 0 ; i < x.size() ; i++ ) {
            List<Set<X>> subPartition = x.get(i);

            for ( int j = 0 ; j < subPartition.size() ; j++ ) {
                Set<X> box = new HashSet<>(subPartition.get(j));
                List<Set<X>> withItem = new ArrayList<>(subPartition);
                box.add(item);
                withItem.set(j, box);
                results.add(withItem);
            }
        }

        return results;
    }
}
