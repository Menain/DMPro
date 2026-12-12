/*
 * Copyright 2026 杭州城北
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.clouddm.console.web.service.govticket;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * The lexical gate in front of session-declaration expansion: an {@code @} only counts outside
 * string literals and comments. Data-fix INSERTs commonly carry email addresses, and matching
 * those made every precheck run a full expansion walk (and, before the parser-parameter cache, a
 * remote session) for nothing.
 */
public class GovSqlExpandServiceGateTest {

    @Test
    public void plainTextWithoutAt_isFalse() {
        assertFalse(GovSqlExpandService.mayCarrySessionVariable("SELECT 1"));
        assertFalse(GovSqlExpandService.mayCarrySessionVariable(null));
        assertFalse(GovSqlExpandService.mayCarrySessionVariable(""));
    }

    @Test
    public void emailInsideStringLiteral_isFalse() {
        assertFalse(GovSqlExpandService.mayCarrySessionVariable(
            "INSERT INTO t (email) VALUES ('alice@example.com'), ('bob@example.com')"));
        assertFalse(GovSqlExpandService.mayCarrySessionVariable(
            "SELECT \"join@host\""));
    }

    @Test
    public void doubledQuoteKeepsLiteralScope() {
        assertFalse(GovSqlExpandService.mayCarrySessionVariable(
            "SELECT 'it''s @not_a_variable' FROM t"));
    }

    @Test
    public void backslashEscapeKeepsLiteralScope() {
        assertFalse(GovSqlExpandService.mayCarrySessionVariable(
            "SELECT 'a\\'@b' FROM t"));
    }

    @Test
    public void atInLineOrBlockComment_isFalse() {
        assertFalse(GovSqlExpandService.mayCarrySessionVariable(
            "SELECT 1 -- contact admin@example.com\nFROM t"));
        assertFalse(GovSqlExpandService.mayCarrySessionVariable(
            "SELECT 1 # admin@example.com\nFROM t"));
        assertFalse(GovSqlExpandService.mayCarrySessionVariable(
            "SELECT /* admin@example.com */ 1"));
    }

    @Test
    public void atInBacktickIdentifier_isFalse() {
        assertFalse(GovSqlExpandService.mayCarrySessionVariable("SELECT `a@b` FROM t"));
    }

    @Test
    public void declarationOrReferenceOutsideLiterals_isTrue() {
        assertTrue(GovSqlExpandService.mayCarrySessionVariable(
            "SET @start = 1; INSERT INTO t (id) SELECT id FROM s WHERE id > @start"));
        assertTrue(GovSqlExpandService.mayCarrySessionVariable("SELECT @x FROM t"));
        assertTrue(GovSqlExpandService.mayCarrySessionVariable("SELECT @@global.max_connections"));
    }

    @Test
    public void doubleMinusWithoutWhitespaceIsNotAComment() {
        // MySQL only opens a "--" comment when whitespace/EOL follows; 1--2 is an expression.
        assertTrue(GovSqlExpandService.mayCarrySessionVariable("SELECT 1--2, @x FROM t"));
    }
}
