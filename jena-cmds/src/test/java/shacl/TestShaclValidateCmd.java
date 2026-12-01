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

package shacl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.apache.jena.atlas.lib.IRILib;

public class TestShaclValidateCmd {

    private static final String DIR = "testing/shacl/";

    private record RunResult(int exitCode, String stdout) {}

    private static RunResult runValidate(String... args) {
        PrintStream origOut = System.out;
        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        try ( PrintStream ps = new PrintStream(outBytes, true, StandardCharsets.UTF_8) ) {
            System.setOut(ps);
            int rc = new shacl_validate(args).mainRun(false, false);
            return new RunResult(rc, outBytes.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(origOut);
        }
    }

    @Test
    public void validate_positional_path_with_spaces() {
        String relPath = DIR + "dir with space/my shapes.ttl";
        String absPath = Path.of(relPath).toAbsolutePath().toString();

        for ( String path : List.of(relPath, absPath) ) {
            RunResult res = runValidate("--text", path);
            assertEquals(0, res.exitCode(), () -> "Failed for path: " + path);
            assertTrue(res.stdout().contains("Conforms"), () -> "Unexpected output for " + path + ":\n" + res.stdout());
        }
    }

    @Test
    public void validate_shapes_and_data_paths_with_spaces() {
        String shapesRel = DIR + "dir with space/shapes only.ttl";
        String dataRel = DIR + "dir with space/my data.ttl";
        String shapesAbs = Path.of(shapesRel).toAbsolutePath().toString();
        String dataAbs = Path.of(dataRel).toAbsolutePath().toString();

        for ( List<String> pair : List.of(List.of(shapesRel, dataRel), List.of(shapesAbs, dataAbs)) ) {
            RunResult res = runValidate("--text", "--shapes", pair.get(0), "--data", pair.get(1));
            assertEquals(0, res.exitCode());
            assertTrue(res.stdout().contains("minCount[1]"), () -> "Unexpected output:\n" + res.stdout());
        }
    }

    @Test
    public void validate_file_uri_with_percent_encoding() {
        String fileURI = IRILib.filenameToIRI(DIR + "dir with space/my shapes.ttl");
        RunResult res = runValidate("--text", fileURI);
        assertEquals(0, res.exitCode());
        assertTrue(res.stdout().contains("Conforms"), () -> "Unexpected output:\n" + res.stdout());
    }
}
