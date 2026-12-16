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

package org.apache.jena.riot.lang;

import static org.apache.jena.riot.Lang.JSONLD11;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.Map;

import com.apicatalog.jsonld.Document;
import com.apicatalog.jsonld.Options;
import com.apicatalog.jsonld.loader.CacheLoader;
import com.apicatalog.jsonld.loader.DocumentLoader;
import com.apicatalog.jsonld.loader.LoaderException;
import com.apicatalog.web.media.MediaType;

import org.junit.jupiter.api.Test;

import org.apache.jena.riot.RDFParser;
import org.apache.jena.riot.RDFParserBuilder;
import org.apache.jena.riot.system.StreamRDF;
import org.apache.jena.riot.system.StreamRDFLib;
import org.apache.jena.sparql.util.Context;

public class TestLangJsonLD_DocLoader {

    // Triggers the document loader.
    private static final String CONTENT = "{ \"@context\": \"http://unused/\" }";

    @Test
    public void testGetJsonLdOptions() {
        TestDocumentLoader loader = new TestDocumentLoader();
        Context context = setupContext(loader, false);

        StreamRDF sink = StreamRDFLib.sinkNull();
        RDFParser parser = RDFParserBuilder.create()
                .context(context)
                .lang(JSONLD11)
                .fromString(CONTENT)
                .build();
        parser.parse(sink);

        int count1 = loader.COUNTER;

        // By observation, it's actually called twice
        assertTrue(count1 >= 1 , ()->"Custom DocumentLoader wasn't called to handle loading");

        parser.parse(sink);
        int count2 = loader.COUNTER;
        assertTrue(count2 > count1 , ()->"Custom DocumentLoader wasn't called during second parser run");
    }

    @Test
    public void testGetJsonLdOptionsWithCache() {
        TestDocumentLoader loader = new TestDocumentLoader();
        Context context = setupContext(loader, true);

        StreamRDF sink = StreamRDFLib.sinkNull();
        RDFParser parser = RDFParserBuilder.create()
                .context(context)
                .lang(JSONLD11)
                .fromString(CONTENT)
                .build();

        parser.parse(sink);
        int count1 = loader.COUNTER;

        assertEquals(1, count1, ()->"Custom DocumentLoader wasn't called to handle loading");

        parser.parse(sink);
        int count2 = loader.COUNTER;

        assertTrue(count2 == count1 , ()->"Custom DocumentCache wasn't used during second parser run");
    }

    private final Context setupContext(TestDocumentLoader docLoader, boolean withCache) {
        Options opts = Options.create();

        // Titanium 2.x: the document cache is a DocumentLoader wrapper
        // (CacheLoader), not a field of the options.
        DocumentLoader loader = withCache
                ? CacheLoader.create(docLoader, 256)
                : docLoader;
        opts.loader(loader);

        Context context = new Context();
        context.set(LangJSONLD11.JSONLD_OPTIONS, opts);
        return context;
    }

    private final static class TestDocumentLoader implements DocumentLoader {

        public int COUNTER = 0;

        @Override
        public Document loadDocument(URI url, DocumentLoader.Options options) throws LoaderException {
            COUNTER++;
            // Return a minimally empty JSON-LD document.
            // Titanium 2.x content is plain Map/Collection.
            Map<String, Object> obj = Map.of("@context", Map.of());
            return new Document(url, obj, MediaType.JSON_LD, null, null);
        }
    }
}
