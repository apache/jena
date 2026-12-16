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

package org.apache.jena.riot.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import org.apache.jena.datatypes.xsd.XSDDatatype;
import org.apache.jena.graph.Node;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.riot.RDFFormat;
import org.apache.jena.riot.RDFWriter;
import org.apache.jena.riot.system.jsonld.JsonLDParseException;
import org.apache.jena.riot.system.jsonld.JsonLD_Gson;
import org.apache.jena.riot.system.jsonld.JsonLD_JakartaJson;

/**
 * Tests for the JSON layer under JSON-LD 1.1.
 * <p>
 * Titanium 2.x has no JSON library of its own and represents JSON as plain
 * {@code Map}/{@code Collection}/{@code String}/{@code Number}/{@code Boolean}.
 * The cases here cover the ways that representation can be got subtly wrong:
 * both failed silently, producing wrong RDF rather than an error.
 * </p>
 */
public class TestJsonLD_Json {

    private static Model parse(String json) {
        Model model = ModelFactory.createDefaultModel();
        RDFDataMgr.read(model, new StringReader(json), null, Lang.JSONLD11);
        return model;
    }

    private static Node onlyObject(Model model) {
        var it = model.getGraph().find();
        Node object = it.next().getObject();
        assertFalse(it.hasNext(), "Expected exactly one triple");
        return object;
    }

    private static String write(Model model, RDFFormat format) {
        return RDFWriter.create().source(model).format(format).asString();
    }

    /*
     * Number typing. Titanium decides xsd:integer vs xsd:double from the Java type
     * of the number, and treats a Double as a double only at >= 1e21. A JSON parser
     * that yields Double or Long for every number silently converts 1.5 to
     * "1"^^xsd:integer.
     */

    @Test
    public void number_decimal_is_double() {
        Model model = parse("""
                { "@context": {"ex":"http://example/"}, "@id":"ex:s", "ex:p": 1.5 }
                """);
        Node object = onlyObject(model);
        assertEquals(XSDDatatype.XSDdouble.getURI(), object.getLiteralDatatypeURI());
        assertEquals(1.5d, Double.parseDouble(object.getLiteralLexicalForm()), 0d);
    }

    @Test
    public void number_integer_is_integer() {
        Model model = parse("""
                { "@context": {"ex":"http://example/"}, "@id":"ex:s", "ex:p": 1 }
                """);
        Node object = onlyObject(model);
        assertEquals(XSDDatatype.XSDinteger.getURI(), object.getLiteralDatatypeURI());
        assertEquals("1", object.getLiteralLexicalForm());
    }

    @Test
    public void number_long_fraction_is_double() {
        Model model = parse("""
                { "@context": {"ex":"http://example/"}, "@id":"ex:s", "ex:p": 3.14159 }
                """);
        Node object = onlyObject(model);
        assertEquals(XSDDatatype.XSDdouble.getURI(), object.getLiteralDatatypeURI());
        assertEquals(3.14159d, Double.parseDouble(object.getLiteralLexicalForm()), 0d);
    }

    /*
     * String escaping. A JSON writer that escapes HTML-significant characters
     * emits \\uXXXX for '<', '>', '&', '=' and '\''.
     */

    private static final String HTML_TEXT = "a <b> & c = 'd'";

    @Test
    public void string_html_characters_read() {
        Model model = parse("""
                { "@context": {"ex":"http://example/"}, "@id":"ex:s",
                  "ex:p": "a <b> & c = 'd'" }
                """);
        assertEquals(HTML_TEXT, onlyObject(model).getLiteralLexicalForm());
    }

    @Test
    public void string_html_characters_written_unescaped() {
        Model model = parse("""
                { "@context": {"ex":"http://example/"}, "@id":"ex:s",
                  "ex:p": "a <b> & c = 'd'" }
                """);
        for ( RDFFormat format : List.of(RDFFormat.JSONLD11_PRETTY,
                                         RDFFormat.JSONLD11_PLAIN,
                                         RDFFormat.JSONLD11_FLAT) ) {
            String output = write(model, format);
            assertTrue(output.contains(HTML_TEXT),
                       ()->"Escaped output for "+format+": "+output);
            assertFalse(output.contains("\\u003c"),
                        ()->"Escaped output for "+format+": "+output);
        }
    }

    /* Round trip through the writer and back. */

