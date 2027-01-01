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

package org.apache.jena.atlas.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.EOFException;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;

import org.apache.jena.atlas.RuntimeIOException;
import org.junit.jupiter.api.Test;

public class TestCharStreamBuffered {

    @Test
    public void read_to_end() {
        CharStreamBuffered stream = new CharStreamBuffered(new StringReader("abc"), 2);
        assertEquals('a', stream.advance());
        assertEquals('b', stream.advance());
        assertEquals('c', stream.advance());
        assertEquals(IO.EOF, stream.advance());
        assertEquals(IO.EOF, stream.advance());
    }

    @Test
    public void read_IOException() {
        readThenException(new IOException("Test"));
    }

    // EOFException is input that stops too early. It is not the normal end of input.
    @Test
    public void read_EOFException() {
        readThenException(new EOFException("Test"));
    }

    private static void readThenException(IOException exception) {
        // Calls to read(char[]): "ab", then the exception.
        Reader reader = new StringReader("ab") {
            @Override
            public int read(char[] cbuf) throws IOException {
                int n = super.read(cbuf);
                if ( n < 0 )
                    throw exception;
                return n;
            }
        };
        CharStreamBuffered stream = new CharStreamBuffered(reader, 2);
        assertEquals('a', stream.advance());
        assertEquals('b', stream.advance());
        RuntimeIOException ex = assertThrows(RuntimeIOException.class, stream::advance);
        assertSame(exception, ex.getCause());
    }
}
