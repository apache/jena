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

package org.apache.jena.tdb2.solver.skipscan;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.apache.jena.graph.Node;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.main.solver.SolverLib;
import org.apache.jena.sparql.util.VarUtils;

/**
 * A triple or quad pattern for skip-scan planning. In both masks, bit {@code i}
 * refers to slot {@code i} in tuple order, before mapping to a physical index.
 *
 * @param tuple the pattern in SPO or GSPO order
 * @param projection variables requested in the final result, including any bound within triple terms
 * @param intermediateProjectionMask first top-level occurrence of each variable to bind
 *        for the final projection or for matching a variable shared with a triple term
 * @param equalityLinks links from repeated top-level variables to their first occurrence,
 *        or {@code null} if none repeat
 * @param neededSlotsMask all slots required by the scan, including the intermediate
 *        projection, constants, triple term patterns and both ends of each equality link
 */
record TuplePatternSpec(
        Node[] tuple,
        List<Var> projection,
        int intermediateProjectionMask,
        EqualityLink[] equalityLinks,
        int neededSlotsMask) {

    @Override
    public String toString() {
        return "TuplePatternSpec [tuple=" + Arrays.toString(tuple) +
                ", projection=" + projection +
                ", bindingSlots=" + Integer.toBinaryString(intermediateProjectionMask) +
                ", equalityLinks=" + Arrays.toString(equalityLinks) +
                ", neededSlots=" + Integer.toBinaryString(neededSlotsMask) + "]";
    }

    public static TuplePatternSpec create(Node[] tuple, List<Var> projection) {
        // A variable shared with a triple term constrains the match even when
        // it does not appear in the final projection.
        Set<Var> innerVars = null;
        for (Node node : tuple) {
            if (SolverLib.isTripleTermWithVars(node)) {
                if (innerVars == null) {
                    innerVars = new HashSet<>();
                }
                VarUtils.addVar(innerVars, node);
            }
        }

        int bindingSlots = 0;
        int neededSlots = 0;
        EqualityLink[] links = null;
        int numLinks = 0;
        for (int i = 0; i < tuple.length; ++i) {
            Node node = tuple[i];
            if (!node.isVariable()) {
                // Both constants and triple term patterns require a lookup.
                neededSlots |= 1 << i;
                continue;
            }

            // Bind the first occurrence only. Check later occurrences by NodeId.
            int first = 0;
            while (first < i && !node.equals(tuple[first])) {
                ++first;
            }
            if (first < i) {
                if (links == null) {
                    links = new EqualityLink[tuple.length];
                }
                links[numLinks++] = new EqualityLink(i, first);
                neededSlots |= (1 << first) | (1 << i);
            } else if (projection.contains(node) || (innerVars != null && innerVars.contains(node))) {
                bindingSlots |= 1 << i;
            }
        }
        return new TuplePatternSpec(tuple, projection, bindingSlots,
                links == null ? null : Arrays.copyOf(links, numLinks),
                neededSlots | bindingSlots);
    }
}
