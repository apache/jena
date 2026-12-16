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

import org.apache.jena.riot.RiotException;

/**
 * A JSON syntax error encountered while reading JSON-LD, carrying the location
 * of the error where the JSON parser provides one.
 * <p>
 * This insulates the rest of RIOT from the choice of JSON parser: the JSON-LD
 * JSON bridges ({@link JsonLD_Gson}, {@link JsonLD_JakartaJson}) translate their
 * parser's native syntax exception into this type.
 * </p>
 */
public class JsonLDParseException extends RiotException {

    /** Used when the JSON parser does not report a location. */
    public static final long NO_LOCATION = -1L;

    private final long line;
    private final long col;

    public JsonLDParseException(String message, long line, long col, Throwable cause) {
        super(message, cause);
        this.line = line;
        this.col = col;
    }

    /** Line number of the syntax error, or {@link #NO_LOCATION} if not known. */
    public long line() { return line; }

    /** Column number of the syntax error, or {@link #NO_LOCATION} if not known. */
    public long col() { return col; }
}
