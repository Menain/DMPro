/*
 * Copyright 2026 杭州开云集致科技有限公司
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
package com.clougence.sql.mysql.parser;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.clougence.clouddm.sdk.sql.parser.SqlSessionExpansion;

class MySessionDeclarationExpanderTest {

    private final MySessionDeclarationExpander expander = new MySessionDeclarationExpander(new MyDslProvider(MySqlParserConfig.unknownSqlMode(null)));

    @Test
    void expandsLeadingDeclarationsWithCrlf() {
        String sql = "SET @tbl_comment = 'expand test table';\r\nSET @default_status = 1;\r\n\r\nCREATE TABLE expand_test_a (\r\n    id INT,\r\n    status TINYINT NOT NULL DEFAULT @default_status\r\n) COMMENT = @tbl_comment;";
        SqlSessionExpansion r = expander.expand(sql);
        Assertions.assertTrue(r.isChanged());
        Assertions.assertEquals(2, r.getDeclarations().size());
        Assertions.assertFalse(r.getSql().contains("@"), r.getSql());
        Assertions.assertTrue(r.getSql().contains("DEFAULT 1"));
        Assertions.assertTrue(r.getSql().contains("COMMENT = 'expand test table'"));
    }

    @Test
    void expandsMultiVariableWithNegative() {
        String sql = "SET @init_val = -5, @name = 'tester';\nCREATE TABLE b (score INT DEFAULT @init_val, o VARCHAR(8) DEFAULT @name);";
        SqlSessionExpansion r = expander.expand(sql);
        Assertions.assertTrue(r.isChanged());
        Assertions.assertTrue(r.getSql().contains("DEFAULT -5"), r.getSql());
    }

    @Test
    void expandsDeclarationInTheMiddleOfTheScript() {
        String sql = "CREATE TABLE m1 (id INT);\nSET @v = 7;\nCREATE TABLE m2 (id INT DEFAULT @v);";
        SqlSessionExpansion r = expander.expand(sql);
        Assertions.assertTrue(r.isChanged());
        Assertions.assertEquals(1, r.getDeclarations().size());
        Assertions.assertEquals("@v", r.getDeclarations().get(0).getVariable());
        Assertions.assertFalse(r.getSql().contains("SET @v"), r.getSql());
        Assertions.assertTrue(r.getSql().contains("DEFAULT 7"), r.getSql());
        Assertions.assertTrue(r.getSql().indexOf("m1") < r.getSql().indexOf("m2"), r.getSql());
    }

    @Test
    void rejectsUseBeforeDeclaration() {
        String sql = "CREATE TABLE u1 (id INT DEFAULT @v);\nSET @v = 7;";
        var e = Assertions.assertThrows(com.clougence.clouddm.sdk.execute.unit.SqlExecutionPlanException.class, () -> expander.expand(sql));
        Assertions.assertEquals("UNDECLARED_VARIABLE", e.getReason());
    }

    @Test
    void keepsSetInsideRoutineBody() {
        String sql = "CREATE PROCEDURE p()\nBEGIN\n  SET @x = 1;\n  SELECT @x;\nEND;";
        SqlSessionExpansion r = expander.expand(sql);
        Assertions.assertFalse(r.isChanged());
        Assertions.assertTrue(r.getSql().contains("SET @x = 1"));
    }
}
