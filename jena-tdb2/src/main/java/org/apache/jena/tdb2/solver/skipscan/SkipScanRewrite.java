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

import java.util.List;

import org.apache.jena.sparql.algebra.Op;
import org.apache.jena.sparql.algebra.Transformer;
import org.apache.jena.sparql.algebra.op.OpBGP;
import org.apache.jena.sparql.algebra.op.OpDistinct;
import org.apache.jena.sparql.algebra.op.OpExtend;
import org.apache.jena.sparql.algebra.op.OpFilter;
import org.apache.jena.sparql.algebra.op.OpGroup;
import org.apache.jena.sparql.algebra.op.OpProject;
import org.apache.jena.sparql.algebra.op.OpQuadPattern;
import org.apache.jena.sparql.algebra.optimize.TransformExtendCombine;
import org.apache.jena.sparql.algebra.optimize.TransformFilterPlacement;
import org.apache.jena.sparql.core.BasicPattern;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.join.ImmutableUniqueList;
import org.apache.jena.sparql.expr.Expr;
import org.apache.jena.sparql.expr.ExprAggregator;
import org.apache.jena.sparql.expr.ExprList;
import org.apache.jena.sparql.expr.aggregate.AggAvgDistinct;
import org.apache.jena.sparql.expr.aggregate.AggCountVarDistinct;
import org.apache.jena.sparql.expr.aggregate.AggGroupConcatDistinct;
import org.apache.jena.sparql.expr.aggregate.AggMax;
import org.apache.jena.sparql.expr.aggregate.AggMedianDistinct;
import org.apache.jena.sparql.expr.aggregate.AggMin;
import org.apache.jena.sparql.expr.aggregate.AggModeDistinct;
import org.apache.jena.sparql.expr.aggregate.AggSample;
import org.apache.jena.sparql.expr.aggregate.AggSampleDistinct;
import org.apache.jena.sparql.expr.aggregate.AggSumDistinct;
import org.apache.jena.sparql.expr.aggregate.Aggregator;
import org.apache.jena.sparql.expr.aggregate.AggregatorFactory;
import org.apache.jena.sparql.util.Context;
import org.apache.jena.tdb2.solver.QC2;
import org.apache.jena.tdb2.sys.SystemTDB;

public class SkipScanRewrite {

    /** Returns true iff in the given context
     *  {@link SystemTDB#symSkipScan} is undefined or true
     *  and {@link SystemTDB#symTupleFilter} is undefined. */
    public static boolean canUseSkipScan(Context cxt) {
        boolean isSkipScanEnabled = cxt.isTrueOrUndef(SystemTDB.symSkipScan);
        boolean hasNoTupleFilter = QC2.getFilter(cxt) == null;
        return isSkipScanEnabled && hasNoTupleFilter;
    }

    /**
     * Returns true iff the argument matches the structure below.
     * Question marks indicate optional operator types, asterisks zero or more repetitions.
     *
     * <pre>{@code
     * OpDistinct?
     *   OpProject?
     *     (OpFilter|OpExtend)*  // Filter and extend may be repeated.
     *       OpBGP|OpQuadPattern with a single triple/quad
     * }</pre>
     */
    public static boolean isSkipScanCandidate(Op inputOp) {
        boolean result = false;

        Op op = inputOp;
        if (op instanceof OpDistinct opD) {
            op = opD.getSubOp();
        }

        if (op instanceof OpProject opP) {
            op = opP.getSubOp();
        }

        while (true) {
            if (op instanceof OpFilter opF) { op = opF.getSubOp(); continue; }
            if (op instanceof OpExtend opE) { op = opE.getSubOp(); continue; }
            break;
        }

        BasicPattern bp = null;
        if (op instanceof OpQuadPattern opQuadPattern) {
            bp = opQuadPattern.getBasicPattern();
        } else if (op instanceof OpBGP opBgp) {
            bp = opBgp.getPattern();
        }

        if (bp != null && bp.size() == 1) {
            result = true;
        }
        return result;
    }

    /**
     * Attempt to rewrite an OpDistinct(...) as a skip scan.
     */
    public static Op tryRewriteAsSkipScan(OpDistinct op) {
        if (isSkipScanCandidate(op)) {

            // After quad conversion, a filter on the graph variable can move below
            // the inner of two dependent BINDs. Combining the now adjacent extends
            // then lets us push DISTINCT past both.
            // See TestSkipScanExecutionContext.filterBetweenDependentBindsAfterQuadConversion().
            // isSkipScanCandidate() gates on single triples/quads - so no BGP break up (includeBGPs) needed at this stage.
            Op op1 = Transformer.transform(new TransformFilterPlacement(/*includeBGPs=*/false), op);

            // Combine any adjacent OpExtend's.
            Op op2 = Transformer.transform(new TransformExtendCombine(), op1);

            // Push distinct over filters and extends.
            // Note: Applying filter-placement after distinct-placement
            // can push filters over distinct which would prevent skip-scan application.
            Op op3 = Transformer.transform(new TransformDistinctPlacement(), op2);

            TransformSkipScan xform = new TransformSkipScan();
            Op op4 = Transformer.transform(xform, op3);

            // Only return the transformation result if a skip scan was injected.
            if (xform.getNumAppliedSkipScanTransforms() > 0) {
                return op4;
            }
        }
        return null;
    }

