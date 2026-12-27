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

package org.apache.jena.sparql.syntax;

import java.util.List;

import org.apache.jena.query.Query;
import org.apache.jena.query.SortCondition;
import org.apache.jena.sparql.algebra.walker.ExprVisitorFunction;
import org.apache.jena.sparql.algebra.walker.WalkerVisitor;
import org.apache.jena.sparql.core.VarExprList;
import org.apache.jena.sparql.expr.*;
import org.apache.jena.sparql.expr.aggregate.Aggregator;

/**
 * Walk a SPARQL syntax {@link Element} tree and the {@link Expr}s it contains,
 * crossing back and forth between the two: an Element can contain expressions
 * (FILTER, BIND, LET, UNFOLD) and an expression can contain Elements
 * (EXISTS, NOT EXISTS).
 * <p>
 * This is the syntax counterpart of {@link WalkerVisitor}, which walks algebra
 * ({@code Op}) and expressions.
 * <p>
 * A walk can start from a whole {@link Query}, from an {@link Element}, or from an
 * {@link Expr}.
 * <p>
 * Unlike {@link ElementWalker}, this walker goes into every nested pattern:
 * the EXISTS/NOT EXISTS of a filter expression, the pattern of a standalone
 * {@link ElementExists}/{@link ElementNotExists}, and subqueries (both the
 * query pattern and the expressions of the solution modifiers).
 * <p>
 * Bottom-up walk: sub-elements and expressions are visited before the visitor
 * is applied to the enclosing element. {@code before} and {@code after} are
 * applied on entry to and exit from each element {@code visit} method, so they
 * bracket the walk of that element's subtree. They are element visitors; they
 * are not applied around expressions.
 * <p>
 * The walk follows the tree, not object identity. An expression that is shared
 * between two places in a query - an aggregate used in both HAVING and SELECT,
 * for example - is visited once for each place it occurs.
 * <p>
 * {@code eltDepth} and {@code exprDepth} track how deep the walk currently is
 * in each of the two trees; all recursion goes through {@code walk}, so they are
 * accurate for nested expressions as well. There is no way to set the matching
 * limits, so they are inert, as in {@link WalkerVisitor}.
 * <p>
 * Any visitor may be null. The tree is still walked, so that (for
 * example) an element visitor alone still reaches the Elements inside EXISTS
 * expressions.
 *
 * @see ElementWalker
 * @see WalkerVisitor
 */
public class ElementExpressionWalker implements ElementVisitor, ExprVisitorFunction {

    /**
     * Walk the whole of a {@link Query}, applying an {@link ElementVisitor} to every
     * {@link Element}.
     */
    public static void walk(Query query, ElementVisitor eltVisitor) {
        walk(query, eltVisitor, null, null, null);
    }

    /**
     * Walk the whole of a {@link Query}, visiting every {@link Element} and every
     * {@link Expr}.
     */
    public static void walk(Query query, ElementVisitor eltVisitor, ExprVisitor exprVisitor) {
        walk(query, eltVisitor, exprVisitor, null, null);
    }

    /**
     * Walk the whole of a {@link Query}, visiting every {@link Element} and every
     * {@link Expr}: the query pattern and the expressions of the solution modifiers.
     *
     * @see #walk(Query)
     */
    public static void walk(Query query, ElementVisitor eltVisitor, ExprVisitor exprVisitor,
                            ElementVisitor before, ElementVisitor after) {
        if ( query == null )
            return;
        new ElementExpressionWalker(eltVisitor, exprVisitor, before, after).walk(query);
    }

    /** Walk an {@link Element} tree, applying an {@link ElementVisitor} to every Element. */
    public static void walk(Element element, ElementVisitor eltVisitor) {
        walk(element, eltVisitor, null, null, null);
    }

    /** Walk an {@link Element} tree, visiting every Element and every {@link Expr}. */
    public static void walk(Element element, ElementVisitor eltVisitor, ExprVisitor exprVisitor) {
        walk(element, eltVisitor, exprVisitor, null, null);
    }

