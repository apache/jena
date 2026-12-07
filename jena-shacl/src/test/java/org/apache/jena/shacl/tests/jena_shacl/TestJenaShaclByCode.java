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

package org.apache.jena.shacl.tests.jena_shacl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.PrintStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import org.apache.jena.graph.Graph;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFParser;
import org.apache.jena.riot.RDFWriter;
import org.apache.jena.shacl.ShaclValidator;
import org.apache.jena.sparql.util.IsoMatcher;

public class TestJenaShaclByCode {
    static final String DIR = "src/test/files/local/other/";
    @Test public void sparql_vars_001() {
        execTest("sparql-vars-001",
                 DIR+"sparql-vars-001-data.ttl",
                 DIR+"sparql-vars-001-shape.ttl",
                 DIR+"sparql-vars-001-results.ttl");

    }

    private static Stream<Arguments> stringLengths() {
        return Stream.of(
                Arguments.of("\"\"", 0),
                Arguments.of("\"abc\"", 3),
                Arguments.of("\"홍길동\"", 3),
                Arguments.of("\"é\"", 1),
                Arguments.of("\"e\u0301\"", 2),
                Arguments.of("\"😀\"", 1),
                Arguments.of("\"𠮷\"", 1),
                Arguments.of("\"😀a\"", 2),
                Arguments.of("\"😀𠮷\"", 2),
                Arguments.of("\"😀\"@en", 1),
                Arguments.of("<urn:😀>", 5),
                Arguments.of("123", 3));
    }

    @ParameterizedTest
    @MethodSource("stringLengths")
    public void minLength_codePoints(String value, int length) {
        checkLength("minLength", length, value, true);
        checkLength("minLength", length + 1, value, false);
    }

    @ParameterizedTest
    @MethodSource("stringLengths")
    public void maxLength_codePoints(String value, int length) {
        checkLength("maxLength", length, value, true);
        if ( length > 0 )
            checkLength("maxLength", length - 1, value, false);
    }

    private void checkLength(String constraint, int limit, String value, boolean conforms) {
        String prefixes = """
                PREFIX sh: <http://www.w3.org/ns/shacl#>
                PREFIX ex: <http://example.org/>
                """;
        String shapesText = prefixes + """
                ex:NodeShape sh:targetNode %s ; sh:%s %d .
                ex:PropertyShape sh:targetNode ex:s ; sh:path ex:p ; sh:%s %d .
                """.formatted(value, constraint, limit, constraint, limit);
        Graph shapes = RDFParser.fromString(shapesText, Lang.TTL).toGraph();
        Graph data = RDFParser.fromString(prefixes + "ex:s ex:p " + value + " .", Lang.TTL).toGraph();
        var report = ShaclValidator.get().validate(shapes, data);
        assertEquals(conforms, report.conforms());
        assertEquals(conforms ? 0 : 2, report.getEntries().size());
    }

    private void execTest(String label, String datafile, String shapesfile, String expectedResults) {
        Graph data = load(datafile) ;
        Graph shapes = load(shapesfile) ;
        Graph expected = load(expectedResults);

        Graph actual = ShaclValidator.get().validate(shapes, data).getGraph();

        boolean checkResults = IsoMatcher.isomorphic(expected, actual);
        if ( ! checkResults ) {
            PrintStream out = System.out;
            out.println("==== Failure: "+label);
            if ( false ) {
                // Very verbose : enable for development/debugging!
                out.println("== Data:");
                write(out, data);
                out.println("== Shapes:");
                write(out, shapes);
            }
            out.println("== Expected:");
            write(out, expected);
            out.println("== Actual:");
            write(out, actual);
        }
        assertTrue(checkResults);
    }

    private Graph load(String file) {
        return RDFParser.source(file).toGraph();
    }

    private void write(PrintStream out, Graph graph) {
        RDFWriter.source(graph).lang(Lang.TTL).output(out);
    }

}
