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

package org.apache.jena.sparql.engine.main.solver;

import static org.apache.jena.sparql.engine.main.solver.SolverLib.nodeTopLevel;
import static org.apache.jena.sparql.engine.main.solver.SolverLib.sameTermAs;
import static org.apache.jena.sparql.engine.main.solver.SolverLib.tripleHasEmbTripleWithVars;

import java.util.Iterator;
import java.util.Objects;

import org.apache.jena.atlas.iterator.Iter;
import org.apache.jena.graph.Graph;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.Triple;
import org.apache.jena.sparql.core.Substitute;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.ExecutionContext;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.binding.BindingBuilder;
import org.apache.jena.util.iterator.ExtendedIterator;

/** Solve patterns when there may be a triple term with variables. */
public class SolverRX3 {

    /**
     * This constant is not public API. It is exposed only so integration testing can
     * check the value for a release build.
     */
    public static final boolean DATAPATH = true;

    public static Iterator<Binding> rdfStarTriple(Iterator<Binding> chain, Triple tPattern, ExecutionContext execCxt) {
        // Should all work without this trap for plain RDF.
        if ( DATAPATH ) {
            // No variables inside triple terms
            if ( ! tripleHasEmbTripleWithVars(tPattern) )
                // direct to data.
                return matchData(chain, tPattern, execCxt);
        }
        return rdfStarTripleMatch(chain, tPattern, execCxt);
    }

    private static Iterator<Binding> rdfStarTripleMatch(Iterator<Binding> input, Triple tPattern, ExecutionContext execCxt) {
        Graph graph = execCxt.getActiveGraph();
        Iterator<Binding> matches = Iter.flatMap(input, binding->match(graph, binding, tPattern));
        return matches;
    }

    /**
     * General graph access, including triple terms.
     * Given a graph and a binding, return an iterator of matches for a pattern (triple with {@link Var}).
     */
    public static Iterator<Binding> match(Graph graph, Binding input, Triple pattern) {
        Triple tPattern = Substitute.substitute(pattern, input);
        Node s = nodeTopLevel(tPattern.getSubject());
        Node p = nodeTopLevel(tPattern.getPredicate());
        Node o = nodeTopLevel(tPattern.getObject());
        ExtendedIterator<Triple> graphIter = graph.find(s, p, o);
        ExtendedIterator<Binding> matched = graphIter.mapWith(tData->matchTriple(input, tData, tPattern)).filterDrop(Objects::isNull);
        return matched;
    }

    /**
     * Direct.
     * Match the graph with a triple pattern.
     * This is the accessor to the graph.
     * It assumes any triple terms have been dealt with.
     */
    private static Iterator<Binding> matchData(Iterator<Binding> chain, Triple pattern, ExecutionContext execCxt) {
        Graph g = execCxt.getActiveGraph();
        Iterator<Binding> iter = StageMatchTriple.accessTriple(chain, g, pattern, null, execCxt);
        return iter;
    }

    public static Binding matchTriple(Binding input, Triple tData, Triple tPattern) {
        BindingBuilder bb = Binding.builder(input);
        boolean r = bindTriple(bb, tData, tPattern);
        return r ? bb.build() : null;
    }

    /**
     * Match a data term against a pattern node which may be a triple term with variables.
     * Return the extended binding when it matches null for "no match".
     * <p>
     * The pattern node may be a concrete RDF term, a variable, or a triple term
     * with variables, in which case the nested variables are bound by the match.
     */
    public static Binding matchNode(Binding input, Node nData, Node nPattern) {
        BindingBuilder bb = Binding.builder(input);
        boolean r = SolverLib.match(bb, nData, nPattern);
        return r ? bb.build() : null;
    }

    /*package*/ static boolean bindTriple(BindingBuilder bb, Triple tData, Triple tPattern) {
        Node sPattern = tPattern.getSubject();
        Node pPattern = tPattern.getPredicate();
        Node oPattern = tPattern.getObject();

        Node sData = tData.getSubject();
        Node pData = tData.getPredicate();
        Node oData = tData.getObject();

        if ( ! SolverLib.match(bb, sData, sPattern) )
            return false;
        if ( ! SolverLib.match(bb, pData, pPattern) )
            return false;
        if ( ! SolverLib.match(bb, oData, oPattern) )
            return false;
        return true;
    }
}
