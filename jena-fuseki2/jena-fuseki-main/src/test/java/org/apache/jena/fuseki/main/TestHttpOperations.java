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

import static java.net.http.HttpRequest.BodyPublishers.ofString;
import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

import org.apache.jena.atlas.web.HttpException;
import org.apache.jena.atlas.web.TypedInputStream;
import org.apache.jena.http.HttpOp;
import org.apache.jena.riot.WebContent;
import org.apache.jena.riot.web.HttpNames;
import org.apache.jena.sparql.exec.http.Params;
import org.apache.jena.sparql.util.Convert;
import org.apache.jena.web.HttpSC;
import org.junit.jupiter.api.Test;

/** Operation by HTTP - test dispatch - lower level than TestSPARQLProtocol */
public class TestHttpOperations extends AbstractFusekiTest {

    @Test
    public void query_by_get_1() {
        String qs = Convert.encWWWForm("ASK{}");
        String u = serviceQuery()+"?query=" + qs;
        try (TypedInputStream in = HttpOp.httpGet(u)) {
            assertNotNull(in);
        }
    }

    @Test
    public void query_by_post_1() {
        //String url, String contentType, String content, String acceptType
        try (TypedInputStream in = HttpOp.httpPostStream(serviceQuery(),
                                                          WebContent.contentTypeSPARQLQuery, ofString("ASK{}"),
                                                          "*")) {
            assertNotNull(in);
        }
    }

    @Test
    public void query_by_post_2() {
        String qs = Convert.encWWWForm("ASK{}");
        String u = serviceQuery()+"?query=" + qs;
        try (TypedInputStream in = HttpOp.httpPostStream(u)) {
            assertNotNull(in);
        }
    }

    @Test
    public void query_by_form_1() {
        Params params = Params.create().add("query", "ASK{}");
        try (TypedInputStream in = HttpOp.httpPostForm(serviceQuery(), params, "*") ) {
            assertNotNull(in);
        }
    }

    @Test
    public void query_by_form_2() {
        Params params = Params.create().add("foobar", "ASK{}");    // Wrong.
        assertThrows(HttpException.class, ()->{
            try (TypedInputStream in = HttpOp.httpPostForm(serviceQuery(), params, "*") ) {
                assertNotNull(in);
            };
        });
    }

    @Test
    public void update_by_post_1() {
        HttpOp.httpPost(serviceUpdate(), WebContent.contentTypeSPARQLUpdate, ofString("INSERT DATA{}"));
    }

    // POST ?request= :: Not supported.
//    @Test
//    public void update_by_post_2() {
//        String us = Convert.encWWWForm("INSERT DATA {}");
//        String u = serviceUpdate+"?update=" + us;
//        try (TypedInputStream in = HttpOp.execHttpPostStream(u, null, null)) {
//            assertNotNull(in);
//        }
//    }

    @Test
    public void update_by_form_1() {
        Params params = Params.create().add("update", "INSERT DATA{}");
        try (TypedInputStream in = HttpOp.httpPostForm(serviceUpdate(), params, "*") ) {
            assertNotNull(in);
        }
    }

    @Test
    public void update_by_form_2() {
        Params params = Params.create().add("query", "INSERT DATA{}");  // Wrong paramater
            assertThrows(HttpException.class, ()->{
                try (TypedInputStream in = HttpOp.httpPostForm(serviceUpdate(), params, "*") ) {
                    assertNotNull(in);
                }
            });
    }

    // ---- Dataset direct, with content type.

    @Test
    public void ds_fetch_by_get_1() {
        String u = databaseURL();
        try (TypedInputStream in = HttpOp.httpGet(u)) {
            assertNotNull(in);
        }
    }

    @Test
    public void ds_query_by_post_1() {
        String u = databaseURL();
        try (TypedInputStream in = HttpOp.httpPostStream(u, WebContent.contentTypeSPARQLQuery, ofString("ASK{}"), "*")) {
            assertNotNull(in);
        }
    }

    @Test
    public void ds_update_by_post_1() {
        String u = databaseURL();
        HttpOp.httpPost(u, WebContent.contentTypeSPARQLUpdate, ofString("INSERT DATA{}"));
    }

    // ---- Content-Encoding of the request

    @Test
    public void query_content_encoding_gzip() throws Exception {
        queryWithContentEncoding(WebContent.encodingGzip, GZIPOutputStream::new);
    }

    @Test
    public void query_content_encoding_deflate() throws Exception {
        queryWithContentEncoding(WebContent.encodingDeflate, DeflaterOutputStream::new);
    }

    private interface Encoder { OutputStream encode(OutputStream output) throws IOException; }

    private void queryWithContentEncoding(String contentEncoding, Encoder encoder) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try ( OutputStream out = encoder.encode(body) ) {
            out.write("ASK{}".getBytes(StandardCharsets.UTF_8));
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(serviceQuery()))
                .header(HttpNames.hContentType, WebContent.contentTypeSPARQLQuery)
                .header(HttpNames.hContentEncoding, contentEncoding)
                .POST(BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        HttpResponse<Void> response = HttpClient.newHttpClient().send(request, BodyHandlers.discarding());
        assertEquals(HttpSC.OK_200, response.statusCode());
    }
}
