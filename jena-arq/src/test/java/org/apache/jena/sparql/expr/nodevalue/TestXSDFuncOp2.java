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

package org.apache.jena.sparql.expr.nodevalue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import org.apache.jena.graph.NodeFactory;
import org.apache.jena.sparql.expr.ExprEvalException;
import org.apache.jena.sparql.expr.NodeValue;

public class TestXSDFuncOp2 {

    /** Text substituted for a group reference that is out of range. */
    private static final String X = "";

    @Test public void strReplace_no_marker() {
        testPrepareReplacmentString(null, 2, null);
        testPrepareReplacmentString("", 2, "");
        testPrepareReplacmentString("abc", 2, "abc");
    }

    @Test public void strReplace_in_range() {
        testPrepareReplacmentString("ab$1c", 2, "ab$1c");
        testPrepareReplacmentString("ab$2c", 2, "ab$2c");
        testPrepareReplacmentString("$0", 0, "$0");
        testPrepareReplacmentString("$9", 9, "$9");
        testPrepareReplacmentString("$1$2", 2, "$1$2");
    }

    @Test public void strReplace_out_of_range() {
        testPrepareReplacmentString("ab$3c", 2, "ab"+X+"c");
        testPrepareReplacmentString("$3", 2, X);
        testPrepareReplacmentString("$1", 0, X);
        testPrepareReplacmentString("$9", 8, X);
        testPrepareReplacmentString("ab$3c$4d", 2, "ab"+X+"c"+X+"d");
        testPrepareReplacmentString("$3$4", 2, X+X);
        testPrepareReplacmentString("$1$2$3", 1, "$1"+X+X);
    }

    // The second digit is literal text, in range and out of range.
    @Test public void strReplace_second_digit() {
        testPrepareReplacmentString("$12", 2, "$12");
        testPrepareReplacmentString("$34", 2, X+"4");
    }

    // An escaped marker is left alone, whether in range or not.
    @Test public void strReplace_escaped_marker() {
        testPrepareReplacmentString("ab\\$1c", 2, "ab\\$1c");
        testPrepareReplacmentString("ab\\$3c", 2, "ab\\$3c");
        testPrepareReplacmentString("\\$3$3", 2, "\\$3"+X);
        testPrepareReplacmentString("$3\\$3", 2, X+"\\$3");
        testPrepareReplacmentString("\\$", 2, "\\$");
    }

    // An escaped backslash, then a live marker.
    @Test public void strReplace_escaped_backslash() {
        testPrepareReplacmentString("a\\\\$3", 2, "a\\\\"+X);
        testPrepareReplacmentString("a\\\\\\$3", 2, "a\\\\\\$3");
        testPrepareReplacmentString("\\\\", 2, "\\\\");
    }

    // A '$' must be followed by a digit.
    @Test public void strReplace_bad_marker() {
        testPrepareReplacementStringError("a$xb", 2);
        testPrepareReplacementStringError("a${1}b", 2);
    }

    // Trailing '$', with no group number.
    @Test public void strReplace_bad_marker_at_end() {
        testPrepareReplacementStringError("ab$", 2);
        testPrepareReplacementStringError("$", 2);
    }

    // A backslash must be followed by '$' or '\'.
    @Test public void strReplace_bad_escape() {
        testPrepareReplacementStringError("a\\b$3", 2);
        testPrepareReplacementStringError("\\n$1", 2);
        testPrepareReplacementStringError("\\0$1", 2);
        testPrepareReplacementStringError("a\\\\\\c$1", 2); // \-\-\-c
    }

    // Trailing backslash, with nothing to escape.
    @Test public void strReplace_bad_escape_at_end() {
        testPrepareReplacementStringError("$1\\", 2);
        testPrepareReplacementStringError("ab$1\\", 2);
    }