    public static Op tryRewriteAsSkipScan(OpGroup opGroup) {
        // For now, restrict the skip scan rewrite to opGroups without expressions - just variables.
        // For future optimization: If the expressions are deterministically dependent on the group vars, we could
        // actually do a skip scan on the group vars.
        if (opGroup.getGroupVars().getExprs().isEmpty()) {
            // If all aggregators use the same variable then the same index can be used to answer all of them.
            Var aggVar = null;
            for (ExprAggregator exprAgg : opGroup.getAggregators()) {
                Aggregator agg = exprAgg.getAggregator();
                Var contribVar = suitableVarOrNull(agg);
                if (contribVar == null || (aggVar != null && !aggVar.equals(contribVar))) {
                    aggVar = null;
                    break;
                }
                aggVar = contribVar;
            }

            if (aggVar != null) {
                ImmutableUniqueList<Var> newProj = ImmutableUniqueList.<Var>newUniqueListBuilder()
                    .addAll(opGroup.getGroupVars().getVars())
                    .add(aggVar)
                    .build();
                OpDistinct newOp = new OpDistinct(new OpProject(opGroup.getSubOp(), newProj));

                Op patternOp = SkipScanRewrite.tryRewriteAsSkipScan(newOp);
                if (patternOp != null) {
                    // Remove redundant distinct from aggregators - it is ensured by the pattern execution.
                    List<ExprAggregator> newAggs = opGroup.getAggregators().stream()
                            .map(SkipScanRewrite::convertToNonDistinct).toList();
                    patternOp = new OpGroup(patternOp, opGroup.getGroupVars(), newAggs);
                    return patternOp;
                }
            }
        }
        return null;
    }

    /**
     * If the aggregator is suitable for skip-scan execution then return its single
     * value variable, else null.
     *
     * <p>An aggregator is suitable iff its result is invariant under removing duplicate
     * values of a single value expression that is a plain variable. This covers every
     * DISTINCT single-var aggregator (COUNT, SUM, AVG, MEDIAN, MODE, SAMPLE, GROUP_CONCAT)
     * plus the non-distinct MIN, MAX and SAMPLE aggregators (for which DISTINCT is
     * irrelevant).</p>
     */
    private static Var suitableVarOrNull(Aggregator agg) {
        if (!isSkipScanSuitable(agg)) {
            return null;
        }
        return varOrNull(agg);
    }

    private static boolean isSkipScanSuitable(Aggregator agg) {
        return agg instanceof AggCountVarDistinct
            || agg instanceof AggSumDistinct
            || agg instanceof AggAvgDistinct
            || agg instanceof AggMedianDistinct
            || agg instanceof AggModeDistinct
            || agg instanceof AggSampleDistinct
            || agg instanceof AggGroupConcatDistinct
            // Non-distinct MIN/MAX are distinct-invariant.
            || agg instanceof AggMin
            || agg instanceof AggMax
            // Treat plain SAMPLE (without DISTINCT) is effectively distinct-invariant.
            || agg instanceof AggSample;
    }

    private static ExprAggregator convertToNonDistinct(ExprAggregator eAgg) {
        Aggregator newAgg = convertToNonDistinct(eAgg.getAggregator());
        return new ExprAggregator(eAgg.getVar(), newAgg);
    }

    /**
     * Convert a (possibly DISTINCT) skip-scan-suitable aggregator into its non-distinct
     * equivalent. Because the skip-scan input yields each value at most once per group,
     * the non-distinct aggregator computes the same result. MIN/MAX/SAMPLE (already
     * distinct-invariant) are returned unchanged.
     */
    private static Aggregator convertToNonDistinct(Aggregator agg) {
        Expr expr = agg.getExprList().get(0);
        if (agg instanceof AggCountVarDistinct) {
            return AggregatorFactory.createCountExpr(false, expr);
        } else if (agg instanceof AggSumDistinct) {
            return AggregatorFactory.createSum(false, expr);
        } else if (agg instanceof AggAvgDistinct) {
            return AggregatorFactory.createAvg(false, expr);
        } else if (agg instanceof AggMedianDistinct) {
            return AggregatorFactory.createMedian(false, expr);
        } else if (agg instanceof AggModeDistinct) {
            return AggregatorFactory.createMode(false, expr);
        } else if (agg instanceof AggSampleDistinct) {
            return AggregatorFactory.createSample(false, expr);
        } else if (agg instanceof AggGroupConcatDistinct acd) {
            return AggregatorFactory.createGroupConcat(false, expr, acd.getSeparator(), null);
        }
        // AggMin, AggMax, AggSample: already non-distinct and distinct-invariant.
        return agg;
    }

    /** Extract the first argument of the agg's exprList as a Var, or null. */
    private static Var varOrNull(Aggregator agg) {
        ExprList el = agg.getExprList();
        if (el == null || el.size() != 1) {
            return null;
        }
        Expr e = el.get(0);
        return e.isVariable() ? e.asVar() : null;
    }
}

