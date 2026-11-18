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

package org.apache.jena.sparql.syntax;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import org.apache.jena.atlas.lib.StrUtils;
import org.apache.jena.atlas.logging.LogCtl;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.QueryParseException;
import org.apache.jena.query.Syntax;
import static org.apache.jena.query.Syntax.*;
import org.apache.jena.sparql.lang.QueryParserBase;
import org.apache.jena.update.UpdateFactory;
import org.slf4j.Logger;

/**
 * Query parsing is primarily tested by the scripts in the test suite.
 * This class adds a few tests that are more conveniently done
 * in code rather than scripts.
 */
public class TestQueryParser {
    private static final Logger loggerSPARQL = QueryParserBase.parserLog;

    private static void silent(Runnable action) {
        LogCtl.withLevel(loggerSPARQL, "fatal", action);
    }

    // These are  U+0001F46A 👪 - FAMILY
    // As surrogate pair: 0xD83D 0xDC6A

    @Test
    public void syntax_unicode_raw_uri() {
        testParse("SELECT * { <http://example/👪> ?p ?o}");
    }

    @Test
    public void syntax_unicode_raw_string() {
        testParse("SELECT * { ?s ?p '👪'}");
    }

    // Single backslash so a Java string escape, surrogate in the string.
    @Test
    public void syntax_unicode_raw_surrogate_uri() {
        QueryParseException ex = assertThrows(QueryParseException.class, ()->testParse("SELECT * { <http://example/\uD83D> ?p ?o}"));
        assertTrue(ex.getMessage().contains("surrogate"));
    }

    @Test
    public void syntax_unicode_raw_surrogate_string() {
        QueryParseException ex = assertThrows(QueryParseException.class, ()->testParse("SELECT * { ?s ?p '\uDC6A' }"));
        assertTrue(ex.getMessage().contains("surrogate"));
    }

    // Double backslash so the query string has an escape in it.
    @Test
    public void syntax_unicode_escaped_surrogate_uri() {
        QueryParseException ex = assertThrows(QueryParseException.class, ()->testParse("SELECT * { <http://example/\\uD83D> ?p ?o}"));
        boolean check = StrUtils.containsIgnoreCase(ex.getMessage(), "surrogate");
        assertTrue(check);
    }

    @Test
    public void syntax_unicode_escaped_surrogate_strings() {
        QueryParseException ex = assertThrows(QueryParseException.class, ()->testParse("SELECT * { ?s ?p '\\uD83D'}"));
        boolean check = StrUtils.containsIgnoreCase(ex.getMessage(), "surrogate");
        assertTrue(check);
    }

    @Test
    public void syntax_unicode_surrogate_pair_by_unicode_escape() {
//        // Allow - because Java strings may have surrogate pairs so we allow them in unicode escapes if paired.
//        testParse("SELECT * { ?s ?p '\\uD801\\uDC37'}");
        QueryParseException ex = assertThrows(QueryParseException.class,  ()->testParse("SELECT * { ?s ?p '\\uD801\\uDC37'}"));
        assertTrue(ex.getMessage().contains("Surrogate"));
    }

    private static void testParse(String string) {
        QueryFactory.create(string, syntaxSPARQL_12);
        QueryFactory.create(string, syntaxARQ);
    }

    @Test public void syntax_uri_brackets_1() {
        testParseIRIs("<http://example/#[]>");
    }

    @Test public void syntax_uri_brackets_2() {
        testParseIRIs("<http://example/abc[]>");
    }

    @Test public void syntax_uri_brackets_3() {
        testParseIRIs("<http://[::1]/abc>");
    }

    @Test
    public void syntax_uri_brace_1() {
        assertThrows(QueryParseException.class, ()->testParseIRIs("<http://example/{}>"));
    }

    @Test public void syntax_uri_brace_2() {
        assertThrows(QueryParseException.class, ()->testParseIRIs("<http://example/#{}>"));
    }

    @Test
    public void syntax_uri_space_1() {
        assertThrows(QueryParseException.class, ()->testParseIRIs("<http://example/abc def>"));
    }

    @Test
    public void syntax_uri_space_2() {
        assertThrows(QueryParseException.class, ()->testParseIRIs("<http://example/abc?q= def>"));
    }

    @Test
    public void syntax_uri_space_3() {
        assertThrows(QueryParseException.class, ()->testParseIRIs("< http://example/abc>"));
    }

    @Test
    public void syntax_uri_space_4() {
        assertThrows(QueryParseException.class, ()->testParseIRIs("<http://example/abc >"));
    }

    // GH-4481: a comment after "(" or "[" containing a bracket must not be taken as NIL or ANON.
    @Test public void syntax_comment_paren_in_open_paren() {
        testParse("""
            SELECT * { BIND(   # a (comment)
            1 AS ?x) }
            """);
    }

