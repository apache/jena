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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.Iterator;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.apache.jena.graph.Node;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.binding.BindingBase;
import org.apache.jena.sparql.engine.binding.BindingFactory;
import org.apache.jena.sparql.exec.QueryExec;
import org.apache.jena.sparql.expr.aggregate.Accumulator;
import org.apache.jena.sparql.expr.aggregate.AggCountVar;
import org.apache.jena.sparql.sse.SSE;

/** COUNT(?var) */
public class TestAggCountVar {

    private static final Var varX = Var.alloc("x");

    private static final DatasetGraph data = SSE.parseDatasetGraph
            ("(dataset (graph (:s1 :p 1) (:s2 :p 2) (:s3 :p 'abc') (:s1 :q 1) (:s2 :q 1)))");

    /** A binding of ?x where getting the value is an error. */
    private static class BindingNoGet extends BindingBase {
        BindingNoGet() { super(null); }
        @Override protected Iterator<Var> vars1() { return List.of(varX).iterator(); }
        @Override protected int size1() { return 1; }
        @Override protected boolean isEmpty1() { return false; }
        @Override protected boolean contains1(Var var) { return varX.equals(var); }
        @Override protected Node get1(Var var) { return fail("Value of variable fetched"); }
        @Override public Binding detach() { return this; }
        @Override protected Binding detachWithNewParent(Binding newParent) { throw new UnsupportedOperationException(); }
    }

    private static void test(String queryString, int expected) {
        Node result = QueryExec.dataset(data).query("PREFIX : <http://example/> "+queryString).build()
                .select().next().get(Var.alloc("c"));
        assertEquals(NodeValue.makeInteger(expected).asNode(), result);
    }

    @Test public void count_var_does_not_get_value() {
        Accumulator acc = new AggCountVar(new ExprVar(varX)).createAccumulator();
        acc.accumulate(new BindingNoGet(), null);
        acc.accumulate(BindingFactory.empty(), null);
        acc.accumulate(new BindingNoGet(), null);
        assertEquals(NodeValue.makeInteger(2), acc.getValue());
    }

    @Test public void count_var_all_bound()     { test("SELECT (COUNT(?s) AS ?c) { ?s :p ?o }", 3); }

    @Test public void count_var_some_unbound()  { test("SELECT (COUNT(?q) AS ?c) { ?s :p ?o OPTIONAL { ?s :q ?q } }", 2); }

    @Test public void count_var_never_bound()   { test("SELECT (COUNT(?none) AS ?c) { ?s :p ?o }", 0); }

    @Test public void count_var_no_rows()       { test("SELECT (COUNT(?s) AS ?c) { ?s :none ?o }", 0); }

    @Test public void count_var_undef()         { test("SELECT (COUNT(?v) AS ?c) { VALUES ?v { 1 UNDEF 1 } }", 2); }

    // An expression, not a variable. Errors are not counted.
    @Test public void count_expr_errors()       { test("SELECT (COUNT(?o+1) AS ?c) { ?s :p ?o }", 2); }
}
