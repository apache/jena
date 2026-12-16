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

package org.apache.jena.riot.writer;

import static org.apache.jena.atlas.lib.Lib.equalsOrNulls;

import java.io.IOException;
import java.io.OutputStream;
import java.io.Writer;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.apicatalog.jsonld.JsonLd;
import com.apicatalog.jsonld.JsonLdException;
import com.apicatalog.jsonld.Options;
import com.apicatalog.jsonld.lang.Keywords;

import org.apache.jena.atlas.logging.FmtLog;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFFormat;
import org.apache.jena.riot.RDFFormatVariant;
import org.apache.jena.riot.WriterDatasetRIOT;
import org.apache.jena.riot.system.PrefixMap;
import org.apache.jena.riot.system.jsonld.JenaToTitanium;
import org.apache.jena.riot.system.jsonld.JsonLD_Gson;
import org.apache.jena.riot.system.jsonld.TitaniumJsonLdOptions;
import org.apache.jena.shared.JenaException;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.util.Context;

public class JsonLD11Writer implements WriterDatasetRIOT {

    private final RDFFormat format;

    public JsonLD11Writer(RDFFormat format) {
        this.format = format;
    }

    @Override
    public void write(OutputStream outputStream, DatasetGraph datasetGraph, PrefixMap prefixMap, String baseURI, Context context) {
        Objects.requireNonNull(outputStream);
        Objects.requireNonNull(datasetGraph);
        write$(outputStream, null, datasetGraph, baseURI, context);
    }

    @Override
    public void write(Writer out, DatasetGraph datasetGraph, PrefixMap prefixMap, String baseURI, Context context) {
        Objects.requireNonNull(out);
        Objects.requireNonNull(datasetGraph);
        write$(null, out, datasetGraph, baseURI, context);
    }

    @Override
    public Lang getLang() {
        return format.getLang();
    }

    private void write$(OutputStream output, Writer writer, DatasetGraph dsg, String baseURI, Context context) {
        try {
            Options opts = TitaniumJsonLdOptions.get(baseURI, context);
            Collection<?> array = JenaToTitanium.convert(dsg, opts);

            RDFFormatVariant variant = format.getVariant();
            Object writeThis;
            boolean indented = true;

            // Choose algorithms
            if ( equalsOrNulls(variant, RDFFormat.PRETTY) ) {
                writeThis = writePretty(array, dsg);
            } else if ( variant == null || equalsOrNulls(variant, RDFFormat.PLAIN) ) {
                writeThis = writePlain(array, dsg);
            } else if ( equalsOrNulls(variant, RDFFormat.FLAT) ) {
                writeThis = writePlain(array, dsg);
                indented = false;
            } else {
                writeThis = writePretty(array, dsg);
            }

            if ( writeThis == null ) {
                FmtLog.error(this.getClass(), "Nothing to write");
                return;
            }

            if ( ! ( writeThis instanceof Map ) ) {
                FmtLog.warn(this.getClass(), "Output is not a JSON object (%s)", writeThis.getClass().getSimpleName());
            }

            writeJson(writeThis, output, writer, indented);
        } catch (Throwable ex) {
            throw new JenaException("Exception while writing JSON-LD 1.1", ex);
        }
    }

    // Plain - no @context.
    private Object writePlain(Collection<?> array, DatasetGraph dsg) throws JsonLdException {
        Map<String, Object> writeRdf = new LinkedHashMap<>();
        writeRdf.put(Keywords.GRAPH, array);
        return writeRdf;
    }

    private Object writePretty(Collection<?> array, DatasetGraph dsg) throws JsonLdException {
        Options options = Options.create();
        // Native types.
        // This looses information -- xsd:int becomes xsd:integer, xsd:double becomes xsd:decimal
        //   options.useNativeTypes(true);
        options.rdfStar(true);

        // Build context
        Map<String, Object> cxt = new LinkedHashMap<>();
        // Do not add @version. JSON-LD 1.0 processors would reject any input even if it is OK for JSON-LD 1.0.
        //cxt.put(Keywords.VERSION, "1.1");
        dsg.prefixes().forEach((k, v) -> {
            if ( ! k.isEmpty() )
                cxt.put(k, v);
        });
        String vocab = dsg.prefixes().get("");
        if ( vocab != null )
            cxt.put(Keywords.VOCAB, vocab);

        Map<String, Object> context = cxt;

        // Object to write.
        Map<String, Object> writeRdf = new LinkedHashMap<>();
        writeRdf.put(Keywords.CONTEXT, context);
        writeRdf.put(Keywords.GRAPH, array);

        // Compaction.
//        // Non-absolute URIs.
//        if ( dsg.prefixes().containsPrefix("") )
//            options.base(dsg.prefixes().get(""));
        // JSON Object to output
        return JsonLd.compact(writeRdf, context, options);
    }

    private void writeJson(Object json, OutputStream output, Writer writer, boolean indented) throws IOException {
        // GSON
        if ( output != null )
            JsonLD_Gson.write(json, output, indented);
        else
            JsonLD_Gson.write(json, writer, indented);
        // Always terminate the output with a newline, including for FLAT.
        finishWrite(output, writer, true);
    }

    private void finishWrite(OutputStream output, Writer writer, boolean outputNL) throws IOException {
        if ( output != null ) {
            if (outputNL) output.write('\n');
            output.flush();
        } else {
            if (outputNL) writer.write("\n");
            writer.flush();
        }
    }
}
