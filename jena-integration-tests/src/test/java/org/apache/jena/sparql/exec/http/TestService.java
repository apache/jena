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

package org.apache.jena.sparql.exec.http;

import static org.junit.jupiter.api.Assertions.*;

import java.net.SocketException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.apache.jena.atlas.iterator.Iter;
import org.apache.jena.atlas.lib.StrUtils;
import org.apache.jena.atlas.logging.LogCtl;
import org.apache.jena.fuseki.Fuseki;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.http.sys.HttpRequestModifier;
import org.apache.jena.http.sys.RegistryRequestModifier;
import org.apache.jena.query.*;
import org.apache.jena.rdflink.RDFLink;
import org.apache.jena.rdflink.RDFLinkFactory;
import org.apache.jena.sparql.ARQNotImplemented;
import org.apache.jena.sparql.algebra.Algebra;
import org.apache.jena.sparql.algebra.Op;
import org.apache.jena.sparql.algebra.op.OpBGP;
import org.apache.jena.sparql.algebra.op.OpNull;
import org.apache.jena.sparql.algebra.op.OpService;
import org.apache.jena.sparql.algebra.op.OpTriple;
import org.apache.jena.sparql.core.BasicPattern;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.core.DatasetGraphZero;
import org.apache.jena.sparql.core.Substitute;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.QueryIterator;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.http.QueryExceptionHTTP;
import org.apache.jena.sparql.exec.QueryExec;
import org.apache.jena.sparql.exec.RowSet;
import org.apache.jena.sparql.service.ServiceExecutorRegistry;
import org.apache.jena.sparql.service.single.ServiceExecutorHttp;
import org.apache.jena.sparql.sse.SSE;
import org.apache.jena.sparql.syntax.Element;
import org.apache.jena.sparql.syntax.ElementGroup;
import org.apache.jena.sparql.syntax.ElementService;
import org.apache.jena.sparql.syntax.ElementTriplesBlock;
import org.apache.jena.sparql.util.Context;
import org.apache.jena.test.conn.EnvTest;

/** Test Service implementation code -- Service.exec */
public class TestService {
    // ---- Enable service
    @BeforeAll
    public static void enableAllowServiceExecution() {
        CtlService.enableAllowServiceExecution();
        env = EnvTest.create("/ds");
        SERVICE = env.datasetURL();
    }

    @AfterAll
    public static void resetAllowServiceExecution() {
        EnvTest.stop(env);
        CtlService.resetAllowServiceExecution();
    }

    public static Context minimalContext() { return CtlService.minimalContext(); }
    // ----

    private static String SERVICE;
    private static EnvTest env;
    // Local dataset for execution of SERVICE. Can be used to carry a context.
    private static final DatasetGraph localDataset() {return DatasetGraphZero.create(); }

    /*package*/ static ElementService makeElt(EnvTest env) {
        Node serviceNode = NodeFactory.createURI(env.datasetURL());
        ElementGroup elt = new ElementGroup();
        Element elt1 = new ElementTriplesBlock(bgp);
        elt.addElement(elt1);
        ElementService eltService = new ElementService(SERVICE, elt);
        return eltService;
    }

    /*package*/ static OpService makeOp(EnvTest env) {
        Node serviceNode = NodeFactory.createURI(env.datasetURL());
        return makeOp(env, serviceNode);
    }

    /*package*/ static OpService makeOp(EnvTest env, Node serviceNode) {
        ElementGroup elt = new ElementGroup();
        Element elt1 = new ElementTriplesBlock(bgp);
        elt.addElement(elt1);
        Op subOp = Algebra.compile(elt1);

        //ElementService eltService = new ElementService(SERVICE, elt);
        OpService opService = new OpService(serviceNode, subOp, false);
        return opService;
    }

    /*package*/ static OpService makeOpElt(EnvTest env) {
        Node serviceNode = NodeFactory.createURI(env.datasetURL());

        ElementGroup elt = new ElementGroup();
        Element elt1 = new ElementTriplesBlock(bgp);
        elt.addElement(elt1);
        Op subOp = Algebra.compile(elt1);

        ElementService eltService = new ElementService(SERVICE, elt);
        OpService opService = new OpService(serviceNode, subOp, eltService, false);
        return opService;
    }