    // No '$' in the string, but a backslash: the escape is still checked.
    @Test public void strReplace_bad_escape_no_marker() {
        testPrepareReplacementStringError("\\n", 2);
        testPrepareReplacementStringError("\\0", 2);
        testPrepareReplacementStringError("a\\\\\\c", 2);
        testPrepareReplacementStringError("ab\\", 2);
        testPrepareReplacementStringError("\\", 2);
        testPrepareReplacementStringError("a\\\\\\", 2);
    }

    // ---- XSDFuncOp.strReplace(NodeValue, NodeValue, NodeValue)

    @Test public void strReplace_nv_plain() {
        testReplace("abcd", "b", "Z", "aZcd");
        testReplace("abcabc", "b", "Z", "aZcaZc");
        // No match: the input string.
        testReplace("abc", "z", "Z", "abc");
    }

    @Test public void strReplace_nv_group_in_range() {
        testReplace("abc", "(b)", "[$1]", "a[b]c");
        testReplace("abc", "(a)(b)(c)", "$3$2$1", "cba");
    }

    @Test public void strReplace_nv_group_out_of_range() {
        testReplace("abc", "(b)", "[$2]", "a["+X+"]c");
        // No groups at all in the pattern.
        testReplace("abc", "b", "[$1]", "a["+X+"]c");
        testReplace("abc", "(b)", "$1$2", "a"+"b"+X+"c");
    }

    @Test public void strReplace_nv_escape() {
        // Replacement "\$" - a literal '$'.
        testReplace("abc", "b", "\\$", "a$c");
        // Replacement "\\" - a literal '\'.
        testReplace("abc", "b", "\\\\", "a\\c");
    }

    // The datatype or language of the input string is kept.
    @Test public void strReplace_nv_lang() {
        NodeValue nv = NodeValue.makeNode(NodeFactory.createLiteralLang("abc", "en"));
        NodeValue result = XSDFuncOp.strReplace(nv, NodeValue.makeString("(b)"), NodeValue.makeString("[$2]"));
        assertEquals(NodeFactory.createLiteralLang("a["+X+"]c", "en"), result.asNode());
    }

    // An invalid replacement string
    @Test public void strReplace_nv_bad_replacement() {
        testReplaceError("abc", "b", "$x");
        testReplaceError("abc", "b", "x$");
        testReplaceError("abc", "b", "\\n");
        testReplaceError("abc", "b", "x\\");
    }

    private static void testReplace(String string, String pattern, String replacement, String expectedString) {
        NodeValue arg1 = NodeValue.makeString(string);
        NodeValue arg2 = NodeValue.makeString(pattern);
        NodeValue arg3 = NodeValue.makeString(replacement);

        NodeValue result = XSDFuncOp.strReplace(arg1, arg2, arg3);
        assertEquals(NodeValue.makeString(expectedString).asNode(), result.asNode(),
                     ()->labelReplace(string, pattern, replacement));
    }

    private static void testReplaceError(String string, String pattern, String replacement) {
        NodeValue arg1 = NodeValue.makeString(string);
        NodeValue arg2 = NodeValue.makeString(pattern);
        NodeValue arg3 = NodeValue.makeString(replacement);

        assertThrows(ExprEvalException.class,
                     ()->XSDFuncOp.strReplace(arg1, arg2, arg3),
                     ()->labelReplace(string, pattern, replacement));
    }

    private static String labelReplace(String string, String pattern, String replacement) {
        return "strReplace(\""+string+"\", \""+pattern+"\", \""+replacement+"\")";
    }

    private static void testPrepareReplacmentString(String string, int index, String expectedString) {
        String actual = XSDFuncOp.prepareReplacementString(string, index);
        assertEquals(expectedString, actual, ()->labelPrepareReplacementString(string, index));
    }

    private static void testPrepareReplacementStringError(String string, int index) {
        assertThrows(ExprEvalException.class,
                     ()->XSDFuncOp.prepareReplacementString(string, index),
                     ()->labelPrepareReplacementString(string, index));
    }

    private static String labelPrepareReplacementString(String string, int index) {
        return "prepareReplacementString(\""+string+"\", "+index+")";
    }
}