    @Test public void syntax_comment_close_paren_in_open_paren() {
        testParse("""
            SELECT * { BIND(   # a ) comment
            1 AS ?x) }
            """);
    }

    @Test public void syntax_comment_open_paren_in_open_paren() {
        testParse("""
            SELECT * { BIND(   # a ( comment
            1 AS ?x) }
            """);
    }

    @Test public void syntax_comment_bracket_in_open_bracket() {
        testParse("""
            SELECT * { ?s ?p [ # see [x]
            ?q ?o ] }
            """);
    }

    @Test public void syntax_comment_close_bracket_in_open_bracket() {
        testParse("""
            SELECT * { ?s ?p [ # see ]
            ?q ?o ] }
            """);
    }

    @Test public void syntax_comment_open_bracket_in_open_bracket() {
        testParse("""
            SELECT * { ?s ?p [ # see [
            ?q ?o ] }
            """);
    }

    // NIL and ANON with a comment still work.
    @Test public void syntax_nil_with_comment() {
        testParse("""
            SELECT * { ?s ?p ( # comment (x)
            ) }
            """);
    }

    @Test public void syntax_anon_with_comment() {
        testParse("""
            SELECT * { ?s ?p [ # comment [x]
            ] }
            """);
    }

    @Test public void syntax_delete_data_comment() {
        UpdateFactory.create("""
            DELETE # DATA is gone
            WHERE { ?s ?p ?o }
            """, syntaxARQ);
    }

    // The comment contains "DATA {" and the keyword DATA follows on the next line.
    @Test public void syntax_delete_data_comment_data() {
        UpdateFactory.create("""
            DELETE # DATA {
            DATA {}
            """, syntaxARQ);
    }

    // Test that a URI string can be used in Turtle data
    // and in SPARQL in the same way.
    private static void testParseIRIs(String string) {
        silent(()->QueryFactory.create("SELECT * { "+string+" a <http://example/TYPE> }"));
    }

    // GH-4484: The line/column of a QueryParseException must match the
    // position reported in the exception message, i.e. the position of the
    // offending token, not that of the last successfully parsed token.
    // The error token ("}") is deliberately on a different line from the
    // last good token ("?p" / "<x:p>").

    private static final String badQuery  = """
            SELECT * WHERE {
              ?s ?p
            }""";
    private static final String badUpdate = """
            INSERT DATA {
              <x:s> <x:p>
            }""";

    @Test public void parse_error_position_query_sparql10() { testQueryErrorPosition(syntaxSPARQL_10); }
    @Test public void parse_error_position_query_sparql11() { testQueryErrorPosition(syntaxSPARQL_11); }
    @Test public void parse_error_position_query_sparql12() { testQueryErrorPosition(syntaxSPARQL_12); }
    @Test public void parse_error_position_query_arq()      { testQueryErrorPosition(syntaxARQ); }

    @Test public void parse_error_position_update_sparql11() { testUpdateErrorPosition(syntaxSPARQL_11); }
    @Test public void parse_error_position_update_sparql12() { testUpdateErrorPosition(syntaxSPARQL_12); }
    @Test public void parse_error_position_update_arq()      { testUpdateErrorPosition(syntaxARQ); }

    private static void testQueryErrorPosition(Syntax syntax) {
        QueryParseException ex = assertThrows(QueryParseException.class,
                                              ()->silent(()->QueryFactory.create(badQuery, syntax)));
        checkErrorPosition(ex, 3, 1);
    }

    private static void testUpdateErrorPosition(Syntax syntax) {
        QueryParseException ex = assertThrows(QueryParseException.class,
                                              ()->silent(()->UpdateFactory.create(badUpdate, syntax)));
        checkErrorPosition(ex, 3, 1);
    }

    private static final Pattern positionInMessage = Pattern.compile("line (\\d+), column (\\d+)");

    private static void checkErrorPosition(QueryParseException ex, int expectedLine, int expectedColumn) {
        Matcher m = positionInMessage.matcher(ex.getMessage());
        assertTrue(m.find(), ()->"No position in message: "+ex.getMessage());
        int msgLine = Integer.parseInt(m.group(1));
        int msgColumn = Integer.parseInt(m.group(2));
        // Consistent with the message.
        assertEquals(msgLine, ex.getLine(), "Line differs from message");
        assertEquals(msgColumn, ex.getColumn(), "Column differs from message");
        // And at the expected place.
        assertEquals(expectedLine, ex.getLine(), "Line");
        assertEquals(expectedColumn, ex.getColumn(), "Column");
    }
}