    // Remember the initial settings.
    static String logLevelQueryIterService = LogCtl.getLevel(ServiceExecutorRegistry.class);
    static String logLevelFuseki = LogCtl.getLevel(Fuseki.class);

    @BeforeEach public void before() {
        env.clear();
    }

    private static Element subElt = null;
    private static BasicPattern bgp = SSE.parseBGP("(bgp (?s ?p ?o))");

    // Forms of the OpService elements.

    @Test public void service_exec_1() {
        OpService op = makeOp(env);
        QueryIterator qIter = Service.exec(op, minimalContext());
        assertNotNull(qIter);
    }

    @Test public void service_exec_2() {
        OpService op = makeOpElt(env);
        QueryIterator qIter = Service.exec(op, minimalContext());
        assertNotNull(qIter);
    }

    @Test public void service_exec_3() {
        DatasetGraph dsg = env.dsg();
        dsg.executeWrite(()->dsg.add(SSE.parseQuad("(_ :s :p :o)")));

        OpService op = makeOpElt(env);
        QueryIterator qIter = Service.exec(op, minimalContext());
        assertNotNull(qIter);
        assertTrue(qIter.hasNext());
        qIter.next();
        assertFalse(qIter.hasNext());
    }

    @Test public void service_query_QueryExecution() {
        // Via QueryExecution
        DatasetGraph dsg = env.dsg();
        dsg.executeWrite(()->dsg.add(SSE.parseQuad("(_ :s :p :o)")));

        Dataset dataset = DatasetFactory.create();
        Query query = QueryFactory.create("SELECT * { SERVICE <"+SERVICE+"> { ?s ?p ?o }} ");
        try ( QueryExecution qExec = QueryExecutionFactory.create(query, dataset) ) {
            ResultSet rs = qExec.execSelect();
            int x = ResultSetFormatter.consume(rs);
            assertEquals(1, x);
        }
    }

    @Test public void service_query_RDFLink() {
        DatasetGraph dsg = env.dsg();
        dsg.executeWrite(()->dsg.add(SSE.parseQuad("(_ :s :p :o)")));

        String queryString = "SELECT * { SERVICE <"+SERVICE+"> { ?s ?p ?o }} ";

        // Via RDFLink(local) and QueryExec
        // Connect to local, unused, permanently empty dataset
        try ( RDFLink link = RDFLinkFactory.connect(localDataset()) ) {
            link.queryRowSet(queryString, rs->{
                long x = Iter.count(rs);
                assertEquals(1, x);
            });
        }
    }

    // GH-2995: a literal cannot be used as a predicate after substitution.
    @Test public void service_literal_predicate() {
        String query = "SELECT * { VALUES ?p { 'literal' } SERVICE <"+SERVICE+"> { ?s ?p ?o } }";
        checkRejectedQuery(query);
    }

    // GH-2994: a local blank node must not become a pattern variable at the endpoint.
    @Test public void service_bound_blank_node() {
        String query = "SELECT * { BIND(BNODE() AS ?b) SERVICE <"+SERVICE+"> { ?s <urn:p> ?b } }";
        checkRejectedQuery(query);
    }

    private static void checkRejectedQuery(String query) {
        AtomicInteger requests = new AtomicInteger();
        runWithModifier(SERVICE, (params, headers) -> requests.incrementAndGet(), () -> {
            try ( QueryExec qExec = QueryExec.dataset(localDataset()).query(query).build() ) {
                QueryExceptionHTTP ex = assertThrows(QueryExceptionHTTP.class, () -> qExec.select().hasNext());
                assertInstanceOf(QueryExecException.class, ex.getCause());
            }
        });
        assertEquals(0, requests.get());
    }

    @Test public void service_pattern_blank_node() {
        DatasetGraph dsg = env.dsg();
        dsg.executeWrite(() -> dsg.add(SSE.parseQuad("(_ <urn:s> <urn:p> <urn:o>)")));
        String query = "SELECT * { SERVICE <"+SERVICE+"> { ?s <urn:p> [] } }";
        try ( QueryExec qExec = QueryExec.dataset(localDataset()).query(query).build() ) {
            RowSet rs = qExec.select();
            assertEquals(NodeFactory.createURI("urn:s"), rs.next().get("s"));
            assertFalse(rs.hasNext());
        }
    }

