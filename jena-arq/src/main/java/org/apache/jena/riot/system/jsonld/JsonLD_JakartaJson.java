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
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.apicatalog.jsonld.Document;

import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonStructure;
import jakarta.json.JsonValue;
import jakarta.json.JsonWriter;
import jakarta.json.JsonWriterFactory;
import jakarta.json.stream.JsonGenerator;
import jakarta.json.stream.JsonParsingException;

import org.apache.jena.riot.RiotException;

/**
 * JSON parsing and writing for JSON-LD 1.1, implemented with Jakarta JSON
 * (JSON-P). An alternative to {@link JsonLD_Gson}, which is the implementation
 * currently used; sites that select between the two are marked {@code // GSON}.
 * <p>
 * Titanium JSON-LD 2.x represents JSON as plain {@link Map}, {@link Collection},
 * {@code String}, {@code Number} and {@code Boolean}. The Jakarta JSON tree model
 * is a different representation, so this class converts between the two, in full
 * and to the leaves, in both directions.
 * </p>
 * <p>
 * A partial conversion does not fail safely. {@code JsonObject} implements
 * {@code Map<String,JsonValue>}, so an unconverted or partly converted tree
 * satisfies Titanium's {@code instanceof Map} check and is accepted: a wrapped
 * {@literal @context} raises "An invalid term definition has been detected",
 * while wrapped leaf values are <em>silently dropped</em>, yielding an empty
 * graph with only a warning logged. Hence the conversion here is unconditional
 * rather than selective.
 * </p>
 *
 * @see JsonLD_Gson
 */
public class JsonLD_JakartaJson {

    private static final Map<String, ?> configIndented = Map.of(JsonGenerator.PRETTY_PRINTING, true);
    private static final Map<String, ?> configFlat = Map.of();

    private static final JsonWriterFactory factoryIndented = Json.createWriterFactory(configIndented);
    private static final JsonWriterFactory factoryFlat = Json.createWriterFactory(configFlat);

    private static JsonWriterFactory factory(boolean indented) {
        return indented ? factoryIndented : factoryFlat;
    }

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
        try ( JsonReader reader = Json.createReader(input) ) {
            return toJava(reader.read());
        } catch (JsonParsingException ex) {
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
        JsonValue jsonValue = toJakarta(json);
        if ( !(jsonValue instanceof JsonStructure jsonStructure) )
            throw new RiotException("Not a JSON object or array: " + json);
        // JsonWriter.close is the documented way to finish writing; it does not
        // close the underlying Writer beyond flushing it.
        try (JsonWriter jsonWriter = factory(indented).createWriter(output)) {
            jsonWriter.write(jsonStructure);
        }
        try {
            output.flush();
        } catch (IOException ex) {
            throw new RiotException("IOException writing JSON-LD", ex);
        }
    }

    /* Jakarta JSON tree -> plain Java, to the leaves. */
    private static Object toJava(JsonValue jsonValue) {
        if ( jsonValue == null )
            return null;
        switch (jsonValue.getValueType()) {
            case OBJECT -> {
                // LinkedHashMap: JSON-LD processing is order-sensitive when
                // Options.ordered is false, so preserve document order.
                Map<String, Object> map = new LinkedHashMap<>();
                jsonValue.asJsonObject().forEach((k, v) -> map.put(k, toJava(v)));
                return map;
            }
            case ARRAY -> {
                List<Object> list = new ArrayList<>();
                jsonValue.asJsonArray().forEach(v -> list.add(toJava(v)));
                return list;
            }
            case STRING -> {
                return ((JsonString)jsonValue).getString();
            }
            case NUMBER -> {
                // BigDecimal, for the same reason GSON is configured with
                // ToNumberPolicy.BIG_DECIMAL: Titanium decides xsd:integer vs
                // xsd:double from the Java type, and a Double counts as a double
                // only at >= 1e21, so 1.5 would become "1"^^xsd:integer.
                return ((JsonNumber)jsonValue).bigDecimalValue();
            }
            case TRUE -> {
                return Boolean.TRUE;
            }
            case FALSE -> {
                return Boolean.FALSE;
            }
            case NULL -> {
                // "@context": null is meaningful in JSON-LD; keep the entry.
                return null;
            }
        }
        throw new RiotException("Unrecognized JSON value type: " + jsonValue.getValueType());
    }

    /* Plain Java -> Jakarta JSON tree, to the leaves. */
    private static JsonValue toJakarta(Object object) {
        if ( object == null )
            return JsonValue.NULL;
        if ( object instanceof Map<?, ?> map ) {
            JsonObjectBuilder builder = Json.createObjectBuilder();
            map.forEach((k, v) -> builder.add(k.toString(), toJakarta(v)));
            return builder.build();
        }
        if ( object instanceof Collection<?> collection ) {
            JsonArrayBuilder builder = Json.createArrayBuilder();
            collection.forEach(v -> builder.add(toJakarta(v)));
            return builder.build();
        }
        if ( object instanceof String str )
            return Json.createValue(str);
        if ( object instanceof Boolean bool )
            return bool ? JsonValue.TRUE : JsonValue.FALSE;
        if ( object instanceof Number number )
            return toJakartaNumber(number);
        throw new RiotException("Not a JSON value: " + object.getClass().getName());
    }

    private static JsonValue toJakartaNumber(Number number) {
        if ( number instanceof BigDecimal bigDecimal )
            return Json.createValue(bigDecimal);
        if ( number instanceof BigInteger bigInteger )
            return Json.createValue(bigInteger);
        if ( number instanceof Integer || number instanceof Short || number instanceof Byte )
            return Json.createValue(number.intValue());
        if ( number instanceof Long )
            return Json.createValue(number.longValue());
        if ( number instanceof Double || number instanceof Float )
            return Json.createValue(number.doubleValue());
        return Json.createValue(new BigDecimal(number.toString()));
    }

    /** Jakarta JSON reports the error location directly. */
    private static JsonLDParseException parseException(JsonParsingException ex) {
        long line = JsonLDParseException.NO_LOCATION;
        long col = JsonLDParseException.NO_LOCATION;
        if ( ex.getLocation() != null ) {
            line = ex.getLocation().getLineNumber();
            col = ex.getLocation().getColumnNumber();
        }
        return new JsonLDParseException(ex.getMessage(), line, col, ex);
    }
}
