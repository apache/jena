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

import java.util.Collection;
import java.util.Map;

import com.apicatalog.jsonld.Document;
import com.apicatalog.jsonld.JsonLd;
import com.apicatalog.jsonld.JsonLdException;
import com.apicatalog.jsonld.Options;
import com.apicatalog.jsonld.tordf.JsonLdToQuads.QuadConsumer;

import org.apache.jena.datatypes.RDFDatatype;
import org.apache.jena.datatypes.TypeMapper;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.Triple;
import org.apache.jena.riot.RiotException;
import org.apache.jena.riot.system.ParserProfile;
import org.apache.jena.riot.system.StreamRDF;
import org.apache.jena.sparql.core.Quad;

public class TitaniumToJena {

    /**
     * Translates a parsed JSON-LD document to a {@link StreamRDF}. The document is
     * the representation used by Titanium JSON-LD: a {@code Map} for a JSON object,
     * a {@code Collection} for a JSON array, as produced by {@link JsonLD_Gson}.
     */
    @SuppressWarnings("unchecked")
    public static void convert(Object json, Options opts, StreamRDF output, ParserProfile profile) throws JsonLdException {
        QuadConsumer consumer = new JsonLDToStreamRDF(output, profile);
        if ( json instanceof Map )
            JsonLd.toRdf((Map<String, ?>)json, consumer, opts);
        else if ( json instanceof Collection )
            JsonLd.toRdf((Collection<?>)json, consumer, opts);
        else
            throw new RiotException("JSON-LD document is not a JSON object or array: "
                                    + (json == null ? "null" : json.getClass().getName()));
    }

    /** Translates a Titanium document to a {@link StreamRDF}  **/
    public static void convert(Document document, Options opts, StreamRDF output, ParserProfile profile) throws JsonLdException {
        QuadConsumer consumer = new JsonLDToStreamRDF(output, profile);
        JsonLd.toRdf(document, consumer, opts);
    }

    static class JsonLDToStreamRDF implements QuadConsumer {
        private static final long line = -1L;
        private static final long col = -1L;

        private final StreamRDF output;
        private final ParserProfile profile;

        JsonLDToStreamRDF(StreamRDF output, ParserProfile profile) {
            this.output = output;
            this.profile = profile;
        }

        @Override
        public void quad(String subject, String predicate, String object,
                         String datatype, String language, String direction,
                         String graph) {
            Node g = (graph == null) ? null : convertToNode(graph);
            Node s = convertToNode(subject);
            Node p = convertToNode(predicate);
            Node o;

            if ( isLiteral(datatype, language, direction) )
                o = convertToLiteral(object, datatype, language, direction);
            else
                o = convertToNode(object);

            if ( g == null )
                output.triple(Triple.create(s, p, o));
            else
                output.quad(Quad.create(g, s, p, o));
        }

        private Node convertToNode(String str) {
            if ( isBlank(str) ) {
                str = str.substring(2); // Remove "_:"
                return profile.getFactorRDF().createBlankNode(str);
            }
            str = profile.resolveIRI(str, line, col);
            return profile.createURI(str, line, col);
        }

        private Node convertToLiteral(String lexical, String datatypeURI, String language, String direction) {
            if ( isLangString(datatypeURI, language, direction) )
                return profile.createLangLiteral(lexical, language, line, col);
            if ( isDirLangString(datatypeURI, language, direction) )
                return profile.createLangDirLiteral(lexical, language, direction, line, col);
            RDFDatatype dType = TypeMapper.getInstance().getSafeTypeByName(datatypeURI) ;
            return profile.createTypedLiteral(lexical, dType, line, col);
        }

        /*
         * Titanium 2.x removed the RdfQuadConsumer static helpers that classified a
         * quad's object term. These are those tests, unchanged.
         */

        private static boolean isLiteral(String datatype, String language, String direction) {
            return datatype != null;
        }

        private static boolean isLangString(String datatype, String language, String direction) {
            return datatype != null && language != null && direction == null;
        }

        private static boolean isDirLangString(String datatype, String language, String direction) {
            return datatype != null && language != null && direction != null;
        }

        private static boolean isBlank(String resource) {
            return resource != null && resource.startsWith("_:");
        }
    }
}