    /** Walk an {@link Element} tree, visiting every Element and every {@link Expr}. */
    public static void walk(Element element, ElementVisitor eltVisitor, ExprVisitor exprVisitor,
                            ElementVisitor before, ElementVisitor after) {
        if ( element == null )
            return;
        new ElementExpressionWalker(eltVisitor, exprVisitor, before, after).walk(element);
    }

    /**
     * Walk an {@link Expr}, visiting every Expr and every {@link Element} of an
     * EXISTS/NOT EXISTS within it.
     */
    public static void walkExpr(Expr expr, ElementVisitor eltVisitor, ExprVisitor exprVisitor) {
        walkExpr(expr, eltVisitor, exprVisitor, null, null);
    }

    /**
     * Walk an {@link Expr}, visiting every Expr and every {@link Element} of an
     * EXISTS/NOT EXISTS within it.
     */
    public static void walkExpr(Expr expr, ElementVisitor eltVisitor, ExprVisitor exprVisitor,
                                ElementVisitor before, ElementVisitor after) {
        if ( expr == null )
            return;
        new ElementExpressionWalker(eltVisitor, exprVisitor, before, after).walk(expr);
    }

    protected final ElementVisitor eltVisitor;
    protected final ExprVisitor   exprVisitor;

    protected int                 eltDepthLimit  = Integer.MAX_VALUE;
    protected int                 exprDepthLimit = Integer.MAX_VALUE;

    protected int                 eltDepth       = 0;
    protected int                 exprDepth      = 0;

    private final ElementVisitor  beforeVisitor;
    private final ElementVisitor  afterVisitor;

    /**
     * A walker over an Element tree and the expressions within it.
     *
     * @param eltVisitor   applied to each {@link Element}; may be null
     * @param exprVisitor  applied to each {@link Expr}; may be null
     * @param before       applied on entry to each element visit; may be null
     * @param after        applied on exit from each element visit; may be null
     */
    private ElementExpressionWalker(ElementVisitor eltVisitor, ExprVisitor exprVisitor,
                                    ElementVisitor before, ElementVisitor after) {
        this.eltVisitor = eltVisitor;
        this.exprVisitor = exprVisitor;
        if ( eltDepthLimit < 0 )
            eltDepthLimit = Integer.MAX_VALUE;
        if ( exprDepthLimit < 0 )
            exprDepthLimit = Integer.MAX_VALUE;
        eltDepth = 0;
        exprDepth = 0;
        this.beforeVisitor = before;
        this.afterVisitor = after;
    }

    protected final void before(Element el) {
        if ( beforeVisitor != null )
            el.visit(beforeVisitor);
    }

    protected final void after(Element el) {
        if ( afterVisitor != null )
            el.visit(afterVisitor);
    }

    /** Apply the element visitor to one element - no walking. */
    protected final void visitElt(Element el) {
        if ( eltVisitor != null )
            el.visit(eltVisitor);
    }

    /** Apply the expression visitor to one expression - no walking. */
    protected final void visitExpr(Expr expr) {
        if ( exprVisitor != null )
            expr.visit(exprVisitor);
    }

    // ---- Walk entry points. Nulls are tolerated throughout.

    public void walk(Element el) {
        if ( el == null )
            return;
        if ( eltDepth == eltDepthLimit )
            // No deeper.
            return;
        eltDepth++;
        try { el.visit(this); }
        finally { eltDepth--; }
    }

    public void walk(Expr expr) {
        if ( expr == null )
            return;
        if ( exprDepth == exprDepthLimit )
            return;
        exprDepth++;
        try { expr.visit(this); }
        finally { exprDepth--; }
    }

    /**
     * Walk the whole of a query: the query pattern, then the expressions of the
     * solution modifiers (GROUP BY, HAVING, ORDER BY and the SELECT expressions).
     * <p>
     * A CONSTRUCT template, a DESCRIBE list and a top-level VALUES block are made of
     * {@code Node}s and {@code Binding}s, not Elements or expressions, so there is
     * nothing in them for this walk to reach.
     * <p>
     * The aggregators of the query are not walked separately. The
     * {@link ExprAggregator} for an aggregate is the expression that occurs in the
     * SELECT, HAVING or ORDER BY clause using it, so it is reached from there.
     */
    public void walk(Query query) {
        if ( query == null )
            return;
        walk(query.getQueryPattern());
        walk(query.getGroupBy());
        walkExprs(query.getHavingExprs());
        walkSortConditions(query.getOrderBy());
        walk(query.getProject());
    }

