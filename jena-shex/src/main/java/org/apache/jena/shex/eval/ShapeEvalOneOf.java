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

import java.util.List;
import java.util.Set;

import org.apache.jena.graph.Node;
import org.apache.jena.shex.eval.ShapeEval.DirectedArc;
import org.apache.jena.shex.expressions.TripleExpression;
import org.apache.jena.shex.expressions.TripleExprOneOf;
import org.apache.jena.shex.sys.ValidationContext;

/*package*/ class ShapeEvalOneOf {

    static boolean matchesOneOf(ValidationContext vCxt, Set<DirectedArc> matchables, Node node, TripleExprOneOf oneOf, Set<Node> extras) {
        //XOR semantics
        //        int matchCount = 0;
        //        for ( TripleExpression tripleExpr : oneOf.expressions() ) {
        //            if ( matches(vCxt, matchables, node, tripleExpr, extras) ) {
        //                matchCount++;
        //                if ( matchCount > 1 )
        //                    break;
        //            }
        //        }
        //        return matchCount == 1;

        //        // Any semantics.
        //        return oneOf.expressions().stream().anyMatch(ex->matches(vCxt, matchables, node, ex, extras));

        // OR semantics
        List<TripleExpression> expressions = oneOf.expressions();
        if ( expressions.size() == 1 ) {
            return ShapeEval.matches(vCxt, matchables, node, expressions.get(0), extras)
                && oneOf.testSemanticActions(vCxt, ShapeEval.triples(matchables));
        }
        for ( TripleExpression tripleExpr : expressions ) {
            ValidationContext vCxtBranch = vCxt.create();
            if ( ShapeEval.matches(vCxtBranch, matchables, node, tripleExpr, extras)
                 && oneOf.testSemanticActions(vCxtBranch, ShapeEval.triples(matchables)) ) {
                return true;
            }
        }
        return false;
    }

}
