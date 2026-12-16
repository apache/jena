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

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.apicatalog.jsonld.Document;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.ToNumberPolicy;

import org.apache.jena.riot.RiotException;

/**
 * JSON parsing and writing for JSON-LD 1.1, implemented with GSON.
 * <p>
 * Titanium JSON-LD 2.x has no JSON library of its own: it represents JSON as
 * plain {@link java.util.Map}, {@link java.util.Collection}, {@code String},
 * {@code Number} and {@code Boolean}, and the caller supplies the parser and the
 * serializer. GSON deserializes directly into that representation, so no
 * conversion step is needed in either direction.
 * </p>
 * <p>
 * {@link JsonLD_JakartaJson} is an alternative implementation of the same
 * operations. Sites that select between them are marked {@code // GSON}.
 * </p>
 *
 * @see JsonLD_JakartaJson
 */
public class JsonLD_Gson {

    /*
     * Two settings below are required for correctness, not preference.
     *
     * ToNumberPolicy.BIG_DECIMAL: Titanium decides xsd:integer vs xsd:double from
     * the Java type of the number, and treats a Double as a double only at >= 1e21.
     * With GSON's default (DOUBLE) or LONG_OR_DOUBLE, the JSON number 1.5 is
     * converted to "1"^^xsd:integer.
     *
     * disableHtmlEscaping: GSON by default escapes '<', '>', '&', '=' and '\'' as
     * \\uXXXX inside string values.
     *
     * serializeNulls: GSON by default omits map entries with a null value. A JSON
     * null is meaningful in JSON-LD ("@context": null resets the context), and
     * parsing keeps such entries, so writing must keep them too.
     */
    private static Gson create(boolean indented) {
        GsonBuilder builder = new GsonBuilder()
                .setObjectToNumberStrategy(ToNumberPolicy.BIG_DECIMAL)
                .disableHtmlEscaping()
                .serializeNulls();
        if ( indented )
            builder.setPrettyPrinting();
        return builder.create();
    }

    private static final Gson gsonFlat = create(false);
    private static final Gson gsonIndented = create(true);

    private static Gson gson(boolean indented) {
        return indented ? gsonIndented : gsonFlat;
    }

    /** GSON reports the error location in the exception message only. */
    private static final Pattern locationPattern = Pattern.compile("at line (\\d+) column (\\d+)");

    /**
     * Parse JSON, returning the representation used by Titanium JSON-LD: a
     * {@code Map} for a JSON object, a {@code Collection} for a JSON array.
     *
     * @throws JsonLDParseException if the input is not well-formed JSON.
     */
    public static Object parse(InputStream input) {
        return parse(new InputStreamReader(input, StandardCharsets.UTF_8));
    }

    /**
     * Parse JSON, returning the representation used by Titanium JSON-LD: a
     * {@code Map} for a JSON object, a {@code Collection} for a JSON array.
     *
     * @throws JsonLDParseException if the input is not well-formed JSON.
     */
    public static Object parse(Reader input) {
        try {
            return gsonFlat.fromJson(input, Object.class);
        } catch (JsonParseException ex) {
            throw parseException(ex);
        }
    }

    /**
     * A {@link com.apicatalog.jsonld.Document.ContentReader} for use by Titanium document loaders.
     * Titanium 2.x has no built-in document loader because it has no parser.
     */
    public static Document.ContentReader contentReader() {
        return (mediaType, reader) -> parse(reader);
    }

    /** Write JSON, in UTF-8. Does not close the output. */
    public static void write(Object json, OutputStream output, boolean indented) {
        Writer writer = new OutputStreamWriter(output, StandardCharsets.UTF_8);
        write(json, writer, indented);
    }

    /** Write JSON. Does not close the output. */
    public static void write(Object json, Writer output, boolean indented) {
        try {
            gson(indented).toJson(json, output);
            output.flush();
        } catch (IOException ex) {
            throw new RiotException("IOException writing JSON-LD", ex);
        }
    }

    /**
     * Translate a GSON syntax exception, recovering the location from the message
     * text. GSON has no accessor for the line and column.
     */
    private static JsonLDParseException parseException(JsonParseException ex) {
        long line = JsonLDParseException.NO_LOCATION;
        long col = JsonLDParseException.NO_LOCATION;
        for ( Throwable th = ex ; th != null ; th = th.getCause() ) {
            String message = th.getMessage();
            if ( message == null )
                continue;
            Matcher matcher = locationPattern.matcher(message);
            if ( matcher.find() ) {
                line = Long.parseLong(matcher.group(1));
                col = Long.parseLong(matcher.group(2));
                break;
            }
        }
        return new JsonLDParseException(ex.getMessage(), line, col, ex);
    }
}
