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

package org.apache.jena.sparql.algebra.optimize;

import org.junit.jupiter.api.Test;

import org.apache.jena.sparql.expr.Expr;
import org.apache.jena.sparql.expr.ExprList;
import org.apache.jena.sparql.sse.SSE;
import org.apache.jena.sparql.algebra.Transform;

public class TestTransformExprOneOf {

    @Test public void exprOneOf_01() { testExprOne("(in 1 7)", "(= 1 7)"); }

    @Test public void exprOneOf_02() { testExprOne("(in ?x 7 8)", "(|| (= ?x 7) (= ?x 8))"); }

    @Test public void exprOneOf_03() { testExprOne("(in ?v)", "(in ?v)"); }

    @Test public void exprNotOneOf_01() { testExprOne("(notin 1 7)", "(!= 1 7)"); }

    @Test public void exprNotOneOf_02() { testExprOne("(notin ?x 7 8)", "(exprlist (!= ?x 7) (!= ?x 8))"); }

    @Test public void exprNotOneOf_03() { testExprOne("(notin ?v)", "(notin ?v)"); }

    private static void testExprOne(String expr, String expectedExpr) {
        // Check for test-setup syntax errors.
        Expr eIn = SSE.parseExpr(expr);
        ExprList eOut = SSE.parseExprList(expectedExpr);

        Transform oneOfTransform = new TransformExpandOneOf();

        String input = "(filter "+expr+" (table unit))";
        String expected = "(filter "+expectedExpr+" (table unit))";
        TransformTests.testOp(input, oneOfTransform, expected);
    }
}
