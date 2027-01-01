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

package org.apache.jena.sparql.pfunction.library;

import java.util.Iterator;
import java.util.List;

import org.apache.jena.atlas.iterator.Iter;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.Triple;
import org.apache.jena.query.QueryBuildException;
import org.apache.jena.query.QueryExecException;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.ExecutionContext;
import org.apache.jena.sparql.engine.QueryIterator;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.iterator.QueryIterExtendByVar;
import org.apache.jena.sparql.engine.iterator.QueryIterYieldN;
import org.apache.jena.sparql.pfunction.PropFuncArg;
import org.apache.jena.sparql.util.graph.GNode;
import org.apache.jena.system.GList;

/** List membership : property function implementation of list:member. */
public class listMember extends ListBase1 {
    public listMember() {
        super();
    }

    @Override
    public void build(PropFuncArg argSubject, Node predicate, PropFuncArg argObject, ExecutionContext execCxt) {
        super.build(argSubject, predicate, argObject, execCxt);

        if ( argObject.isList() && argObject.getArgList().size() != 0 )
            throw new QueryBuildException("List arguments (object) to " + predicate.getURI());
    }

    @Override
    protected QueryIterator execOneList(Binding binding, Node listNode, Node predicate, Node member, ExecutionContext execCxt) {
        if ( Var.isVar(listNode) )
            throw new QueryExecException("List : subject not a list or variable bound to a list");
        // Case : arg 1 (the list) is bound and arg 2 not bound => generate
        // possibilities
        // Case : arg 1 is bound and arg 2 is bound => test for membership.

        if ( Var.isVar(member) )
            return members(binding, listNode, Var.alloc(member), execCxt);
        else
            return verify(binding, listNode, member, execCxt);
    }

    @Override
    protected QueryIterator execObjectBound(Binding binding, Var listVar, Node predicate, Node object, ExecutionContext execCxt) {
        // Given a concrete node, find lists it's in
        GNode gnode = new GNode(execCxt.getActiveGraph(), object);
        List<Node> lists = GList.listFromMember(gnode);
        return new QueryIterExtendByVar(binding, listVar, lists.iterator(), execCxt);
    }

    private QueryIterator members(Binding binding, Node listNode, Var itemVar, ExecutionContext execCxt) {
        Iterator<Triple> triples = GList.listMember(
                new GNode(execCxt.getActiveGraph(), listNode), listNode, Node.ANY);
        Iterator<Node> members = Iter.map(triples, Triple::getObject);
        return new QueryIterExtendByVar(binding, itemVar, members, execCxt);
    }

    private QueryIterator verify(Binding binding, Node listNode, Node member, ExecutionContext execCxt) {
        List<Node> listMembers = GList.listMembersForPropertyFunction(
                new GNode(execCxt.getActiveGraph(), listNode));
        int count = (int)listMembers.stream().filter(member::equals).count();
        return new QueryIterYieldN(count, binding);
    }
}
