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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

import org.apache.jena.atlas.iterator.Iter;
import org.apache.jena.atlas.lib.tuple.Tuple;
import org.apache.jena.atlas.lib.tuple.TupleFactory;
import org.apache.jena.atlas.lib.tuple.TupleMap;
import org.apache.jena.dboe.base.record.Record;
import org.apache.jena.dboe.base.record.RecordFactory;
import org.apache.jena.dboe.index.RangeIndex;
import org.apache.jena.dboe.trans.bplustree.BPlusTree;
import org.apache.jena.graph.Node;
import org.apache.jena.query.QueryCancelledException;
import org.apache.jena.sparql.algebra.Op;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.ExecutionContext;
import org.apache.jena.sparql.engine.QueryIterator;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.binding.BindingBuilder;
import org.apache.jena.sparql.engine.binding.BindingProject;
import org.apache.jena.sparql.engine.iterator.QueryIter;
import org.apache.jena.sparql.engine.iterator.QueryIterCommonParent;
import org.apache.jena.sparql.engine.iterator.QueryIterDistinct;
import org.apache.jena.sparql.engine.iterator.QueryIterNullIterator;
import org.apache.jena.sparql.engine.iterator.QueryIterPlainWrapper;
import org.apache.jena.sparql.engine.main.OpExecutor;
import org.apache.jena.sparql.engine.main.solver.SolverLib;
import org.apache.jena.sparql.util.Context;
import org.apache.jena.sparql.util.Symbol;
import org.apache.jena.tdb2.solver.BindingNodeId;
import org.apache.jena.tdb2.solver.BindingTDB;
import org.apache.jena.tdb2.solver.SolverLibTDB;
import org.apache.jena.tdb2.store.DatasetGraphTDB;
import org.apache.jena.tdb2.store.GraphTDB;
import org.apache.jena.tdb2.store.NodeId;
import org.apache.jena.tdb2.store.NodeIdFactory;
import org.apache.jena.tdb2.store.nodetable.NodeTable;
import org.apache.jena.tdb2.store.nodetupletable.NodeTupleTable;
import org.apache.jena.tdb2.store.tupletable.TupleIndex;
import org.apache.jena.tdb2.store.tupletable.TupleIndexRecord;
import org.apache.jena.tdb2.store.tupletable.TupleTable;
import org.apache.jena.tdb2.sys.SystemTDB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class OpExecutorTDB2SkipScan {
    private static final Logger logger = LoggerFactory.getLogger(OpExecutorTDB2SkipScan.class);

    // The following symbols should only be used for debugging.

    /** Symbol for tracking how often an OpExtSkipScan was executed using the specialized machinery. */
    public static final Symbol symSkipScanOkCounter = SystemTDB.allocSymbol("skipScanOkCounter");

    /** Symbol for tracking how often an OpExtSkipScan was executed by failing over to the conventional machinery. */
    public static final Symbol symSkipScanFailoverCounter = SystemTDB.allocSymbol("skipScanFailoverCounter");

    public static LongAdder getSkipScanOkCounter(Context cxt) {
        return cxt.get(symSkipScanOkCounter);
    }

    public static LongAdder getSkipScanFailoverCounter(Context cxt) {
        return cxt.get(symSkipScanFailoverCounter);
    }

    public static QueryIterator exec(PatternQuery patternQuery, QueryIterator input, ExecutionContext execCxt, OpExecutor opExecutor) {
        // Set up a cache that maps the cacheKey(queryPattern) to the best index.
        // See PatternQuery.toCacheKey()
        Map<PatternQuery, SkipScanCandidate> indexCache = new ConcurrentHashMap<>();

        // Get debug counters (may be null)
        LongAdder skipScanOkCounter = getSkipScanOkCounter(execCxt.getContext());
        LongAdder skipScanFailoverCounter = getSkipScanFailoverCounter(execCxt.getContext());

        QueryIterator qIter = QueryIter.flatMap(input, binding -> {
            return exec(patternQuery, binding, execCxt, opExecutor, indexCache, skipScanOkCounter, skipScanFailoverCounter);
        }, execCxt);
        return qIter;
    }

    private static QueryIterator exec(PatternQuery patternQuery, Binding binding, ExecutionContext execCxt, OpExecutor opExecutor,
            Map<PatternQuery, SkipScanCandidate> indexCache, LongAdder skipScanOkCounter, LongAdder skipScanFailoverCounter) {

        QueryIterator result = null;
        NodeTupleTable table = resolveTable(patternQuery.tuple().length, execCxt);

        if (table != null) {
            // Like SolverRX, substitute inline values as read from the node table.
            // Keep the original binding as the parent of the result.
            Binding input = binding;
            if (!binding.isEmpty() && hasTripleTermWithVars(patternQuery.tuple())) {
                input = SolverLibTDB.asTDBBinding(binding, table.getNodeTable());
            }
            PatternQuery subst = PatternQuery.substitute(patternQuery, input);
            TuplePatternSpec lookup = TuplePatternSpec.create(subst.tuple(), subst.project());
            PatternQuery cacheKey = PatternQuery.toCacheKey(subst);
            SkipScanCandidate bestCandidate = indexCache.computeIfAbsent(cacheKey, cq -> {
                SkipScanCandidate best = findBestCandidate(table, lookup);
                return best;
            });

            if (bestCandidate != null) {
                if (logger.isDebugEnabled()) {
                    logger.debug("Best matching index: " + (bestCandidate == null ? null : bestCandidate.index()));
                }

                result = execCandidate(table, subst.distinct(), lookup, bestCandidate, execCxt);
                result = new QueryIterCommonParent(result, binding, execCxt);
            }
        }

        if (result != null) {
            if (skipScanOkCounter != null) {
                skipScanOkCounter.increment();
            }
        } else {
            // Fail-over in case that no suitable index was found.
            // Should never be needed with default TDB2 configurations.
            if (skipScanFailoverCounter != null) {
                skipScanFailoverCounter.increment();
            }

            // Execute the pattern without distinct. This avoids the infinite loop of
            // attempting to rewrite distinct as skip-scan.
            PatternQuery tmp = new PatternQuery(/*distinct=*/false, patternQuery.project(), patternQuery.tuple());
            Op op = tmp.effectiveOp();
            result = opExecutor.executeOp(op, QueryIterPlainWrapper.create(Iter.singletonIter(binding)));

            if (patternQuery.distinct()) {
                result = new QueryIterDistinct(result, null, execCxt);
            }
        }
        return result;
    }

    private static boolean hasTripleTermWithVars(Node[] tuple) {
        for (Node node : tuple) {
            if (SolverLib.isTripleTermWithVars(node)) {
                return true;
            }
        }
        return false;
    }

    /** Computes which index-space columns are needed.
     *  Returns null iff the tuple map does not supply all columns referenced by pattern spec.  */
    public static IndexMatch computeIndexMatch(TupleMap tm, TuplePatternSpec patternSpec) {
        Node[] quad = patternSpec.tuple();
        boolean canDoDirectDistinct = true;

        // An index is only usable if covers all needed slots of the query tuple.
        // Start with marking all slots as not-covered.
        int uncoveredSlotsMask = patternSpec.neededSlotsMask();

        int[] residualColumns = null;
        int numResidualConditions = 0;

        int i;
        int idxLen = tm.length();
        for (i = 0; i < idxLen; ++i) {
            int tupleSlot = tm.mapIdx(i);
            Node node = quad[tupleSlot];
            if (!node.isConcrete()) {
                break;
            }
            // Mark the slot as covered by setting the slot's bit to 0.
            uncoveredSlotsMask &= ~(1 << tupleSlot);
        }
        int keyLen = i;

        // The next slots of the index must map to the projection slots
        // Any constant not matched by HEAD is considered projected and filtered on.
        int j; // additional needed value slots
        for (j = keyLen; j < idxLen && uncoveredSlotsMask != 0; ++j) {
            int tupleSlot = tm.mapIdx(j);
            Node node = quad[tupleSlot];
            if (node.isVariable()) {
                Var v = Var.alloc(node);
                uncoveredSlotsMask &= ~(1 << tupleSlot);

                // Consider: SELECT DISTINCT ?g ?p { GRAPH ?g { ?s :p ?s } }
                // PGSO and PGOS are suitable indices
                // If we pick PGOS we would evaluate the quality group for the S slot
                // So we test restriction based on the order of the original slot indices
                // S comes before O, so we test S = O instead of O = S
                // The important part is just: all members of equality groups must be covered.

                boolean isProjected = patternSpec.projection().contains(v);

                // If the variable in not projected, then we need to skip over it
                // This breaks simple distinct
                if (!isProjected) {
                    canDoDirectDistinct = false;
                }
            } else {
                // Different triple term IDs can yield identical projected bindings.
                if (SolverLib.isTripleTermWithVars(node)) {
                    canDoDirectDistinct = false;
                }
                if (residualColumns == null) {
                    residualColumns = new int[idxLen - j];
                }

                // Cache only the column; the constant may differ on the next cache hit.
                residualColumns[numResidualConditions++] = j;

                // The residual condition on the index column (j) effectively covers the corresponding slot.
                uncoveredSlotsMask &= ~(1 << tupleSlot);
            }
        }
        int valLen = j - keyLen;

        if (uncoveredSlotsMask != 0) {
            return null;
        }

        // Trim unused residual-column array capacity.
        if (residualColumns != null && residualColumns.length != numResidualConditions) {
            residualColumns = Arrays.copyOf(residualColumns, numResidualConditions);
        }

        return new IndexMatch(canDoDirectDistinct, residualColumns, keyLen, valLen);
    }

    /** Resolve the {@link NodeTupleTable} for a pattern of the given tuple length.
     *  Returns null if the active graph or dataset in the execution context is incompatible. */
    public static NodeTupleTable resolveTable(int tupleLength, ExecutionContext execCxt) {
        NodeTupleTable table = null;
        if (tupleLength == 3) {
            if (execCxt.getActiveGraph() instanceof GraphTDB graph) {
                table = graph.getNodeTupleTable();
            }
        } else if (tupleLength == 4) {
            if (execCxt.getDataset() instanceof DatasetGraphTDB ds) {
                table = ds.getQuadTable().getNodeTupleTable();
            }
        }

        // Defensive guard: If future changes ever break tuple/table length pairing then
        // fail over to the general machinery rather than match against misaligned index columns.
        if (table != null && table.getTupleLen() != tupleLength) {
            return null;
        }

        return table;
    }

    /**
     * Enumerate the usable indexes for the given lookup. Each returned candidate carries
     * the matched index, its {@link IndexMatch}, and the variable order the index produces.
     * This is the planning phase: it does not touch the node table or execute anything, so
     * callers may inspect candidate orders and choose a combination before executing.
     */
    public static List<SkipScanCandidate> planCandidates(NodeTupleTable nodeTupleTable, TuplePatternSpec lookup) {
        TupleTable tupleTable = nodeTupleTable.getTupleTable();
        List<SkipScanCandidate> candidates = new ArrayList<>();

        for (TupleIndex tupleIndex : tupleTable.getIndexes()) {
            if (logger.isDebugEnabled()) {
                logger.debug("Trying index: " + tupleIndex);
            }
            SkipScanCandidate candidate = planCandidate(lookup, tupleIndex);
            if (candidate != null) {
                candidates.add(candidate);
            }
        }
        return candidates;
    }

    public static SkipScanCandidate findBestCandidate(NodeTupleTable nodeTupleTable, TuplePatternSpec lookup) {
        List<SkipScanCandidate> candidates = planCandidates(nodeTupleTable, lookup);
        SkipScanCandidate best = pickBest(candidates);
        return best;
    }

    /** Plan execution of the pattern against the index. Returns null if the index is unsuitable. */
    static SkipScanCandidate planCandidate(TuplePatternSpec lookup, TupleIndex tupleIndex) {
        // Only consider indexes backed by a BPlusTree
        if (!(tupleIndex instanceof TupleIndexRecord r) || !(r.getRangeIndex() instanceof BPlusTree))
            return null;

        TupleMap tm = tupleIndex.getMapping();
        IndexMatch match = computeIndexMatch(tm, lookup);

        if (match == null) {
            return null;
        }

        return new SkipScanCandidate(tupleIndex, match);
    }

    /** Choose the best candidate using {@link IndexMatch#COMPARATOR}, or null if none. */
    public static SkipScanCandidate pickBest(List<SkipScanCandidate> candidates) {
        SkipScanCandidate best = null;
        for (SkipScanCandidate candidate : candidates) {
            if (best == null || IndexMatch.COMPARATOR.compare(candidate.match(), best.match()) < 0) {
                best = candidate;
            }
        }
        return best;
    }

    /** Execute a previously planned candidate. Never returns null. */
    public static QueryIterator execCandidate(NodeTupleTable nodeTupleTable, boolean distinct, TuplePatternSpec lookup,
                                              SkipScanCandidate candidate, ExecutionContext execCxt) {
        NodeTable nodeTable = nodeTupleTable.getNodeTable();
        TupleIndex bestIndex = candidate.index();
        IndexMatch bestMatch = candidate.match();

        TupleMap tm = bestIndex.getMapping();
        IndexMap im = tryComputeIndexMap(lookup, bestMatch, tm, nodeTable);
        if (im == null) {
            // If null then at least one Node had no corresponding NodeId in the nodeTable.
            return new QueryIterNullIterator(execCxt);
        }

        if (logger.isDebugEnabled()) {
            logger.debug("IndexMap Match Data: " + im);
            logger.debug("IndexMap Projection: " + Arrays.toString(im.projection()));
            logger.debug("IndexMap Conditions: " + Arrays.toString(im.residualValueConditions()));
            logger.debug("IndexMap Links: " + Arrays.toString(im.equalityLinks()));
            logger.debug("IndexMap TripleTerms: " + Arrays.toString(im.tripleTermConditions()));
            logger.debug("IndexMap Query Tuple: " + Arrays.asList(im.tuple()));
        }

        QueryIterator r = exec(bestIndex, nodeTable, lookup.projection(), im, execCxt);

        if (distinct && !bestMatch.canDoDirectDistinct()) {
            r = new QueryIterDistinct(r, null, execCxt);
        }
        return r;
    }

    /** Actual execution. Never returns null. */
    public static QueryIterator exec(TupleIndex tupleIndex, NodeTable nodeTable, List<Var> projectVars, IndexMap map, ExecutionContext execCxt) {
        // Cast validity of the arguments is assumed to be ensured!
        TupleIndexRecord tupleIndexRecord = (TupleIndexRecord)tupleIndex;
        RangeIndex rangeIndex = tupleIndexRecord.getRangeIndex();
        BPlusTree bpt = (BPlusTree)rangeIndex;

        Tuple<NodeId> pattern = TupleFactory.create(map.prefixMatchTuple());

        RecordFactory rf = rangeIndex.getRecordFactory();
        Record minRecord = record(rf, pattern, false);
        Record maxRecord = record(rf, pattern, true);

        int n = map.numNeededSlots();
        // final int n = neededSlots.length;

        Record maxRecordExclusive = Record.incrementKeyOrNull(maxRecord);
        Iterator<Record> recordIt = bpt.distinctByKeyPrefix(n * NodeId.SIZE, minRecord, maxRecordExclusive);

        // Record -> NodeId[]
        Iterator<NodeId[]> nodeIdIt = Iter.map(recordIt, record -> {
            NodeId[] nodeIdTuple = new NodeId[n];
            byte[] recordKey = record.getKey();
            for (int i = 0; i < n; ++i) {
                NodeId nodeId = extractNodeId(recordKey, i);
                nodeIdTuple[i] = nodeId;
            }
            return nodeIdTuple;
        });

        // Filter by equality links.
        EqualityLink[] equalityLinks = map.equalityLinks();
        if (equalityLinks != null) {
            nodeIdIt = Iter.filter(nodeIdIt, tuple -> {
                // Ensure cancelability especially if no filter condition is ever satisfied.
                checkCancelSignal(execCxt);
                for (int i = 0; i < equalityLinks.length; ++i) {
                    EqualityLink link = equalityLinks[i];
                    NodeId a = tuple[link.idx()];
                    NodeId b = tuple[link.equalToIdx()];
                    if (!a.equals(b)) {
                        return false;
                    }
                }
                return true;
            });
        }

        // Filter by recheck conditions.
        ConcreteValueCondition[] residualConditions = map.residualValueConditions();
        if (residualConditions != null) {
            nodeIdIt = Iter.filter(nodeIdIt, tuple -> {
                // Ensure cancelability especially if no filter condition is ever satisfied.
                checkCancelSignal(execCxt);
                for (int i = 0; i < residualConditions.length; ++i) {
                    ConcreteValueCondition condition = residualConditions[i];
                    int cidx = condition.idx();
                    NodeId expected = condition.value();
                    NodeId actual = tuple[cidx];
                    if (!expected.equals(actual)) {
                        return false;
                    }
                }
                return true;
            });
        }

        // Build the initial BindingNodeId instances.
        TripleTermCondition[] tripleTermConditions = map.tripleTermConditions();
        VarMap[] proj = map.projection(); // Never null

        Iterator<Binding> bindingIt;
        if (tripleTermConditions == null) {
            bindingIt = Iter.map(nodeIdIt, tuple -> {
                BindingNodeId b = new BindingNodeId();
                putVarBindings(proj, tuple, b);
                return new BindingTDB(b, nodeTable);
            });
        } else {
            // tripleTermConditions requires both the tuple and the binding level.
            bindingIt = Iter.mapRemove(nodeIdIt, tuple -> {
                // A long run of non-matches may be consumed by one hasNext().
                checkCancelSignal(execCxt);
                BindingNodeId b = new BindingNodeId();
                putVarBindings(proj, tuple, b);
                Binding p = new BindingTDB(b, nodeTable);

                BindingBuilder bb = Binding.builder(p);
                for (TripleTermCondition ttc : tripleTermConditions) {
                    NodeId nodeId = tuple[ttc.idx()];
                    Node nData = nodeTable.getNodeForNodeId(nodeId);
                    Node nPattern = ttc.tripleTerm();
                    if (!SolverLib.match(bb, nData, nPattern)) {
                        return null;
                    }
                }
                // Match SolverRX's handling of inline values before projection and DISTINCT.
                Binding r = SolverLibTDB.asTDBBinding(bb.build(), nodeTable);
                return new BindingProject(projectVars, r);
            });
        }

        QueryIterator result = QueryIterPlainWrapper.create(bindingIt, execCxt);
        return result;
    }

    private static void putVarBindings(VarMap[] proj, NodeId[] tuple, BindingNodeId b) {
        for (VarMap varMap : proj) {
            NodeId nodeId = tuple[varMap.idx()];
            b.put(varMap.var(), nodeId);
        }
    }

    private static void checkCancelSignal(ExecutionContext execCxt) {
        AtomicBoolean cancelSignal = execCxt.getCancelSignal();
        if ( cancelSignal != null && cancelSignal.get() )
            throw new QueryCancelledException();
    }

    /**
     * Maps Nodes to NodeIds.
     * Returns null if any constraint is unsatisfiable due to the lack of a corresponding node id.
     */
    public static IndexMap tryComputeIndexMap(TuplePatternSpec lookup, IndexMatch match, TupleMap tm, NodeTable nodeTable) {
        Node[] rawNodeTuple = lookup.tuple();
        int numNeededSlots = match.numNeededSlots();

        // Reorder the query tuple by the order of columns in the index.
        Node[]   slimNodeTuple    = new Node[numNeededSlots];
        NodeId[] tuple            = new NodeId[numNeededSlots];
        NodeId[] prefixMatchTuple = new NodeId[numNeededSlots];

        ConcreteValueCondition[] constConditions = null;
        int           numConstConditions = 0;

        TripleTermCondition[] tripleTermConditions = null;
        int           numTripleTermConditions = 0;

        VarMap[]  projs = new VarMap[numNeededSlots];
        int       numProjs = 0;

        int prefixLength = 0;

        // Gather all consecutive concrete nodes into a prefix
        boolean prefixGatheringOpen = true;
        for (int i = 0; i < numNeededSlots; ++i) {
            int tupleSlot = tm.mapIdx(i);

            Node node = rawNodeTuple[tupleSlot];
            slimNodeTuple[i] = node;

            if (node.isConcrete()) { // Also matches concrete triple terms.
                NodeId nodeId = nodeTable.getNodeIdForNode(node);
                if (NodeId.isDoesNotExist(nodeId)) {
                    // Empty result set
                    return null;
                }
                tuple[i] = nodeId;

                if (prefixGatheringOpen) {
                    prefixMatchTuple[i] = nodeId;
                    ++prefixLength;
                } else {
                    if (constConditions == null) {
                        constConditions = new ConcreteValueCondition[numNeededSlots];
                    }
                    constConditions[numConstConditions++] = new ConcreteValueCondition(i, nodeId);
                }
            } else {
                prefixGatheringOpen = false;

                if (node.isVariable()) {
                    if ((lookup.intermediateProjectionMask() & (1 << tupleSlot)) != 0) {
                        projs[numProjs++] = new VarMap(i, Var.alloc(node));
                    }
                } else if (node.isTripleTerm()) { // Implied: a matching  triple term is *with variables*.
                    if (tripleTermConditions == null) {
                        tripleTermConditions = new TripleTermCondition[numNeededSlots];
                    }
                    tripleTermConditions[numTripleTermConditions++] = new TripleTermCondition(i, node);
                }
            }
        }

        // Fill up the prefixMatchTuple with NodeIdAny
        for (int y = prefixLength; y < numNeededSlots; ++y) {
            prefixMatchTuple[y] = NodeId.NodeIdAny;
        }

        EqualityLink[] mappedLinks = null;
        if (lookup.equalityLinks() != null) {
            mappedLinks = remapEqualityLinks(lookup.equalityLinks(), tm);
        }

        return new IndexMap(
                numNeededSlots,
                slimNodeTuple,
                tuple,
                prefixMatchTuple,
                trim(projs, numProjs),
                trimEmptyToNull(constConditions, numConstConditions),
                mappedLinks,
                trimEmptyToNull(tripleTermConditions, numTripleTermConditions)
            );
    }

    /**
     * If the array's length is 0, return null.
     * Else, if the array's length matches the requested length, return the array.
     * Otherwise, return a copy of the array trimmed to the requested length.
     */
    private static <T> T[] trim(T[] arr, int newLength) {
        return (arr == null)
                ? null
                : (arr.length == newLength ? arr : Arrays.copyOf(arr, newLength));
    }

    private static <T> T[] trimEmptyToNull(T[] arr, int newLength) {
        return (arr == null || arr.length == 0)
                ? null
                : (arr.length == newLength ? arr : Arrays.copyOf(arr, newLength));
    }

    private static NodeId extractNodeId(byte[] bytes, int index) {
        NodeId nodeId = NodeIdFactory.get(bytes, index * NodeId.SIZE);
        return nodeId;
    }

    /**
     * Remap indices of equality links w.r.t. the tupleMap.
     */
    private static EqualityLink[] remapEqualityLinks(EqualityLink[] links, TupleMap tupleMap) {
        int n = links.length;
        EqualityLink[] result = new EqualityLink[n];
        for (int i = 0; i < n; ++i) {
            EqualityLink link = links[i];
            int primary = tupleMap.unmapIdx(link.idx());
            int secondary = tupleMap.unmapIdx(link.equalToIdx());
            result[i] = new EqualityLink(primary, secondary);
        }
        return result;
    }

    /**
     * Create a record directly from the tuple (without a tuple map).
     * @param anyToMax If false then Node.ANY becomes a sequence of 0x00 bytes.
     *                 If true then Node.ANY becomes a sequence of 0xff bytes.
     */
    private static Record record(RecordFactory factory, Tuple<NodeId> tuple, boolean anyToMax) {
        int n = tuple.len();
        byte[] b = new byte[n * NodeId.SIZE];
        for (int i = 0; i < n ; i++) {
            NodeId nodeId = tuple.get(i);
            if (NodeId.isAny(nodeId)) {
                // If anyToMax is false then just leave the bytes zero.
                if (anyToMax) {
                    int offset = i * NodeId.SIZE;
                    Arrays.fill(b, offset, offset + NodeId.SIZE, (byte)0xFF);
                }
            } else {
                NodeIdFactory.set(tuple.get(i), b, i * NodeId.SIZE);
            }
        }
        return factory.create(b);
    }
}
