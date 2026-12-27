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

import java.io.InputStream;
import java.io.Reader;
import java.util.Collection;
import java.util.Map;
import java.util.function.BiConsumer;

import com.apicatalog.jsonld.JsonLdException;
import com.apicatalog.jsonld.Options;
import com.apicatalog.jsonld.lang.Keywords;

import org.apache.jena.atlas.logging.Log;
import org.apache.jena.atlas.web.ContentType;
import org.apache.jena.irix.IRIs;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.ReaderRIOT;
import org.apache.jena.riot.RiotException;
import org.apache.jena.riot.system.ErrorHandler;
import org.apache.jena.riot.system.ParserProfile;
import org.apache.jena.riot.system.StreamRDF;
import org.apache.jena.riot.system.jsonld.JsonLDParseException;
import org.apache.jena.riot.system.jsonld.JsonLD_Gson;
import org.apache.jena.riot.system.jsonld.TitaniumJsonLdOptions;
import org.apache.jena.riot.system.jsonld.TitaniumToJena;
import org.apache.jena.sparql.SystemARQ;
import org.apache.jena.sparql.util.Context;
import org.apache.jena.sparql.util.Symbol;

/**
 * JSON-LD 1.1 {@link ReaderRIOT}.
 */
public class LangJSONLD11 implements ReaderRIOT {
    private final ErrorHandler errorHandler;
    private final ParserProfile profile;

    private static final String SYMBOLS_NS = "http://jena.apache.org/riot/jsonld#";
    /**
     * value: the option object expected by JsonLdProcessor (instance of {@link Options})
     */
    public static final Symbol JSONLD_OPTIONS = SystemARQ.allocSymbol(SYMBOLS_NS, "options");

    public LangJSONLD11(Lang language, ParserProfile profile, ErrorHandler errorHandler) {
        this.profile = profile;
        this.errorHandler = errorHandler;
    }

    @Override
    public void read(InputStream input, String baseURI, ContentType ct, StreamRDF output, Context context) {
        try {
            // GSON
            Object json = JsonLD_Gson.parse(input);
            read(json, baseURI, output, context);
        } catch (JsonLDParseException ex) {
            handleParseException(ex);
        } catch (JsonLdException ex) {
            handleJsonLdException(ex);
        } catch (Exception ex) {
            errorHandler.error(ex.getMessage(), -1, -1);
            throw new RiotException(ex);
        }
    }

    @Override
    public void read(Reader in, String baseURI, ContentType ct, StreamRDF output, Context context) {
        try {
            // GSON
            Object json = JsonLD_Gson.parse(in);
            read(json, baseURI, output, context);
        } catch (JsonLDParseException ex) {
            handleParseException(ex);
        } catch (JsonLdException ex) {
            handleJsonLdException(ex);
        } catch (Exception ex) {
            errorHandler.error(ex.getMessage(), -1, -1);
            throw new RiotException(ex);
        }
    }

    /** A JSON syntax error, which carries a location. */
    private void handleParseException(JsonLDParseException ex) {
        errorHandler.error(ex.getMessage(), ex.line(), ex.col());
        throw ex;
    }

    private void handleJsonLdException(JsonLdException ex) {
        Throwable cause = ex.getCause();

        if ( cause instanceof JsonLDParseException exp ) {
            // Bad JSON in a document loaded while processing, e.g. a remote @context.
            errorHandler.error(ex.getMessage(), exp.line(), exp.col());
        } else if ( cause instanceof JsonLdException ex2 ) {
            // Avoid seemingly circular causes.
            if ( ex != ex2 )
                errorHandler.error(ex2.getMessage(), -1, -1);
        }
        throw new RiotException(ex);
    }

    /**
     * Read a parsed JSON-LD document: the representation used by Titanium JSON-LD,
     * a {@code Map} for a JSON object or a {@code Collection} for a JSON array.
     */
    private void read(Object json, String baseURI, StreamRDF output, Context context) throws JsonLdException {
        // JSON-LD to RDF
        Options opts = TitaniumJsonLdOptions.get(baseURI, context);
        extractPrefixes(json, output::prefix);
        TitaniumToJena.convert(json, opts, output, profile);
    }

