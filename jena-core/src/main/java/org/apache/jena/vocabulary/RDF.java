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

package org.apache.jena.vocabulary;

import org.apache.jena.datatypes.RDFDatatype;
import org.apache.jena.datatypes.xsd.impl.RDFDirLangString;
import org.apache.jena.datatypes.xsd.impl.RDFLangString;
import org.apache.jena.datatypes.xsd.impl.RDFhtml;
import org.apache.jena.datatypes.xsd.impl.RDFjson;
import org.apache.jena.datatypes.xsd.impl.XMLLiteralType;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.TextDirection;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.ResourceFactory;

/**
 * Vocabulary definition for the standard RDF.
 * See <a href="http://www.w3.org/1999/02/22-rdf-syntax-ns#">RDF schema (turtle)</a>.
 */
public class RDF {

    /**
     * The namespace of the vocabulary as a string
     */
    public static final String uri = "http://www.w3.org/1999/02/22-rdf-syntax-ns#";

    /**
     * returns the URI for this schema
     *
     * @return the URI for this schema
     */
    public static String getURI() {
        return uri;
    }

    protected static Resource resource(String local) {
        return ResourceFactory.createResource(uri + local);
    }

    protected static Property property(String local) {
        return ResourceFactory.createProperty(uri, local);
    }

    public static final Resource    Alt             = Init.Alt();
    public static final Resource    Bag             = Init.Bag();
    public static final Resource    Property        = Init.Property();
    public static Property li(int i) {
        return property("_" + i);
    }
    public static final Resource    Seq             = Init.Seq();
    public static final Resource    Statement       = Init.Statement();
    public static final Resource    List            = Init.List();
    public static final Resource    nil             = Init.nil();

    public static final Property    first           = Init.first();
    public static final Property    rest            = Init.rest();
    public static final Property    subject         = Init.subject();
    public static final Property    predicate       = Init.predicate();
    public static final Property    object          = Init.object();
    public static final Property    type            = Init.type();
    public static final Property    value           = Init.value();
    public static final Property    reifies         = Init.reifies();

    public static final Resource    langString      = Init.langString();

    // Casses
    // RDF 1.1 - rdf:HTML
    public static final Resource    HTML            = Init.HTML();
    // rdf:XMLLiteral
    public static final Resource    xmlLiteral      = Init.xmlLiteral();
    //  // RDF 1.2 - rdf:JSON
    public static final Resource    JSON            = Init.JSON();

    // Datatypes
    // RDF 1.1 - rdf:HTML datatype
    public static final RDFDatatype dtRDFHTML       = Init.dtRDFHTML();
    // RDF 1.1 - the datatypes of language strings
    public static final RDFDatatype dtLangString    = Init.dtLangString();
    // RDF 1.2 - the datatypes of language strings with base direction
    public static final RDFDatatype dtDirLangString = Init.dtDirLangString();
    // rdf:XMLLiteral
    public static final RDFDatatype dtXMLLiteral    = Init.dtXMLLiteral();
    // RDF 1.2 - rdf:JSON datatype
    public static final RDFDatatype dtRDFJSON       = Init.dtRDFJSON();

    // JSON-LD: rdfs:comment "A class representing a compound literal."
    public static final Resource CompoundLiteral    = Init.CompoundLiteral();

    /**
     * This property is used explicitly in facet restrictions.
     * Also, it can be used as a literal type
     * (e.g., {@code 'test'^^rdf:PlainLiteral}) in old ontologies based on RDF-1.0
     *
     * @see <a href="https://www.w3.org/TR/rdf-plain-literal">rdf:PlainLiteral: A Datatype for RDF Plain Literals (Second Edition)</a>
     */
    public static final Resource    PlainLiteral    = Init.PlainLiteral();

    /**
     * This property is used in facet restrictions.
     * The facet {@code rdf:langRange} can be used to refer to a subset of strings containing the language tag.
     *
     * @see <a href="https://www.w3.org/TR/rdf-plain-literal/#langRange">rdf:langRange</a>
     */
    public static final Property    langRange       = Init.langRange();

    // rdfs:comment "The language component of a CompoundLiteral."
    public static final Property    language        = Init.language();

    // rdfs:comment "The base direction component of a CompoundLiteral."
    public static final Property    direction       = Init.direction();