    @Test
    public void roundTrip_decimal_and_text() {
        String json = """
                { "@context": {"ex":"http://example/"}, "@id":"ex:s",
                  "ex:num": 1.5, "ex:int": 7, "ex:text": "a <b> & c = 'd'" }
                """;
        Model model1 = parse(json);
        for ( RDFFormat format : List.of(RDFFormat.JSONLD11_PRETTY,
                                         RDFFormat.JSONLD11_PLAIN,
                                         RDFFormat.JSONLD11_FLAT) ) {
            Model model2 = parse(write(model1, format));
            assertTrue(model1.isIsomorphicWith(model2),
                       ()->"Not isomorphic after round trip via "+format);
        }
    }

    /* The FLAT variant is written without indentation. */

    @Test
    public void write_flat_is_not_indented() {
        Model model = parse("""
                { "@context": {"ex":"http://example/"}, "@id":"ex:s", "ex:p": "abc" }
                """);
        String flat = write(model, RDFFormat.JSONLD11_FLAT);
        // One line, plus the terminating newline.
        assertEquals(1, flat.strip().lines().count(), ()->"Not flat: "+flat);
        String pretty = write(model, RDFFormat.JSONLD11_PRETTY);
        assertTrue(pretty.strip().lines().count() > 1, ()->"Not indented: "+pretty);
    }

    /*
     * The two JSON bridges must agree: JsonLD_JakartaJson is an alternative to the
     * GSON implementation that is used, and converts to and from the Jakarta tree
     * model. A partial conversion does not fail safely - unconverted values are
     * accepted by Titanium and then dropped.
     */

    private static final String DOC = """
            { "@context": { "ex": "http://example/" },
              "@id": "ex:s",
              "ex:int": 1, "ex:dec": 1.5, "ex:bool": true,
              "ex:text": "a <b> & c = 'd'",
              "ex:nullCxt": { "@context": null, "@id": "ex:x" },
              "ex:arr": [ 1, "two", false, { "@id": "ex:three" } ]
            }
            """;

    @Test
    public void bridges_parse_equal() {
        Object gson = JsonLD_Gson.parse(new StringReader(DOC));
        Object jakarta = JsonLD_JakartaJson.parse(new StringReader(DOC));
        assertEquals(gson, jakarta);
    }

    @Test
    public void bridges_numbers_are_bigDecimal() {
        for ( Object tree : List.of(JsonLD_Gson.parse(new StringReader(DOC)),
                                    JsonLD_JakartaJson.parse(new StringReader(DOC))) ) {
            Object value = ((Map<?, ?>)tree).get("ex:dec");
            assertTrue(value instanceof BigDecimal, ()->"Not a BigDecimal: "+value.getClass());
        }
    }

    @Test
    public void bridges_keep_json_null() {
        // "@context": null is meaningful in JSON-LD: it resets the context.
        for ( Object tree : List.of(JsonLD_Gson.parse(new StringReader(DOC)),
                                    JsonLD_JakartaJson.parse(new StringReader(DOC))) ) {
            Map<?, ?> nested = (Map<?, ?>)((Map<?, ?>)tree).get("ex:nullCxt");
            assertTrue(nested.containsKey("@context"));
            assertEquals(null, nested.get("@context"));
        }
    }

    @Test
    public void bridges_write_round_trip() {
        Object gson = JsonLD_Gson.parse(new StringReader(DOC));
        Object jakarta = JsonLD_JakartaJson.parse(new StringReader(DOC));
        for ( boolean indented : new boolean[] { false, true } ) {
            StringWriter outGson = new StringWriter();
            JsonLD_Gson.write(gson, outGson, indented);
            assertEquals(gson, JsonLD_Gson.parse(new StringReader(outGson.toString())));

            StringWriter outJakarta = new StringWriter();
            JsonLD_JakartaJson.write(jakarta, outJakarta, indented);
            assertEquals(jakarta, JsonLD_JakartaJson.parse(new StringReader(outJakarta.toString())));
        }
    }

    @Test
    public void bridges_report_syntax_error_location() {
        String bad = "{\n  \"@id\": \"ex:s\",\n  \"ex:p\" \"no colon\"\n}";
        JsonLDParseException exGson =
                assertThrows(JsonLDParseException.class, ()->JsonLD_Gson.parse(new StringReader(bad)));
        assertEquals(3, exGson.line());

        JsonLDParseException exJakarta =
                assertThrows(JsonLDParseException.class, ()->JsonLD_JakartaJson.parse(new StringReader(bad)));
        assertEquals(3, exJakarta.line());
    }
}
