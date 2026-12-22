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

package org.apache.jena.tdb2.solver;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;

import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.tdb2.store.NodeId;

/** Class for a Binding-like structure except it works on NodeIds, not on Nodes */
public class BindingNodeId implements Iterable<Var>
{
    public static final BindingNodeId root = new BindingNodeId(null, null) {
        @Override
        public String toString() {
            return "<root>";
        }
    };

    private final BindingNodeId parent;

    // This is the parent binding - which may be several steps up the chain.
    // This is carried around for later use when we go BindingNodeId back to Binding.
    private final Binding parentBinding;

    // Up to 4 inline slots (a quad pattern binds at most 4 variables); null var means unallocated.
    private Var    var1   = null;
    private NodeId value1 = null;
    private Var    var2   = null;
    private NodeId value2 = null;
    private Var    var3   = null;
    private NodeId value3 = null;
    private Var    var4   = null;
    private NodeId value4 = null;

    // Spill map only used when more than 4 variables are added at the same level
    // (e.g. SolverLibTDB.convert on a wider incoming Binding).
    private Map<Var, NodeId> map = null;

    private BindingNodeId(BindingNodeId parent, Binding parentBinding) {
        this.parent = parent;
        this.parentBinding = parentBinding;
    }

    // Make from an existing BindingNodeId
    public BindingNodeId(BindingNodeId other) {
        this(other, other != null ? other.getParentBinding() : null);
    }

    // Make from an existing Binding
    public BindingNodeId(Binding binding) {
        this(null, binding);
    }

    public BindingNodeId() {
        this(null, null);
    }

    public Binding getParentBinding() {
        return parentBinding;
    }

    public boolean containsKey(Var v) {
        return find(v) != null;
    }

    public NodeId get(Var v) {
        return find(v);
    }

    private NodeId find(Var v) {
        if ( v == null )
            return null;
        for ( BindingNodeId cur = this ; cur != null ; cur = cur.parent ) {
            NodeId id = cur.find1(v);
            if ( id != null )
                return id;
        }
        return null;
    }

    private NodeId find1(Var v) {
        if ( map != null )
            return map.get(v);
        if ( var1 == null )
            return null;
        if ( v.equals(var1) )
            return value1;
        if ( var2 == null )
            return null;
        if ( v.equals(var2) )
            return value2;
        if ( var3 == null )
            return null;
        if ( v.equals(var3) )
            return value3;
        if ( var4 == null )
            return null;
        if ( v.equals(var4) )
            return value4;
        return null;
    }

    public void put(Var v, NodeId n) {
        if ( v == null || n == null )
            throw new IllegalArgumentException("(" + v + "," + n + ")");
        if ( parent != null && parent.containsKey(v) )
            throw new IllegalArgumentException("Parent map already contains " + v);

        if ( map != null ) {
            map.put(v, n);
            return;
        }
        if ( var1 == null || v.equals(var1) ) {
            var1 = v;
            value1 = n;
            return;
        }
        if ( var2 == null || v.equals(var2) ) {
            var2 = v;
            value2 = n;
            return;
        }
        if ( var3 == null || v.equals(var3) ) {
            var3 = v;
            value3 = n;
            return;
        }
        if ( var4 == null || v.equals(var4) ) {
            var4 = v;
            value4 = n;
            return;
        }
        // Spill from 4 inline slots to a map.
        map = new HashMap<>();
        map.put(var1, value1);
        map.put(var2, value2);
        map.put(var3, value3);
        map.put(var4, value4);
        map.put(v, n);
        var1 = null;
        value1 = null;
        var2 = null;
        value2 = null;
        var3 = null;
        value3 = null;
        var4 = null;
        value4 = null;
    }

    public void putAll(BindingNodeId other) {
        Iterator<Var> vIter = other.iterator();
        for ( ; vIter.hasNext() ; ) {
            Var v = vIter.next();
            NodeId n = other.get(v);
            put(v, n);
        }
    }

    private boolean isEmpty1() {
        return var1 == null && map == null;
    }

    public boolean isEmpty() {
        for ( BindingNodeId cur = this ; cur != null ; cur = cur.parent ) {
            if ( !cur.isEmpty1() )
                return false;
        }
        return true;
    }

    private int size1() {
        if ( map != null )
            return map.size();
        if ( var1 == null )
            return 0;
        if ( var2 == null )
            return 1;
        if ( var3 == null )
            return 2;
        if ( var4 == null )
            return 3;
        return 4;
    }

    public int size() {
        int total = 0;
        for ( BindingNodeId cur = this ; cur != null ; cur = cur.parent )
            total += cur.size1();
        return total;
    }

    private Var slotVar(int idx) {
        return switch (idx) {
            case 0 -> var1;
            case 1 -> var2;
            case 2 -> var3;
            case 3 -> var4;
            default -> null;
        };
    }

    @Override
    public Iterator<Var> iterator() {
        if ( isEmpty1() && parent == null )
            return Collections.emptyIterator();
        return new VarIterator(this);
    }

    private static final class VarIterator implements Iterator<Var> {
        private BindingNodeId current;
        private int index;
        private Var y1;
        private Var y2;
        private Var y3;
        private Var y4;
        private Iterator<Var> mapIter;
        private Var nextVar;

        VarIterator(BindingNodeId start) {
            enterLevel(start);
            advance();
        }

        private void enterLevel(BindingNodeId level) {
            this.current = level;
            this.index = 0;
            this.y1 = null;
            this.y2 = null;
            this.y3 = null;
            this.y4 = null;
            this.mapIter = (level != null && level.map != null)
                ? new ArrayList<>(level.map.keySet()).iterator()
                : null;
        }

        private void recordYieldedInline(int slotIdx, Var v) {
            switch (slotIdx) {
                case 0 -> y1 = v;
                case 1 -> y2 = v;
                case 2 -> y3 = v;
                case 3 -> y4 = v;
            }
        }

        private boolean wasYieldedInline(Var v) {
            return v.equals(y1) || v.equals(y2) || v.equals(y3) || v.equals(y4);
        }

        private void advance() {
            nextVar = null;
            while ( current != null ) {
                if ( mapIter == null && current.map != null ) {
                    mapIter = new ArrayList<>(current.map.keySet()).iterator();
                }
                if ( mapIter != null ) {
                    while ( mapIter.hasNext() ) {
                        Var v = mapIter.next();
                        if ( !wasYieldedInline(v) ) {
                            nextVar = v;
                            return;
                        }
                    }
                } else if ( index < 4 ) {
                    int slot = index++;
                    Var v = current.slotVar(slot);
                    if ( v != null ) {
                        recordYieldedInline(slot, v);
                        nextVar = v;
                        return;
                    }
                }
                enterLevel(current.parent);
            }
        }

        @Override
        public boolean hasNext() {
            return nextVar != null;
        }

        @Override
        public Var next() {
            Var v = nextVar;
            if ( v == null )
                throw new NoSuchElementException();
            advance();
            return v;
        }
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();

        boolean first = true;
        for ( Var v : this ) {
            if ( ! first )
                sb.append(" ");
            first = false;
            NodeId x = get(v);
            if ( ! NodeId.isDoesNotExist(x) ) {
                sb.append(v);
                sb.append(" = ");
                sb.append(x);
            }
        }
        if ( getParentBinding() != null ) {
            sb.append(" ->> ");
            sb.append(getParentBinding());
        }
        return sb.toString();
    }
}
