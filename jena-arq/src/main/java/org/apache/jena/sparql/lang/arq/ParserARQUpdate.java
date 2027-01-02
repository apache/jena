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

package org.apache.jena.sparql.lang.arq;

import java.io.Reader;

import org.apache.jena.atlas.logging.Log;
import org.apache.jena.query.QueryException;
import org.apache.jena.query.QueryParseException;
import org.apache.jena.sparql.core.Prologue;
import org.apache.jena.sparql.lang.UpdateParser;
import org.apache.jena.sparql.lang.arq.javacc.ARQParser;
import org.apache.jena.sparql.modify.UpdateSink;
import org.apache.jena.update.UpdateException;

public class ParserARQUpdate extends UpdateParser {
    public ParserARQUpdate() {}

    @Override
    protected void executeParse(UpdateSink sink, Prologue prologue, Reader r) {
        ARQParser parser = null;
        try {
            parser = new ARQParser(r);
            parser.setUpdate(prologue, sink);
            parser.UpdateUnit();
        } catch (org.apache.jena.sparql.lang.arq.javacc.ParseException ex) {
            // The error is at the token after the last successfully consumed token.
            var errorToken = ex.currentToken.next != null ? ex.currentToken.next : ex.currentToken;
            throw new QueryParseException(ex.getMessage(), errorToken.beginLine, errorToken.beginColumn);
        } catch (org.apache.jena.sparql.lang.arq.javacc.TokenMgrError tErr) {
            // The cause is set when reading the input failed (see ARQCharStream).
            // An unchecked exception, such as a cancellation, is not a parse error.
            if ( tErr.getCause() instanceof RuntimeException ex )
                throw ex;
            // Last valid token : not the same as token error message - but this
            // should not happen
            int col = parser.token.endColumn;
            int line = parser.token.endLine;
            throw new QueryParseException(tErr.getMessage(), tErr.getCause(), line, col);
        } catch (QueryException | UpdateException ex) {
            throw ex;
        } catch (Error err) {
            // The token stream can throw errors.
            throw new QueryParseException(err.getMessage(), err, -1, -1);
        } catch (Throwable th) {
            Log.error(this, "Unexpected throwable: ", th);
            throw new UpdateException(th.getMessage(), th);
        }
    }
}
