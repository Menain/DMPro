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
package com.clougence.clouddm.console.web.model.vo.govticket;

import java.util.ArrayList;
import java.util.List;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class GovTicketV2PrepareSqlVO {

    private List<GroupResult> groups = new ArrayList<>();

    @Getter
    @Setter
    public static class GroupResult {
        private Long                pairId;
        /** True when leading session declarations were expanded into literals. */
        private boolean             changed;
        /** The SQL the platform will store; equals the input when {@code changed} is false. */
        private String              expandedSql;
        private List<Declaration>   declarations = new ArrayList<>();
    }

    @Getter
    @Setter
    public static class Declaration {
        private String variable;
        private String literal;
        private int    line;
        private int    column;
    }
}