    /**
     * JSON-LD does not define prefixes.
     * <p>
     * The use of "prefix:localname" happens for any definition of "prefix" in the
     * {@literal @context} even if intended for a URI e.g. a property.
     * </p>
     * <p>
     * We could extract any {"key" : "value"} from the context but we add a
     * pragmatic filter to to see if the URI value ends in "#", "/" or ":" (for
     * "urn:" and "did:" cases).
     * </p>
     * <p>
     * In addition, {@literal @vocab} becomes prefix "".
     * </p>
     * <p>
     * The code assumes the structure is well-formed - it passed JSON parsing.
     * </p>
     */
    private static void extractPrefixes(Object json, BiConsumer<String, String> action) {
        try {
            if ( json == null )
                return;
            extractPrefixesValue(json, action);
        } catch (Throwable ex) {
            Log.warn(LangJSONLD11.class, "Unexpected problem while extracting prefixes: " + ex.getMessage(), ex);
        }
    }

    /**
     * <a href="https://www.w3.org/TR/json-ld11/#graph-objects">JSON-LD 1.1 section 9.4 Graph Objects</a>.
     */
    private static void extractPrefixesValue(Object json, BiConsumer<String, String> action) {
        if ( json instanceof Collection<?> jsonArray )
            extractPrefixesArray(jsonArray, action);
        else if ( json instanceof Map<?, ?> jsonObject )
            extractPrefixesObject(jsonObject, action);
    }

    private static void extractPrefixesArray(Collection<?> jsonArray, BiConsumer<String, String> action) {
        jsonArray.forEach(jv -> extractPrefixesValue(jv, action));
    }

    /**
    * <a href="https://www.w3.org/TR/json-ld11/#graph-objects">JSON-LD 1.1 section 9.4 Graph Objects</a>.
    */
    private static void extractPrefixesObject(Map<?, ?> jsonObject, BiConsumer<String, String> action) {
        Object contextValue = jsonObject.get(Keywords.CONTEXT);
        if ( contextValue == null )
            return;
        // If the graph object contains the @context key, its value MUST be null, an IRI reference, a context definition, or an array composed of any of these.
        // Assuming the contextValue is valid (Titanium parses it later).
        if ( contextValue instanceof Collection<?> contextArray )
            extractPrefixesContextArray(contextArray, action);
        else if ( contextValue instanceof Map<?, ?> contextDefinition )
            extractPrefixesContextDefinition(contextDefinition, action);
        // else URI or null.
    }

    // @context [ ]
    private static void extractPrefixesContextArray(Collection<?> jsonArray, BiConsumer<String, String> action) {
        jsonArray.forEach(cxtArrayEntry -> {
            if ( cxtArrayEntry instanceof Map<?, ?> contextDefinition )
                extractPrefixesContextDefinition(contextDefinition, action);
            // else URI or null.
        });
    }

    /**
     * Extract prefixes from a context definition.
     * <p>
     * "A context definition defines a local context in a node object."
     */
    private static void extractPrefixesContextDefinition(Map<?, ?> jCxt, BiConsumer<String, String> action) {
        // Assume the local context is valid.
        jCxt.forEach((k, jValue) -> {
            // "@vocab" : "uri"
            // "shortName" : "uri"
            // "shortName" : { "@type":"@id" , "@id": "uri" } -- presumed to be a single property aliases, not a prefix.
            if ( !(jValue instanceof String uri) )
                return;
            String key = k.toString();
            String prefix = key;
            if (Keywords.VOCAB.equals(key))
                prefix = "";
            else if (key.startsWith("@"))
                // Keyword, not @vocab.
                return;
            // Pragmatic filter: URI ends in "#" or "/" or ":"
            if (uri.endsWith("#") || uri.endsWith("/") || uri.endsWith(":")) {
                if ( IRIs.check(uri) )
                    action.accept(prefix, uri);
                return;
            }
        });
    }
}
