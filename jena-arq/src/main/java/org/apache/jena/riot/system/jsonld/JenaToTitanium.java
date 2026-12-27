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

import com.apicatalog.jsonld.JsonLd;
import com.apicatalog.jsonld.JsonLdException;
import com.apicatalog.jsonld.Options;
import com.apicatalog.jsonld.fromrdf.QuadsToJsonLd;

import org.apache.jena.graph.Node;
import org.apache.jena.shared.JenaException;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.core.Quad;

public class JenaToTitanium {

    static class JenaTitaniumException extends JenaException {
        JenaTitaniumException(String msg) { super(msg); }
        JenaTitaniumException(String msg, Throwable cause)   { super(msg, cause) ; }
    }

    /**
     * Translates a Jena {@link DatasetGraph} to a JSON-LD document in expanded form.
     * <p>
     * The result is the representation used by Titanium JSON-LD: a {@code Collection}
     * of JSON objects, each a {@code Map}.
     * </p>
     **/
    public static Collection<?> convert(DatasetGraph dataset, Options opts) throws JsonLdException {
        QuadsToJsonLd consumer = JsonLd.fromRdf(opts)
                .mode(JsonLd.Version.V1_1);
        dataset.stream().forEach( quad->{
            String s = resource(quad.getSubject());
            String p = resource(quad.getPredicate());
            String g = resourceGraphName(quad.getGraph());
            Node obj = quad.getObject();

            // Titanium 2.x: quad() is void and does not throw; a literal parsing
            // failure is recorded and retrieved with error(), checked below.
            if ( obj.isURI() || obj.isBlank() ) {
                String o = resource(obj);
                consumer.quad(s, p, o, null, null, null, g);
            } else if ( obj.isLiteral() ) {
                String lex = obj.getLiteralLexicalForm();
                String datatype = obj.getLiteralDatatypeURI();
                String lang = obj.getLiteralLanguage();
                if ( lang.isEmpty() )
                    lang = null;
                String dir = null;
                if ( obj.getLiteralBaseDirection() != null )
                    dir = obj.getLiteralBaseDirection().toString();
                consumer.quad(s, p, lex, datatype, lang, dir, g);
            } else if  ( obj.isTripleTerm() ) {
                throw new JenaTitaniumException("Triple terms not supported for JSON-LD");
            } else {
                throw new JenaTitaniumException("Encountered unexpected term: "+obj);
            }
        });

        JsonLdException error = consumer.error();
        if ( error != null )
            throw new JenaTitaniumException("Exception while translating to JSON-LD", error);

        return consumer.toJsonLd();
    }

    private static String resourceGraphName(Node gn) {
        if ( gn == null || Quad.isDefaultGraph(gn) )
            return null;
        return resource(gn);
    }

    private static String resource(Node term) {
        if ( term.isBlank() )
            return "_:"+term.getBlankNodeLabel();
        if ( term.isURI() )
            return term.getURI();
        throw new JenaTitaniumException("Not a URI or a blank node");
    }

}