    @Test public void service_literal_predicate_silent() {
        DatasetGraph dsg = env.dsg();
        dsg.executeWrite(() -> dsg.add(SSE.parseQuad("(_ <urn:s> <urn:p> <urn:o>)")));
        String query = "SELECT * { VALUES ?p { 'literal' <urn:p> } SERVICE SILENT <"+SERVICE+"> { ?s ?p ?o } }";
        logOnlyErrors(ServiceExecutorHttp.class, () -> {
            try ( QueryExec qExec = QueryExec.dataset(localDataset()).query(query).build() ) {
                List<Binding> rows = qExec.select().stream().toList();
                assertEquals(2, rows.size());
                Binding input = rows.stream().filter(b -> b.get("p").isLiteral()).findFirst().orElseThrow();
                assertEquals(NodeFactory.createLiteralString("literal"), input.get("p"));
                assertEquals(1, input.size());
                Binding match = rows.stream().filter(b -> b.get("p").isURI()).findFirst().orElseThrow();
                assertEquals(NodeFactory.createURI("urn:p"), match.get("p"));
                assertEquals(NodeFactory.createURI("urn:s"), match.get("s"));
                assertEquals(NodeFactory.createURI("urn:o"), match.get("o"));
            }
        });
    }

    @Test public void service_rejects_invalid_triple() {
        Op subOp = new OpTriple(SSE.parseTriple("(?s 'literal' ?o)"));
        assertInstanceOf(QueryExecException.class, serviceFailure(subOp).getCause());
    }

    @Test public void service_literal_predicate_in_exists() {
        Op subOp = SSE.parseOp("(filter (exists (bgp (?s 'literal' ?o))) (table unit))");
        assertInstanceOf(QueryExecException.class, serviceFailure(subOp).getCause());
    }

    @Test public void service_literal_predicate_not_exists() {
        Op subOp = SSE.parseOp("(filter (notexists (bgp (?s 'literal' ?o))) (table unit))");
        assertInstanceOf(QueryExecException.class, serviceFailure(subOp).getCause());
    }

    @Test public void service_exists_in_order_by() {
        checkSubstitutedPattern("SELECT ?s { ?s <urn:p> ?o } ORDER BY (EXISTS { ?u ?p ?v })");
    }

    @Test public void service_exists_in_aggregate() {
        checkSubstitutedPattern("SELECT (COUNT(IF(EXISTS { ?u ?p ?v }, 1, 2)) AS ?n) { ?s <urn:p> ?o }");
    }

    private static void checkSubstitutedPattern(String query) {
        Op op = Algebra.compile(QueryFactory.create(query));
        Op subOp = Substitute.substitute(op, Var.alloc("p"), NodeFactory.createLiteralString("literal"));
        assertInstanceOf(QueryExecException.class, serviceFailure(subOp).getCause());
    }

    @Test public void service_query_conversion_failure() {
        // OpAsQuery does not support OpNull.
        assertInstanceOf(ARQNotImplemented.class, serviceFailure(OpNull.create()).getCause());
    }

    private static QueryExceptionHTTP serviceFailure(Op subOp) {
        OpService op = new OpService(NodeFactory.createURI(SERVICE), subOp, false);
        return assertThrows(QueryExceptionHTTP.class, () -> Iter.count(Service.exec(op, minimalContext())));
    }

    @Test public void service_query_silent_no_service() {
        logOnlyErrors(ServiceExecutorHttp.class, ()->{
            DatasetGraph dsg = env.dsg();
            String queryString = "SELECT * { SERVICE SILENT <"+SERVICE+"JUNK> { VALUES ?X { 1 2 } }} ";
            try ( RDFLink link = RDFLinkFactory.connect(localDataset()) ) {
                try ( QueryExec qExec = link.query(queryString) ) {
                    RowSet rs = qExec.select();
                    assertTrue(rs.hasNext());
                    Binding binding = rs.next();
                    assertFalse(rs.hasNext());
                    assertTrue(binding.isEmpty());
                }
            }
        });
    }

