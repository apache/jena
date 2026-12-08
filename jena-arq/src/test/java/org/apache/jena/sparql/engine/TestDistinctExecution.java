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

package org.apache.jena.sparql.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.apache.jena.query.ARQ;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.binding.BindingFactory;
import org.apache.jena.sparql.engine.iterator.QueryIterRoot;
import org.apache.jena.sparql.engine.main.QC;
import org.apache.jena.sparql.sse.SSE;

public class TestDistinctExecution {
    private Model model;

    @BeforeEach
    public void setup() {
        model = ModelFactory.createDefaultModel();
        var p = model.createProperty("urn:p");
        model.add(model.createResource("urn:a"), p, model.createResource("urn:x"));
        model.add(model.createResource("urn:b"), p, model.createResource("urn:x"));
        model.add(model.createResource("urn:c"), p, model.createResource("urn:y"));
    }

    @AfterEach
    public void teardown() {
        model.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "VALUES ?z { 1 1 } { SELECT DISTINCT ?o { ?s <urn:p> ?o } }",
        "VALUES ?z { 1 1 } { SELECT DISTINCT ?o { ?s <urn:p> ?o . ?s <urn:p> ?o2 } }",
        "{ SELECT DISTINCT ?o { ?s <urn:p> ?o } } VALUES ?z { 1 1 }",
        "{ { VALUES ?z { 1 } } UNION { VALUES ?z { 1 } } } { SELECT DISTINCT ?o { ?s <urn:p> ?o } }",
        "VALUES ?z { 1 1 } { SELECT DISTINCT ?o { VALUES ?k { 1 1 } { SELECT DISTINCT ?o { ?s <urn:p> ?o } } } }"
    })
    public void distinct_preserves_outer_multiplicity(String pattern) {
        assertResults("SELECT * { " + pattern + " }", Map.of(withZ("<urn:x>"), 2, withZ("<urn:y>"), 2));
    }

    @Test
    public void distinct_preserves_duplicate_empty_bindings() {
        assertResults("SELECT * { VALUES () { () () } { SELECT DISTINCT ?o { ?s <urn:p> ?o } } }",
                      Map.of(object("<urn:x>"), 2, object("<urn:y>"), 2));
    }

    @Test
    public void distinct_preserves_shared_variable_multiplicity() {
        assertResults("SELECT * { VALUES ?o { <urn:x> <urn:x> } { SELECT DISTINCT ?o { ?s <urn:p> ?o } } }",
                      Map.of(object("<urn:x>"), 2));
    }

    @Test
    public void outer_distinct_removes_join_duplicates() {
        assertResults("SELECT DISTINCT * { VALUES ?z { 1 1 } { SELECT DISTINCT ?o { ?s <urn:p> ?o } } }",
                      Map.of(withZ("<urn:x>"), 1, withZ("<urn:y>"), 1));
    }

    @Test
    public void count_preserves_join_multiplicity() {
        assertResults("SELECT (COUNT(*) AS ?n) { VALUES ?z { 1 1 } { SELECT DISTINCT ?o { ?s <urn:p> ?o } } }",
                      Map.of(BindingFactory.binding(Var.alloc("n"), SSE.parseNode("4")), 1));
    }

    @Test
    public void distinct_preserves_root_projection() {
        ExecutionContext execCxt = ExecutionContext.createForGraph(model.getGraph());
        Binding initial = BindingFactory.binding(Var.alloc("z"), SSE.parseNode("'initial'"));
        var op = SSE.parseOp("(distinct (project (?o) (bgp (?s <urn:p> ?o))))");
        QueryIterator result = QC.execute(op, QueryIterRoot.create(initial, execCxt), execCxt);
        Map<Binding, Integer> actual = new HashMap<>();
        try {
            while (result.hasNext())
                actual.merge(result.nextBinding(), 1, Integer::sum);
        } finally {
            result.close();
        }
        assertEquals(Map.of(object("<urn:x>"), 1, object("<urn:y>"), 1), actual);
    }

    private void assertResults(String query, Map<Binding, Integer> expected) {
        try (QueryExecution qExec = QueryExecution.model(model).query(query)
                .set(ARQ.optIndexJoinStrategy, true).build()) {
            var result = qExec.execSelect();
            Map<Binding, Integer> actual = new HashMap<>();
            while (result.hasNext())
                actual.merge(result.nextBinding(), 1, Integer::sum);
            assertEquals(expected, actual);
        }
    }

    private static Binding object(String node) {
        return BindingFactory.binding(Var.alloc("o"), SSE.parseNode(node));
    }

    private static Binding withZ(String node) {
        return BindingFactory.binding(Var.alloc("o"), SSE.parseNode(node), Var.alloc("z"), SSE.parseNode("1"));
    }
}
