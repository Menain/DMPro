/*
 * Copyright 2026 杭州城北
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.clouddm.console.web.component.governance;

import java.util.ArrayList;
import java.util.List;

import com.clougence.schema.umi.special.rdb.RdbTable;

import lombok.Getter;
import lombok.Setter;

/**
 * Production structures collected by one patrol run, ready to be archived.
 * <p>
 * The patrol already fetches every production table it walks (prod-only tables for
 * their CREATE text, common tables for the fingerprint comparison), so the archive
 * reuses those same {@link RdbTable} objects instead of issuing a second metadata
 * pass against the production datasource.
 */
@Getter
@Setter
public class SchemaArchiveBatch {

    private long             patrolRunId;
    private String           triggerType;
    /** Final patrol status: DONE / PARTIAL / CANCELLED. */
    private String           patrolStatus;
    private int              pairsTotal;
    private final List<PairTables> pairs = new ArrayList<>();
    /** Human-readable reasons the snapshot is incomplete (truncation, pair failure, ...). */
    private final List<String>     notes = new ArrayList<>();

    @Getter
    @Setter
    public static class PairTables {

        private long                   pairId;
        private long                   prodDsId;
        private String                 prodDbName;
        /** Optional PostgreSQL namespace; empty for MySQL-family production. */
        private String                 prodSchemaName;
        /** False when the production dialect has no MySQL-family DDL rendering (JSON is still archived). */
        private boolean                mysqlFamily = true;
        private final List<TableStructure> tables = new ArrayList<>();
    }

    @Getter
    @Setter
    public static class TableStructure {

        private String   tableName;
        /** Live production structure; null when the fetch failed (see {@link #error}). */
        private RdbTable table;
        private String   error;
    }
}
