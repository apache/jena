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

package org.apache.jena.sparql.algebra;

import java.util.ArrayDeque ;
import java.util.Collection ;
import java.util.Deque ;

import org.apache.jena.graph.Node ;
import org.apache.jena.sparql.ARQConstants ;
import org.apache.jena.sparql.algebra.op.* ;
import org.apache.jena.sparql.core.Quad ;
import org.apache.jena.sparql.core.Var ;
import org.apache.jena.sparql.core.VarAlloc ;
import org.apache.jena.sparql.core.VarExprList ;
import org.apache.jena.sparql.expr.Expr ;
import org.apache.jena.sparql.expr.ExprFunction ;
import org.apache.jena.sparql.expr.ExprFunctionOp ;
import org.apache.jena.sparql.expr.ExprList ;

/**
 * Helper class for converting an algebra expression into a quad form
 * */
public class AlgebraQuad
{
    // Transform to a quad form:
    //   + BGPs go to quad patterns
    //   + Drop (previous) OpGraph
    //   + Paths (complex - simple ones are flatten elsewhere) go to (graph (path ...)) [later: quad paths]

    // Done as a before/after pair to run the stack of graph nodes for rewrite.
    // Need to be careful of use of a variable in GRAPH ?g { .. } and then use ?g inside the pattern.

    private AlgebraQuad() { }

    public static Op quadize(Op op)
    {
        final Deque<QuadSlot> stack = new ArrayDeque<>() ;
        QuadSlot qSlot = new QuadSlot(Quad.defaultGraphNodeGenerated, Quad.defaultGraphNodeGenerated) ;
        stack.push(qSlot) ;             // Starting condition

        OpVisitor before = new Pusher(stack) ;
        OpVisitor after = new Popper(stack) ;

        TransformQuadGraph qg = new TransformQuadGraph(stack, before, after) ;
        return Transformer.transformSkipService(qg, null, op, before, after) ;
    }

    public static Op quadizeBlock(Op op)
    {
        final Deque<QuadSlot> stack = new ArrayDeque<>() ;
        QuadSlot qSlot = new QuadSlot(Quad.defaultGraphNodeGenerated, Quad.defaultGraphNodeGenerated) ;
        stack.push(qSlot) ;             // Starting condition

        OpVisitor before = new Pusher(stack) ;
        OpVisitor after = new Popper(stack) ;

        TransformQuadBlockGraph qg = new TransformQuadBlockGraph(stack, before, after) ;
        return Transformer.transformSkipService(qg, null, op, before, after) ;
    }

    /** This is the record of the transformation.
     *  The rewriteGraphName is the node to put in the graph slot of the quad,
     *  or {@code null} when the enclosing {@link OpGraph} must be preserved as-is.
     *  The actualGraphName is the node used in SPARQL.
     *  If they are the same (by ==), the quadrewrite is OK as is.
     *  If they are different (and that means they are variables)
     *  an assign is done after the execution of the graph pattern block.
     */
    static class QuadSlot
    {
        // No longer needed (rewriting done elsewhere).
        // Remove and use a stack of Nodes.
        final Node actualGraphName ;
        final Node rewriteGraphName ;
        QuadSlot(Node actualGraphName, Node rewriteGraphName)
        {
            this.actualGraphName = actualGraphName ;
            this.rewriteGraphName = rewriteGraphName ;
        }
        @Override public String toString() { return "actualGraphName="+actualGraphName+" rewriteGraphName="+rewriteGraphName ; }
    }

    /**
     * Determine whether an {@link OpGraph} can be eliminated by pushing {@code graphNode}
     * into active-graph patterns inside {@code subOp}.
     */
    private static boolean canQuadizeGraph(Node graphNode, Op subOp) {
        if ( subOp == null )
            return false;
        return isSafeToPushGraph(graphNode, subOp) && isActiveGraphBound(subOp);
    }

    private static boolean isSafeToPushGraph(Node graphNode, Op op) {
        if ( op == null )
            return true;
        if ( op instanceof OpGraph || op instanceof OpService )
            // Nested GRAPH establishes its own scope; SERVICE is skipped by quad transformation.
            return true;
        if ( op instanceof OpModifier || op instanceof OpGroup )
            return false;
        if ( op instanceof OpMinus opMinus ) {
            if ( Var.isVar(graphNode) )
                return false;
            return isSafeToPushGraph(graphNode, opMinus.getLeft())
                && isSafeToPushGraph(graphNode, opMinus.getRight());
        }
        if ( op instanceof OpFilter opFilter ) {
            return isSafeToPushGraph(graphNode, opFilter.getSubOp())
                && isSafeExprList(graphNode, opFilter.getExprs());
        }
        if ( op instanceof OpLeftJoin opLeftJoin ) {
            return isSafeToPushGraph(graphNode, opLeftJoin.getLeft())
                && isSafeToPushGraph(graphNode, opLeftJoin.getRight())
                && isSafeExprList(graphNode, opLeftJoin.getExprs());
        }
        if ( op instanceof OpExtendAssign opEA ) {
            return isSafeToPushGraph(graphNode, opEA.getSubOp())
                && isSafeVarExprList(graphNode, opEA.getVarExprList());
        }
        if ( op instanceof OpUnfold opUnfold ) {
            return isSafeToPushGraph(graphNode, opUnfold.getSubOp())
                && isSafeExpr(graphNode, opUnfold.getExpr());
        }
        if ( op instanceof OpProcedure opProc ) {
            return isSafeToPushGraph(graphNode, opProc.getSubOp())
                && isSafeExprList(graphNode, opProc.getArgs());
        }
        if ( op instanceof Op1 op1 )
            return isSafeToPushGraph(graphNode, op1.getSubOp());
        if ( op instanceof Op2 op2 )
            return isSafeToPushGraph(graphNode, op2.getLeft())
                && isSafeToPushGraph(graphNode, op2.getRight());
        if ( op instanceof OpN opN ) {
            for ( Op sub : opN.getElements() ) {
                if ( ! isSafeToPushGraph(graphNode, sub) )
                    return false;
            }
            return true;
        }
        if ( op instanceof OpExt opExt ) {
            Op eff = opExt.effectiveOp();
            return eff != null && isSafeToPushGraph(graphNode, eff);
        }
        return true;
    }