    @Test public void service_query_silent_nosite() {
        logOnlyErrors(ServiceExecutorHttp.class, ()->{
            DatasetGraph dsg = env.dsg();
            String queryString = "SELECT * { SERVICE SILENT <http://nosuchsite/> { VALUES ?X { 1 2 } }} ";
            try ( RDFLink link = RDFLinkFactory.connect(localDataset()) ) {
                try ( QueryExec qExec = link.query(queryString) ) {
                    RowSet rs = qExec.select();
                    assertTrue(rs.hasNext());
                    Binding binding = rs.next();
                    assertFalse(rs.hasNext());
                    assertTrue(binding.isEmpty());
                }
            }
        });
    }

    @Test public void service_query_extra_params() {
        String queryString = "ASK { SERVICE <"+SERVICE+"?format=json> { BIND(now() AS ?now) } }";
        try ( RDFLink link = RDFLinkFactory.connect(localDataset()) ) {
            boolean b = link.queryAsk(queryString);
            assertTrue(b);
        }
    }

    private static void logOnlyErrors(Class<?> logClass, Runnable action) {
        String original = LogCtl.getLevel(logClass);
        try {
            LogCtl.setLevel(logClass, "ERROR");
            action.run();
        } finally {
            LogCtl.setLevel(logClass, original);
        }
    }

    @Test
    public void testNumericTimeout() {
        Context context = minimalContext();
        context.set(Service.httpQueryTimeout, 10);
        execTestTimeout(context);
    }

    @Test
    public void testStringTimeout() {
        Context context = minimalContext();
        context.set(Service.httpQueryTimeout, "10");
        execTestTimeout(context);
    }

    private static void execTestTimeout(Context context) {
        String SERVICE_EX = "http://example.com:40000/";
        Node serviceNode = NodeFactory.createURI(SERVICE_EX);
        OpService opService = new OpService(serviceNode, new OpBGP(bgp), false);
        try {
            Service.exec(opService, context);
            fail("Expected QueryExceptionHTTP");
        } catch (QueryExceptionHTTP expected) {
            Throwable thrown = expected.getCause();
            if ( thrown instanceof SocketException || thrown instanceof HttpConnectTimeoutException || thrown instanceof UnknownHostException )  {
                // expected
            } else {
                fail(String.format("Expected SocketException or HttpConnectTimeoutException, instead got: %s %s",
                                          thrown.getClass().getName(),
                                          thrown.getMessage()));
            }
        }
    }

    // Uses a HttpRequestModifier to check the changes.
    @Test public void service_query_extra_params_oldstyle_by_context_1() {

        Map<String, Map<String, List<String>>> testServiceParams = new HashMap<>();
        Map<String, List<String>> settings =  new HashMap<>();
        settings.put("apikey", List.of("BristolCalling"));
        testServiceParams.put(SERVICE, settings);

        DatasetGraph clientDGS = localDataset();
        clientDGS.getContext().set(ARQ.serviceParams, testServiceParams);

        AtomicBoolean seen = new AtomicBoolean(false);
        HttpRequestModifier inspector = (params, header) -> {
            seen.set(params.containsParam("apikey"));
        };

        logOnlyErrors(Fuseki.class, ()->{
            runWithModifier(SERVICE, inspector, ()->{
                String queryString = "ASK { SERVICE <"+SERVICE+"> { BIND(now() AS ?now) } }";
                try ( QueryExec qExec = QueryExec.dataset(clientDGS).query(queryString).build() ) {
                    boolean b = qExec.ask();
                    assertTrue(b);
                }
            });
        });
        assertTrue(seen.get());
    }

    // Uses a HttpRequestModifier to check the changes.
    @Test public void service_query_extra_params_oldstyle_by_context_2() {

        Map<String, Map<String, List<String>>> testServiceParams = new HashMap<>();
        Map<String, List<String>> settings =  new HashMap<>();
        settings.put("apikey", List.of("BristolCallingToTheFarawayTowns"));
        testServiceParams.put(SERVICE, settings);

        DatasetGraph clientDGS = localDataset();
        clientDGS.getContext().set(ARQ.serviceParams, testServiceParams);

        AtomicBoolean seen = new AtomicBoolean(false);
        HttpRequestModifier inspector = (params, header) -> {
            seen.set(params.containsParam("apikey"));
        };

        logOnlyErrors(Fuseki.class, ()->{
            runWithModifier(SERVICE, inspector, ()->{
                String queryString = "ASK { SERVICE <"+SERVICE+"> { BIND(now() AS ?now) } }";
                try ( QueryExec qExec = QueryExec.dataset(clientDGS).query(queryString).build() ) {
                    boolean b = qExec.ask();
                    assertTrue(b);
                }
            });
        });
        assertTrue(seen.get());
    }


