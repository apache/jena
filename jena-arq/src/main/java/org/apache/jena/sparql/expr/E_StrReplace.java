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

package org.apache.jena.sparql.expr;

import java.util.List;
import java.util.regex.Pattern;

import org.apache.jena.sparql.expr.nodevalue.XSDFuncOp;
import org.apache.jena.sparql.sse.Tags;

public class E_StrReplace extends ExprFunctionN {
    private static final String symbol = Tags.tagReplace;
    private final Pattern pattern;
    private final String flagsStr;

    public E_StrReplace(Expr expr1, Expr expr2, Expr expr3) {
        this(expr1, expr2, expr3, null);
    }

    public E_StrReplace(Expr expr1, Expr expr2, Expr expr3, Expr expr4) {
        super(symbol, expr1, expr2, expr3, expr4);

        Pattern pattern0 = null;
        String flagsStr0 = null;
        if ( isString(expr2) && (expr4 == null || isString(expr4)) ) {
            if ( expr4 != null && expr4.isConstant() && expr4.getConstant().isString() )
                flagsStr0 = expr4.getConstant().getString();
            String patternStr = expr2.getConstant().getString();
            pattern0 = RegexEngine.makePattern("REPLACE", patternStr, flagsStr0);
        }
        pattern = pattern0;
        flagsStr = flagsStr0;
    }

    private static boolean isString(Expr expr) {
        return expr.isConstant() && expr.getConstant().isString();
    }

    @Override
    public NodeValue eval(List<NodeValue> args) {
        if ( pattern != null ) {
            // Constant pattern from constructor.
            if ( args.size() == 3 )
                return XSDFuncOp.strReplace(args.get(0), pattern, args.get(2));
            return XSDFuncOp.strReplace(args.get(0), pattern, args.get(2), flagsStr);
        }

        if ( args.size() == 3 )
            return XSDFuncOp.strReplace(args.get(0), args.get(1), args.get(2));
        return XSDFuncOp.strReplace(args.get(0), args.get(1), args.get(2), args.get(3));
    }

    @Override
    public Expr copy(ExprList newArgs) {
        if ( newArgs.size() == 3 )
            return new E_StrReplace(newArgs.get(0), newArgs.get(1), newArgs.get(2), null);
        return new E_StrReplace(newArgs.get(0), newArgs.get(1), newArgs.get(2), newArgs.get(3));
    }
}