    private static boolean isSafeExprList(Node graphNode, ExprList exprs) {
        if ( exprs == null )
            return true;
        for ( Expr e : exprs ) {
            if ( ! isSafeExpr(graphNode, e) )
                return false;
        }
        return true;
    }

    private static boolean isSafeVarExprList(Node graphNode, VarExprList varExprs) {
        if ( varExprs == null )
            return true;
        for ( Expr e : varExprs.getExprs().values() ) {
            if ( ! isSafeExpr(graphNode, e) )
                return false;
        }
        return true;
    }

    private static boolean isSafeExpr(Node graphNode, Expr expr) {
        if ( expr == null )
            return true;
        if ( expr instanceof ExprFunctionOp funcOp )
            return isSafeToPushGraph(graphNode, funcOp.getGraphPattern());
        if ( expr instanceof ExprFunction func ) {
            for ( int i = 1 ; i <= func.numArgs() ; i++ ) {
                if ( ! isSafeExpr(graphNode, func.getArg(i)) )
                    return false;
            }
        }
        return true;
    }

    /**
     * Check whether every solution of {@code op} must match at least one pattern against
     * the current active graph (so a graph variable is guaranteed to be bound and a
     * non-existent concrete graph yields no solutions).
     */
    private static boolean isActiveGraphBound(Op op) {
        if ( op == null )
            return false;
        if ( op instanceof OpBGP opBGP )
            return ! opBGP.getPattern().isEmpty();
        if ( op instanceof OpTriple || op instanceof OpPath || op instanceof OpPropFunc || op instanceof OpService || op instanceof OpNull )
            return true;
        if ( op instanceof OpTable || op instanceof OpGraph || op instanceof OpModifier || op instanceof OpGroup )
            return false;
        if ( op instanceof OpQuad || op instanceof OpQuadPattern || op instanceof OpQuadBlock || op instanceof OpDatasetNames )
            return false;
        if ( op instanceof OpJoin opJoin )
            return isActiveGraphBound(opJoin.getLeft()) || isActiveGraphBound(opJoin.getRight());
        if ( op instanceof OpSequence opSeq ) {
            for ( Op sub : opSeq.getElements() ) {
                if ( isActiveGraphBound(sub) )
                    return true;
            }
            return false;
        }
        if ( op instanceof OpUnion opUnion )
            return isActiveGraphBound(opUnion.getLeft()) && isActiveGraphBound(opUnion.getRight());
        if ( op instanceof OpDisjunction opDisj ) {
            if ( opDisj.getElements().isEmpty() )
                return false;
            for ( Op sub : opDisj.getElements() ) {
                if ( ! isActiveGraphBound(sub) )
                    return false;
            }
            return true;
        }
        if ( op instanceof Op2 op2 )
            return isActiveGraphBound(op2.getLeft());
        if ( op instanceof OpLabel opLabel )
            return opLabel.hasSubOp() && isActiveGraphBound(opLabel.getSubOp());
        if ( op instanceof Op1 op1 )
            return isActiveGraphBound(op1.getSubOp());
        if ( op instanceof OpExt opExt ) {
            Op eff = opExt.effectiveOp();
            return eff != null && isActiveGraphBound(eff);
        }
        return false;
    }

    private static class Pusher extends OpVisitorBase
    {
        Deque<QuadSlot> stack ;
        VarAlloc varAlloc = new VarAlloc(ARQConstants.allocVarQuad) ;
        Pusher(Deque<QuadSlot> stack) { this.stack = stack ; }
        @Override
        public void visit(OpGraph opGraph)
        {
            // Name in SPARQL
            Node gn = opGraph.getNode() ;
            if ( ! canQuadizeGraph(gn, opGraph.getSubOp()) ) {
                stack.push(new QuadSlot(gn, null)) ;
                return ;
            }
            // Name in rewrite
            Node gnQuad = gn ;

            if ( Var.isVar(gn) )
            {
                Collection<Var> vars = OpVars.mentionedVars(opGraph.getSubOp()) ;
                if ( vars.contains(gn) )
                    gnQuad = varAlloc.allocVar() ;
            }
            //System.out.println("Pusher: "+gn) ;
            stack.push(new QuadSlot(gn, gnQuad)) ;
        }
    }

    private static class Popper extends OpVisitorBase
    {
        Deque<QuadSlot> stack ;
        Popper(Deque<QuadSlot> stack) { this.stack = stack ; }
        @Override
        public void visit(OpGraph opGraph)
        {
            // The final work is done in the main vistor,
            // which is called after the subnode has been
            // rewritten.
            QuadSlot qs = stack.pop() ;
            //System.out.println("Popper: "+qs.rewriteGraphName) ;
        }
    }
}
