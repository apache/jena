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

package org.apache.jena.fuseki.main;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;

import org.apache.jena.atlas.logging.LogCtl;
import org.apache.jena.fuseki.Fuseki;
import org.apache.jena.graph.Graph;
import org.apache.jena.riot.WebContent;
import org.apache.jena.sparql.exec.http.GSP;
import org.apache.jena.sparql.sse.SSE;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Requests where the client disconnects before sending all of the request body.
 * The part of the body that arrives is legal syntax.
 * The request must fail and must not change the data.
 */
public class TestIncompleteRequest extends AbstractFusekiTest {

    private static final Graph initial = SSE.parseGraph("(graph (:s :p 1) (:s :p 2) (:s :p 3))");
    private static final String triple = "<http://example/s> <http://example/p> <http://example/o> .\n";

    @BeforeEach public void loadData() {
        GSP.service(serviceGSP()).defaultGraph().PUT(initial);
    }

    @Test public void incomplete_put_turtle() {
        incomplete("PUT", "/data?default", WebContent.contentTypeTurtle, triple);
    }

    @Test public void incomplete_put_ntriples() {
        incomplete("PUT", "/data?default", WebContent.contentTypeNTriples, triple);
    }

    @Test public void incomplete_post_turtle() {
        incomplete("POST", "/data?default", WebContent.contentTypeTurtle, triple);
    }

    @Test public void incomplete_put_dataset_trig() {
        incomplete("PUT", "", WebContent.contentTypeTriG, triple);
    }

    @Test public void incomplete_put_dataset_nquads() {
        incomplete("PUT", "", WebContent.contentTypeNQuads, triple);
    }

    @Test public void incomplete_patch() {
        incomplete("POST", "/patch", WebContent.contentTypePatch, "TX .\nA "+triple);
    }

    private void incomplete(String method, String endpoint, String contentType, String body) {
        LogCtl.withLevel(Fuseki.actionLog, "FATAL", ()->{
            // Content-Length is more than is sent.
            int length = body.length() + 1000;
            assertBadRequest(send(method, endpoint, contentType, "Content-Length: "+length, body));
            // The last chunk, of length zero, is not sent.
            String chunk = Integer.toHexString(body.length()) + "\r\n" + body + "\r\n";
            assertBadRequest(send(method, endpoint, contentType, "Transfer-Encoding: chunked", chunk));
        });
        Graph graph = GSP.service(serviceGSP()).defaultGraph().GET();
        assertTrue(initial.isIsomorphicWith(graph), "Data changed");
    }

    private static void assertBadRequest(String statusLine) {
        assertEquals("HTTP/1.1 400 Bad Request", statusLine);
    }

    /** Send a request, close the sending side of the connection, and return the status line of the response. */
    private String send(String method, String endpoint, String contentType, String lengthHeader, String body) {
        URI uri = URI.create(databaseURL()+endpoint);
        String target = uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?"+uri.getRawQuery());
        String request = String.join("\r\n"
                                     , method+" "+target+" HTTP/1.1"
                                     , "Host: "+uri.getAuthority()
                                     , "Content-Type: "+contentType
                                     , lengthHeader
                                     , ""
                                     , body);
        try ( Socket socket = new Socket(uri.getHost(), uri.getPort()) ) {
            socket.setSoTimeout(10_000);
            OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.UTF_8));
            out.flush();
            socket.shutdownOutput();
            return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8)).readLine();
        } catch (IOException ex) {
            throw new RuntimeException(ex);
        }
    }
}
