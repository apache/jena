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

import org.apache.jena.graph.Node;
import org.apache.jena.tdb2.store.NodeId;

/**
 * A specification for an index lookup with restrictions that matches must satisfy.
 * All indices in index space.
 *
 * @param numNeededSlots   The number of slots needed from the index.
 * @param nodeTuple        Needed nodes of the original tuple in index space
 * @param tuple            nodeTuple mapped to NodeIds
 * @param prefixMatchTuple Zero-or-more concrete NodeIds followed by NodeId.ANY. Total length is numNeededSlots.
 *                         Used for the actual index lookup.
 * @param projection       Variables to project from the slots.
 * @param residualValueConditions Index lookup results must be checked for whether their slots hold the specific values.
 * @param equalityLinks    Constraints on index lookup results for when two slots must hold the same value.
 * @param tripleTermConditions
 */
record IndexMap(
    int numNeededSlots,
    // Tuple and nodeTuple rearranged to index space
    Node[]   nodeTuple,
    NodeId[] tuple,
    NodeId[] prefixMatchTuple,
    VarMap[] projection,
    // Conditions
    ConcreteValueCondition[] residualValueConditions,
    EqualityLink[] equalityLinks,
    TripleTermCondition[] tripleTermConditions)
{
    @Override
    public String toString() {
        return "IndexMap [numNeededSlots=" + numNeededSlots +
                ", nodeTuple=" + Arrays.toString(nodeTuple) +
                ", tuple=" + Arrays.toString(tuple) +
                ", prefixMatchTuple=" + Arrays.toString(prefixMatchTuple) +
                ", projection=" + Arrays.toString(projection) +
                ", residualValueConditions=" + Arrays.toString(residualValueConditions) +
                ", equalityLinks=" + Arrays.toString(equalityLinks) +
                ", tripleTermConditions=" + Arrays.toString(tripleTermConditions) + "]";
    }
}