    /**
     * RDF constants as functions or access to known compile time constants.
     * This ensures the RDF class can initialize safely.
     */
    private static class Init {
        static Resource Alt()                { return resource( "Alt" ); }
        static Resource Bag()                { return resource( "Bag" ); }

        static Resource Property()           { return resource( "Property" ); }
        static Resource Seq()                { return resource( "Seq" ); }
        static Resource Statement()          { return resource( "Statement" ); }
        static Resource List()               { return resource( "List" ); }
        static Resource nil()                { return resource( "nil" ); }
        static Resource PlainLiteral()       { return resource("PlainLiteral"); }
        static Property first()              { return property( "first" ); }
        static Property rest()               { return property( "rest" ); }
        static Property subject()            { return property( "subject" ); }
        static Property predicate()          { return property( "predicate" ); }
        static Property object()             { return property( "object" ); }
        static Property type()               { return property( "type" ); }
        static Property value()              { return property( "value" ); }
        static Property reifies()            { return property("reifies"); }
        static Property langRange()          { return property( "langRange" ); }

        static Resource langString()         { return ResourceFactory.createResource(dtLangString().getURI()); }
        static Resource dirLangString()      { return ResourceFactory.createResource(dtDirLangString().getURI()); }

        // The constant "ltr" (left to right)
        static String dirLTR()               { return TextDirection.LTR.direction(); }
        // The constant "rtl" (right to left)
        static String dirRTL()               { return TextDirection.RTL.direction(); }

        static Resource HTML()               { return ResourceFactory.createResource(dtRDFHTML().getURI()); }
        static Resource xmlLiteral()         { return ResourceFactory.createResource(dtXMLLiteral().getURI()); }
        static Resource JSON()               { return ResourceFactory.createResource(dtRDFJSON().getURI()) ; }

        static Resource CompoundLiteral()    { return resource( "CompoundLiteral" ); }
        static Property language()           { return property( "language" ); }
        static Property direction()          { return property( "direction" ); }

        static RDFDatatype dtLangString()    { return RDFLangString.rdfLangString; }
        static RDFDatatype dtDirLangString() { return RDFDirLangString.rdfDirLangString; }
        static RDFDatatype dtXMLLiteral()    { return XMLLiteralType.rdfXMLLiteral; }
        static RDFDatatype dtRDFJSON()       { return RDFjson.rdfJSON; }
        static RDFDatatype dtRDFHTML()       { return RDFhtml.rdfHTML; }
    }

    /**
     * The main items of RDF vocabulary, but at the Node level, parked inside a nested
     * class so that there's a simple way to refer to them.
     */
    @SuppressWarnings("hiding")
    public static final class Nodes
    {
        public static final Node Alt            = Init.Alt().asNode();
        public static final Node Bag            = Init.Bag().asNode();
        public static final Node Property       = Init.Property().asNode();
        public static final Node Seq            = Init.Seq().asNode();
        public static Node li(int i)            { return RDF.li(i).asNode(); }
        public static final Node Statement      = Init.Statement().asNode();
        public static final Node List           = Init.List().asNode();
        public static final Node nil            = Init.nil().asNode();
        public static final Node CompoundLiteral = Init.CompoundLiteral().asNode();
        public static final Node first          = Init.first().asNode();
        public static final Node rest           = Init.rest().asNode();
        public static final Node subject        = Init.subject().asNode();
        public static final Node predicate      = Init.predicate().asNode();
        public static final Node object         = Init.object().asNode();
        public static final Node type           = Init.type().asNode();
        public static final Node value          = Init.value().asNode();
        public static final Node langString     = Init.langString().asNode();
        public static final Node dirLangString  = Init.dirLangString().asNode();
        public static final Node xmlLiteral     = Init.xmlLiteral().asNode();
        public static final Node HTML           = Init.HTML().asNode();
        // Added to the RDF namespace December 2019
        // https://lists.w3.org/Archives/Public/semantic-web/2019Dec/0027.html
        public static final Node JSON           = Init.JSON().asNode();
        public static final Node langRange      = Init.langRange().asNode();
        public static final Node language       = Init.language().asNode();
        public static final Node direction      = Init.direction().asNode();
        public static final Node PlainLiteral   = Init.PlainLiteral().asNode();
        public static final Node reifies        = Init.reifies().asNode();
    }
}