    public void walk(ExprList exprList) {
        if ( exprList == null )
            return;
        exprList.forEach(e -> walk(e));
    }

    public void walk(VarExprList varExprList) {
        if ( varExprList == null )
            return;
        // Expression e may be null. this is handled by walk(e)
        varExprList.forEachVarExpr((v, e) -> walk(e));
    }

    protected void walkExprs(List<Expr> exprs) {
        if ( exprs == null )
            return;
        exprs.forEach(e -> walk(e));
    }

    protected void walkSortConditions(List<SortCondition> conditions) {
        if ( conditions == null )
            return;
        conditions.forEach(sc -> walk(sc.getExpression()));
    }

    // ---- Elements

    @Override
    public void visit(ElementTriplesBlock el) {
        before(el);
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementPathBlock el) {
        before(el);
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementData el) {
        before(el);
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementFilter el) {
        before(el);
        walk(el.getExpr());
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementAssign el) {
        before(el);
        walk(el.getExpr());
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementBind el) {
        before(el);
        walk(el.getExpr());
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementUnfold el) {
        before(el);
        walk(el.getExpr());
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementGroup el) {
        before(el);
        for ( Element e : el.getElements() )
            walk(e);
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementUnion el) {
        before(el);
        for ( Element e : el.getElements() )
            walk(e);
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementOptional el) {
        before(el);
        walk(el.getOptionalElement());
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementLateral el) {
        before(el);
        walk(el.getLateralElement());
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementSemiJoin el) {
        before(el);
        walk(el.getSubElement());
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementAntiJoin el) {
        before(el);
        walk(el.getSubElement());
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementMinus el) {
        before(el);
        walk(el.getMinusElement());
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementDataset el) {
        before(el);
        walk(el.getElement());
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementNamedGraph el) {
        before(el);
        walk(el.getElement());
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementService el) {
        before(el);
        walk(el.getElement());
        visitElt(el);
        after(el);
    }

    // EXISTS and NOT EXISTS as syntax elements (the ARQ extension).
    // They also occur inside FILTER expressions - see visit(ExprFunctionOp).

    @Override
    public void visit(ElementExists el) {
        before(el);
        walk(el.getElement());
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementNotExists el) {
        before(el);
        walk(el.getElement());
        visitElt(el);
        after(el);
    }

    @Override
    public void visit(ElementSubQuery el) {
        before(el);
        walk(el.getQuery());
        visitElt(el);
        after(el);
    }

    // ---- Expressions
    // ExprVisitorFunction maps visit(ExprFunction0 .. ExprFunctionN) to visitExprFunction.

    @Override
    public void visitExprFunction(ExprFunction func) {
        for ( int i = 1 ; i <= func.numArgs() ; i++ )
            walk(func.getArg(i));
        visitExpr(func);
    }

    /**
     * EXISTS / NOT EXISTS in an expression. This is the crossing point from
     * expressions back into the Element tree.
     * <p>
     * {@link ExprFunctionOp#getElement} will build the Element from the algebra if
     * the expression was created from an {@code Op} rather than from syntax.
     */
    @Override
    public void visit(ExprFunctionOp funcOp) {
        walk(funcOp.getElement());
        visitExpr(funcOp);
    }

    @Override
    public void visit(ExprAggregator eAgg) {
        // The aggregated expressions can themselves contain EXISTS, e.g.
        //   SUM(IF(EXISTS{?s ?p ?o}, 1, 0))
        Aggregator agg = eAgg.getAggregator();
        if ( agg != null )
            walk(agg.getExprList());
        visitExpr(eAgg);
    }

    @Override
    public void visit(ExprTripleTerm tripleTerm) {
        visitExpr(tripleTerm);
    }

    @Override
    public void visit(NodeValue nv) {
        visitExpr(nv);
    }

    @Override
    public void visit(ExprVar exprVar) {
        visitExpr(exprVar);
    }

    @Override
    public void visit(ExprNone exprNone) {
        visitExpr(exprNone);
    }
}