    // Same except set the QExec context.

    @Test public void service_query_modified_cxt() {
        DatasetGraph dsg = env.dsg();
        String queryString = "SELECT * { SERVICE <"+SERVICE+"> { BIND (123 AS ?X) } }";

        // RequestModifer that sets a flag to show it has been run.
        AtomicInteger COUNTER = new AtomicInteger(0);
        HttpRequestModifier testModifier = (Params params, Map<String, String> httpHeaders) -> {
            COUNTER.incrementAndGet();
        };
        DatasetGraph localdsg = localDataset();

        localdsg.getContext().put(ARQ.httpRequestModifer, testModifier);

        try ( RDFLink link = RDFLinkFactory.connect(localdsg) ) {
            try ( QueryExec qExec = link.query(queryString) ) {
                RowSet rs = qExec.select();
                long x = Iter.count(rs);
                assertEquals(1, x);
            }
        }
        assertEquals(1, COUNTER.get(), ()->"Modifier did not run");
    }

    @Test public void service_query_modified_registry() {
        DatasetGraph dsg = env.dsg();
        dsg.executeWrite(()->dsg.add(SSE.parseQuad("(_ :s :p :o)")));

        String queryString = "SELECT * { SERVICE <"+SERVICE+"> { ?s ?p ?o }} ";

        RDFLink link = RDFLinkFactory.connect(localDataset());

        // RequestModifer that sets a flag to show it has been run.
        AtomicInteger COUNTER = new AtomicInteger(0);
        HttpRequestModifier testModifier = (Params params, Map<String, String> httpHeaders) -> {
            COUNTER.incrementAndGet();
        };

        runWithModifier(SERVICE, testModifier, ()->{
            // Via RDFLink(local) and QueryExec
            // Connect to local, unused, permanently empty dataset
            try ( QueryExec qExec = QueryExec.dataset(localDataset()).query(queryString).build() ) {
                RowSet rs = qExec.select();
                long x = Iter.count(rs);
                assertEquals(1, x);
            }
        });
        assertEquals(1, COUNTER.get(), ()->"Modifier did not run");
    }


    @Test
    public void service_query_bad_no_service() {
        DatasetGraph dsg = env.dsg();
        dsg.executeWrite(()->dsg.add(SSE.parseQuad("(_ :s :p :o)")));

        // Not a service of the dataset.
        String queryString = "SELECT * { SERVICE <"+SERVICE+"/JUNK> { ?s ?p ?o }} ";

        // Via RDFLink(local) and QueryExec
        // Connect to local, unused, permanently empty dataset
        try ( RDFLink link = RDFLinkFactory.connect(localDataset()) ) {
            try ( QueryExec qExec = link.query(queryString) ) {
                RowSet rs = qExec.select();
                // Should go on execution.
                assertThrows(QueryExceptionHTTP.class, ()->rs.hasNext());
            }
        }
    }

    @Test
    public void service_query_bad_no_dataset() {
        DatasetGraph dsg = env.dsg();
        dsg.executeWrite(()->dsg.add(SSE.parseQuad("(_ :s :p :o)")));

        // Not a dataset of the server
        String queryString = "SELECT * { SERVICE <"+env.serverPath("JUNK")+"> { ?s ?p ?o }} ";

        // Via RDFLink(local) and QueryExec
        // Connect to local, unused, permanently empty dataset
        try ( RDFLink link = RDFLinkFactory.connect(localDataset()) ) {
            try ( QueryExec qExec = link.query(queryString) ) {
                // Where it should go wrong.
                RowSet rs = qExec.select();
                // Where it should go wrong.
                assertThrows(QueryExceptionHTTP.class, ()->{
                    rs.hasNext();
                });
            }
        }
    }

