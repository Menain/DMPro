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
package com.clougence.clouddm.sdk.sql.parser;

import java.util.ArrayList;
import java.util.List;

import lombok.Getter;
import lombok.Setter;

/** Result of expanding leading session-variable declarations (SET @x = literal) into literals. */
@Getter
@Setter
public class SqlSessionExpansion {

    private String            sql;
    private List<Declaration> declarations = new ArrayList<>();

    public static SqlSessionExpansion unchanged(String sql) {
        SqlSessionExpansion result = new SqlSessionExpansion();
        result.setSql(sql);
        return result;
    }

    public boolean isChanged() {
        return !declarations.isEmpty();
    }

    @Getter
    @Setter
    public static class Declaration {

        /** Variable as written by the applicant, e.g. {@code @start_id}. */
        private String variable;
        /** Literal source text that replaces every use of the variable. */
        private String literal;
        private int    line;
        private int    column;
    }
}
