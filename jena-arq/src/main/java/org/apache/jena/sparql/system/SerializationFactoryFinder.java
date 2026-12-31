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

package org.apache.jena.sparql.system;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.Iterator;

import org.apache.jena.atlas.data.SerializationFactory;
import org.apache.jena.atlas.iterator.Iter;
import org.apache.jena.atlas.lib.Sink;
import org.apache.jena.graph.Triple;
import org.apache.jena.riot.system.StreamRowRDF;
import org.apache.jena.riot.thrift.IteratorThriftRDF;
import org.apache.jena.riot.thrift.StreamRDF2Thrift;
import org.apache.jena.riot.thrift.TRDF;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.binding.BindingInputStream;
import org.apache.jena.sparql.engine.binding.BindingOutputStream;
import org.apache.thrift.protocol.TProtocol;

public class SerializationFactoryFinder {
    public static SerializationFactory<Binding> bindingSerializationFactory() {
        return new SerializationFactory<Binding>() {
            @Override
            public Sink<Binding> createSerializer(OutputStream out) {
                return new BindingOutputStream(out);
            }

            @Override
            public Iterator<Binding> createDeserializer(InputStream in) {
                return new BindingInputStream(in);
            }
        };
    }

    public static SerializationFactory<Triple> tripleSerializationFactory() {
        return new SerializationFactory<Triple>() {
            @Override
            public Sink<Triple> createSerializer(OutputStream out) {
                StreamRDF2Thrift stream = new StreamRDF2Thrift(out, false);
                stream.start();
                return new Sink<Triple>() {
                    @Override
                    public void send(Triple item) {
                        stream.triple(item);
                    }

                    @Override
                    public void flush() {
                        stream.flush();
                    }

                    @Override
                    public void close() {
                        stream.finish();
                    }
                };
            }

            @Override
            public Iterator<Triple> createDeserializer(InputStream in) {
                TProtocol protocol = TRDF.protocol(in);
                IteratorThriftRDF iter = new IteratorThriftRDF(protocol);
                return Iter.map(iter, StreamRowRDF::getTriple);
            }
        };
    }
}
