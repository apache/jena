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

package org.apache.jena.riot.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import org.apache.jena.riot.RDFParser;
import org.apache.jena.riot.RiotParseException;
import org.apache.jena.riot.lang.turtlejcc.TurtleJCC;
import org.apache.jena.riot.system.ErrorHandler;
import org.apache.jena.riot.system.StreamRDFLib;

/**
 * GH-4484: Line and column of a parse error from the JavaCC Turtle parser
 * ({@link TurtleJCC}) must match the position reported in the JavaCC message,
 * i.e. the offending token, not the last successfully parsed token.
 */
public class TestTurtleJCCParseErrors {

    // The error token "." is on a different line from the last good token ":p".
    private static final String badTurtle = """
            PREFIX : <http://example/>
            :s :p
            .""";

    /** Records the position given to the error handler; does not throw. */
    private static class RecordingErrorHandler implements ErrorHandler {
        long line = -99;
        long col = -99;
        @Override public void warning(String message, long line, long col) {}
        @Override public void error(String message, long line, long col) { this.line = line; this.col = col; }
        @Override public void fatal(String message, long line, long col) {}
    }

    private static final Pattern positionInMessage = Pattern.compile("line (\\d+), column (\\d+)");

    @Test
    public void parse_error_position_turtle_jcc() {
        RecordingErrorHandler errorHandler = new RecordingErrorHandler();
        RiotParseException ex = assertThrows(RiotParseException.class,
                                             ()->RDFParser.fromString(badTurtle, TurtleJCC.TTLJCC)
                                                          .errorHandler(errorHandler)
                                                          .parse(StreamRDFLib.sinkNull()));

        Matcher m = positionInMessage.matcher(ex.getOriginalMessage());
        assertTrue(m.find(), ()->"No position in message: "+ex.getOriginalMessage());
        long msgLine = Long.parseLong(m.group(1));
        long msgColumn = Long.parseLong(m.group(2));

        // Exception consistent with the message.
        assertEquals(msgLine, ex.getLine(), "Exception line differs from message");
        assertEquals(msgColumn, ex.getCol(), "Exception column differs from message");
        // Error handler given the same position.
        assertEquals(msgLine, errorHandler.line, "Error handler line differs from message");
        assertEquals(msgColumn, errorHandler.col, "Error handler column differs from message");
        // And at the expected place.
        assertEquals(3, ex.getLine(), "Line");
        assertEquals(1, ex.getCol(), "Column");
    }
}
