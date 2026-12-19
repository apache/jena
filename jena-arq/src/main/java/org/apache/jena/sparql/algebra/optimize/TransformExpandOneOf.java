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

import org.apache.jena.sparql.ARQInternalErrorException;
import org.apache.jena.sparql.algebra.Op;
import org.apache.jena.sparql.algebra.TransformCopy;
import org.apache.jena.sparql.algebra.op.OpFilter;
import org.apache.jena.sparql.algebra.op.OpLeftJoin;
import org.apache.jena.sparql.expr.*;

public class TransformExpandOneOf extends TransformCopy
{
    public TransformExpandOneOf() {}

    // Expressions to expand can be in two places: OpFilter and the expr of OpLeftJoin.

    @Override
    public Op transform(OpFilter opFilter, Op subOp) {
        ExprList exprList = opFilter.getExprs();
        ExprList exprList2 = process(exprList);
        if ( exprList2 == null )
            return super.transform(opFilter, subOp);
        Op opFilter2 = OpFilter.filterBy(exprList2, subOp);
        return opFilter2;
    }

    @Override
    public Op transform(OpLeftJoin opLeftJoin, Op opLeft, Op opRight) {
        ExprList exprList = opLeftJoin.getExprs();
        if ( exprList == null )
            return opLeftJoin;
        ExprList exprList2 = process(exprList);
        if ( exprList2 == null )
            return super.transform(opLeftJoin, opLeft, opRight);
        return OpLeftJoin.create(opLeft, opRight, exprList2);
    }

    private static ExprList process(ExprList exprList) {
        if ( !interesting(exprList) )
            return null;
        return expand(exprList);
    }

    /** Pre-scan to see if there is anything to consider */
    private static boolean interesting(ExprList exprList) {
        return exprList.getList().stream().anyMatch((e) -> processable(e));
    }

    /** Check whether the expression is to be processed here */
    private static boolean processable(Expr e) {
        if ( e instanceof E_OneOfBase oneOfBase ) {
            // Don't replace "expr IN ()" or "expr NOT IN ()" -- expr still needs evaluating for errors.
            if ( oneOfBase.getRHS().isEmpty() )
                return false;
            if ( oneOfBase.getRHS().size() < REWRITE_LIMIT )
                return true;
        }
        return false;
    }

    /*package*/ static int REWRITE_LIMIT = 250;

    private static ExprList expand(ExprList exprList) {
        ExprList exprList2 = new ExprList() ;

        for ( Expr e : exprList ) {

            if ( !processable(e) ) {
                // Includes a test for "IN ()" which is not to be processed.
                exprList2.add(e);
                continue;
            }

            if ( e instanceof E_OneOf exprOneOf ) {
                // ?x IN (a,b) ===> (?x == a) || (?x == b)
                Expr x = exprOneOf.getLHS();
                Expr disjunction = null;
                for ( Expr sub : exprOneOf.getRHS() ) {
                    Expr e2 = new E_Equals(x, sub);
                    if ( disjunction == null )
                        disjunction = e2;
                    else
                        disjunction = new E_LogicalOr(disjunction, e2);
                }

                if ( disjunction == null )
                    throw new ARQInternalErrorException() ;
                exprList2.add(disjunction);
                continue;
            }
            if ( e instanceof E_NotOneOf exprNotOneOf) {
                // ?x NOT IN (a,b) ===> (?x != a) && (?x != b)
                Expr x = exprNotOneOf.getLHS() ;
                for ( Expr sub : exprNotOneOf.getRHS() )
                    exprList2.add(new E_NotEquals(x, sub)) ;
                continue ;
            }
            throw new ARQInternalErrorException() ;
        }

        return exprList2 ;
    }
}
