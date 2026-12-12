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
package com.clougence.sql.mysql.analysis.lineage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import com.clougence.clouddm.sdk.service.execute.MetaCol;
import com.clougence.clouddm.sdk.service.execute.MetaObj;
import com.clougence.clouddm.sdk.service.execute.MetaService;
import com.clougence.clouddm.sdk.sql.analysis.lineage.LineageColumn;
import com.clougence.clouddm.sdk.sql.analysis.lineage.LineageContext;
import com.clougence.schema.umi.struts.UmiTypes;
import com.clougence.sql.mysql.parser.MySqlParserConfig;

/** MySQL's virtual DUAL table must not be resolved through the metadata service. */
public class MyLineageAnalysisSpiDualTest {

    @Test
    public void unqualifiedDualSkipsTheMetadataLookup() {
        AtomicBoolean lookedUp = new AtomicBoolean();
        MyLineageAnalysisSpi spi = new MyLineageAnalysisSpi(metaService(lookedUp), MySqlParserConfig.unknownSqlMode("8.0.36"));

        List<LineageColumn> columns = spi.analyze("SELECT 'x' AS c, 1 AS n FROM DUAL",
            LineageContext.builder().dsId(1L).userUID("u").levelsParam(Map.of()).build());

        assertEquals(List.of("c", "n"), columns.stream().map(LineageColumn::column).toList());
        assertFalse(lookedUp.get());
    }

    @Test
    public void realTablesStillResolveThroughMetadata() {
        AtomicBoolean lookedUp = new AtomicBoolean();
        MyLineageAnalysisSpi spi = new MyLineageAnalysisSpi(metaService(lookedUp), MySqlParserConfig.unknownSqlMode("8.0.36"));

        List<LineageColumn> columns = spi.analyze("SELECT c FROM t",
            LineageContext.builder().dsId(1L).userUID("u").levelsParam(Map.of()).build());

        assertTrue(lookedUp.get());
        assertEquals(List.of("c"), columns.stream().map(LineageColumn::column).toList());
        assertEquals("t", columns.get(0).sources().get(0).table());
    }

    private static MetaService metaService(AtomicBoolean lookedUp) {
        return new MetaService() {

            @Override
            public List<MetaCol> fetchTableColumns(String uid, long dsId, Map<UmiTypes, Object> levelsParam, String tableName) {
                lookedUp.set(true);
                MetaCol col = new MetaCol();
                col.setColumn("c");
                col.setTable(tableName);
                return new ArrayList<>(List.of(col));
            }

            @Override
            public List<MetaObj> cachedObjectNames(String puid, String uid, long dsId, List<UmiTypes> levels,
                                                   Map<UmiTypes, Object> levelsParam) {
                return List.of();
            }
        };
    }
}