    @Test
    public void service_query_bad_3() {
        DatasetGraph dsg = env.dsg();
        dsg.executeWrite(()->dsg.add(SSE.parseQuad("(_ :s :p :o)")));

        // Not a dataset of the server
        String queryString = "SELECT * { SERVICE <http://nosuchsite/> { ?s ?p ?o }} ";

        // Via RDFLink(local) and QueryExec
        // Connect to local, unused, permanently empty dataset
        try ( RDFLink link = RDFLinkFactory.connect(localDataset()) ) {
            try ( QueryExec qExec = link.query(queryString) ) {
                RowSet rs = qExec.select();
                // Where it should go wrong.
                assertThrows(QueryExceptionHTTP.class, ()->{
                    rs.hasNext();
                });
            }
        }
    }

    // JENA-2207
    // The inner query involves a rename of variables ?p ?o. This should be undone by Service.exec.
    @Test public void service_query_nested_select_1() {
        String innerQuery = "SELECT ?s { ?s ?p ?o }";
        String queryString = "ASK { SERVICE <"+SERVICE+ "> { "+innerQuery+" } }";
        QueryExec.dataset(localDataset()).query(queryString).ask();
    }

    // JENA-2280 : No scope renaming. Tests the setup for following tests.
    @Test public void service_scope_service_0() {
        String queryString = StrUtils.strjoinNL
                ("SELECT (?value as ?temp) {"
                ,"  SELECT ?value {"
                ,"    SERVICE <"+SERVICE+ "> { VALUES ?value { 'test' }  }"
                ,"  }"
                ,"}");
        RowSet rs = QueryExec.dataset(localDataset()).query(queryString).select().materialize();
        Binding row = rs.next();
        assertTrue(row.contains("temp"));
    }

    // JENA-2280
    // ?value is scoped as ?/value and this needs dealing with in SERVCE results.
    @Test public void service_scope_service_2() {

        String queryString = StrUtils.strjoinNL
                ("SELECT ?temp {"
                ,"  SELECT (?value as ?temp) {"
                ,"    SERVICE <"+SERVICE+ "> { VALUES ?value { 'test' }  }"
                ,"  }"
                ,"}");
        RowSet rs = QueryExec.dataset(localDataset()).query(queryString).select().materialize();
        Binding row = rs.next();
        assertTrue(row.contains("temp"));
    }

    // JENA-2280
    @Test public void service_scope_service_3() {
        String queryString = StrUtils.strjoinNL
                ("SELECT * {"
                ,"  SELECT (?value as ?temp) {"
                ,"    SERVICE <"+SERVICE+ "> { VALUES ?value { 'test' }  }"
                ,"  }"
                ,"}");
        RowSet rs = QueryExec.dataset(localDataset()).query(queryString).select().materialize();
        Binding row = rs.next();
        assertTrue(row.contains("temp"));
    }

    @Test public void service_check_URL_1() {
        expectQueryExecExceptionFromURL("http:///path");
    }

    @Test public void service_check_URL_2() {
        expectQueryExecExceptionFromURL("http://:80/path");
    }

    @Test public void service_check_URL_3() {
        expectQueryExecExceptionFromURL("ftp://host/path");
    }

    @Test public void service_check_URL_4() {
        expectQueryExecExceptionFromURL("http://localhost:3030/$/action");
    }

    @Test public void service_check_URL_5() {
        String string = "http://localhost:3030/%24/action";
        String queryString = "SELECT * { SERVICE <"+string+"> { } }";
        expectQueryExecExceptionFromURL("http://localhost:3030/%24/action");
    }

    private void expectQueryExecExceptionFromURL(String string) {
        String queryString = "SELECT * { SERVICE <"+string+"> { } }";
        assertThrows(QueryExecException.class, ()->{
            QueryExec.dataset(localDataset()).query(queryString).select().next();
        });
    }

    private static void runWithModifier(String key, HttpRequestModifier modifier, Runnable action) {
        RegistryRequestModifier.get().add(SERVICE, modifier);
        try {
            action.run();
        } finally {
            RegistryRequestModifier.get().remove(SERVICE);
        }
    }
}
