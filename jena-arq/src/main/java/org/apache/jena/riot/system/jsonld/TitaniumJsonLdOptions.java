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

package org.apache.jena.riot.system.jsonld;

import java.net.URI;

import com.apicatalog.jsonld.Document;
import com.apicatalog.jsonld.Options;
import com.apicatalog.jsonld.loader.CacheLoader;
import com.apicatalog.jsonld.loader.DocumentLoader;
import com.apicatalog.jsonld.loader.FileLoader;
import com.apicatalog.jsonld.loader.HttpLoader;
import com.apicatalog.jsonld.loader.SchemeRouter;

import org.apache.jena.sparql.SystemARQ;
import org.apache.jena.sparql.util.Context;
import org.apache.jena.sparql.util.Symbol;

/**
 * Get the (jsonld) options from the jena context if exists or create default
 */
public class TitaniumJsonLdOptions {

    private static final String SYMBOLS_NS = "http://jena.apache.org/riot/jsonld#";
    /**
     * value: the option object expected by JsonLdProcessor (instance of {@link Options})
     */
    public static final Symbol JSONLD_OPTIONS = SystemARQ.allocSymbol(SYMBOLS_NS, "options");

    /**
     * Size of the remote document cache. Titanium 1.x cached parsed contexts in
     * {@code JsonLdOptions} (an LRU of 256); 2.x has no context cache and offers
     * document-level caching through {@link CacheLoader} instead.
     */
    private static final int cacheSize = 256;

    /**
     * Titanium 2.x has no built-in document loader, because it has no JSON parser
     * of its own: with no loader set, resolving a remote {@literal @context} fails
     * with "Document loader is null". This is the replacement for the Titanium 1.x
     * {@code SchemeRouter.defaultInstance()}, routing the same schemes.
     */
    private static DocumentLoader defaultLoader = createDefaultLoader();

    private static DocumentLoader createDefaultLoader() {
        // GSON
        Document.ContentReader contentReader = JsonLD_Gson.contentReader();
        HttpLoader httpLoader = HttpLoader.create(contentReader);
        FileLoader fileLoader = FileLoader.create(contentReader);
        DocumentLoader router = SchemeRouter.builder()
                .route("http", httpLoader)
                .route("https", httpLoader)
                .route("file", fileLoader)
                .build();
        return CacheLoader.create(router, cacheSize);
    }

    /** The document loader used when the Jena context does not provide one. */
    public static DocumentLoader defaultDocumentLoader() {
        return defaultLoader;
    }

    public static Options get(String baseURI, Context jenaContext) {
        Options opts = jenaContext.get(JSONLD_OPTIONS);
        // Copy: the options in the Jena context are shared across parser runs, so
        // setting the base URI on them directly would leak between parses.
        opts = ( opts == null ) ? Options.create() : Options.copyOf(opts);
        if ( opts.loader() == null )
            opts.loader(defaultLoader);
        if ( baseURI != null )
            opts.base(URI.create(baseURI));
        return opts;
    }
}
