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

package org.apache.jena.sparql.exec;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.apache.jena.query.ARQ;
import org.apache.jena.sparql.algebra.Table;
import org.apache.jena.sparql.core.DatasetGraphFactory;
import org.apache.jena.sparql.sse.SSE;

/** Miscellaneous tests, e.g. from reports. */
public class TestQueryExecution {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void cast_integer_to_string(boolean optimize) {
        // GH-4600, GH-4298
        String query = """
            PREFIX xsd: <http://www.w3.org/2001/XMLSchema#>
            SELECT ?v (STR(?v) AS ?str) (xsd:string(?v) AS ?cast)
                      (xsd:string(?v + 0) AS ?castAfterAdd)
                      (xsd:string(?fromString) AS ?castAfterWhitespace)
            WHERE {
                VALUES ?v { "+08"^^xsd:integer "-045"^^xsd:integer "00"^^xsd:integer }
                BIND(xsd:integer(CONCAT(" \\t", STR(?v), "\\r\\n ")) AS ?fromString)
            }
            ORDER BY ?v
            """;

        Table expected = SSE.parseTable("""
            (table
                (vars ?v ?str ?cast ?castAfterAdd ?castAfterWhitespace)
                (row (?v "-045"^^xsd:integer) (?str "-045") (?cast "-45") (?castAfterAdd "-45") (?castAfterWhitespace "-45"))
                (row (?v "00"^^xsd:integer) (?str "00") (?cast "0") (?castAfterAdd "0") (?castAfterWhitespace "0"))
                (row (?v "+08"^^xsd:integer) (?str "+08") (?cast "8") (?castAfterAdd "8") (?castAfterWhitespace "8"))
            )
            """);
        Table actual = QueryExec.dataset(DatasetGraphFactory.empty())
                .query(query)
                .set(ARQ.optimization, optimize)
                .table();
        assertEquals(expected, actual);
    }

    @Test public void lateral_with_join() {
        // GH-2896 LATERAL
        String qsReport = """
            SELECT * {
                BIND( 'x' AS ?xIn )
                LATERAL {
                    VALUES ?x { 1 }
                    { SELECT ?xIn ?xOut { BIND(?xIn AS ?xOut) } }
                }
            }
            """;

        Table expected = SSE.parseTable("(table (row (?xIn 'x') (?x 1) (?xOut 'x') ) )");
        Table actual = QueryExec.dataset(DatasetGraphFactory.empty()).query(qsReport).table();
        assertEquals(expected, actual);
    }

    @Test public void lateral_with_nesting() {
        // GH-2924
        String qsReport = """
            SELECT * {
                BIND(1 AS ?s)
                LATERAL {
                    BIND(?s AS ?x)
                    LATERAL {
                        BIND(?s AS ?y)
                    }
                }
            }
            """;

        Table expected = SSE.parseTable("(table (row (?s 1) (?x 1) (?y 1) ) )");
        Table actual = QueryExec.dataset(DatasetGraphFactory.empty()).query(qsReport).table();
        assertEquals(expected, actual);
    }
}
