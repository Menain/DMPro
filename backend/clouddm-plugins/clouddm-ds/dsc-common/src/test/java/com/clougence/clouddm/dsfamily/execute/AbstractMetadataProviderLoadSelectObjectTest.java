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
package com.clougence.clouddm.dsfamily.execute;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.clougence.schema.umi.special.rdb.*;
import com.clougence.schema.umi.struts.UmiConstraint;
import com.clougence.schema.umi.struts.Value;

/**
 * loadSelectObject must return a fully filled RdbTable (PK/UK/index), otherwise
 * schema alignment DDL generated from it drops PRIMARY KEY and AUTO_INCREMENT tables
 * fail with MySQL error 1075.
 */
public class AbstractMetadataProviderLoadSelectObjectTest {

    private static final String TABLE = "t_user";

    @Test
    public void loadSelectObject_returnsPrimaryKeyAndIndexes() throws SQLException {
        Value value = new StubProvider().loadSelectObject(null, "db1", TABLE);

        Assertions.assertInstanceOf(RdbTable.class, value);
        RdbTable table = (RdbTable) value;

        Assertions.assertEquals(TABLE, table.getName());
        Assertions.assertEquals(1, table.getColumns().size());

        RdbPrimaryKey pk = table.getPrimaryKey();
        Assertions.assertNotNull(pk, "primary key must be filled");
        Assertions.assertEquals(List.of("id"), pk.getColumnList());

        Assertions.assertNotNull(table.getIndices(), "indexes must be filled");
        Assertions.assertEquals(1, table.getIndices().size());
        Assertions.assertEquals("idx_name", table.getIndices().get(0).getName());
    }

    private static class StubProvider extends AbstractMetadataProvider {

        StubProvider(){
            super((Connection) null);
        }

        @Override
        protected List<RdbTable> fetchSelectObjectByPart(Connection conn, String catalog, String schema, List<String> tabs) {
            RdbTable table = new RdbTable();
            table.setCatalog(catalog);
            table.setSchema(schema);
            table.setName(tabs.get(0));
            return List.of(table);
        }

        @Override
        protected Map<String, List<RdbColumn>> fetchTableColumns(Connection conn, String catalog, String schema, List<String> tabs) {
            RdbColumn id = new RdbColumn();
            id.setName("id");
            id.setIndex(1);
            return Map.of(TABLE, List.of(id));
        }

        @Override
        protected Map<String, Map<String, UmiConstraint>> fetchPrimaryUnique(Connection conn, String catalog, String schema, List<String> tabs) {
            RdbPrimaryKey pk = new RdbPrimaryKey();
            pk.setName("PRIMARY");
            pk.addColumn("id");
            Map<String, UmiConstraint> constraints = Map.of("PRIMARY", pk);
            return Map.of(TABLE, constraints);
        }

        @Override
        protected Map<String, List<RdbIndex>> fetchIndexes(Connection conn, String catalog, String schema, List<String> tabs) {
            RdbIndex index = new RdbIndex();
            index.setName("idx_name");
            index.addColumn("name");
            return Map.of(TABLE, List.of(index));
        }

        @Override
        protected Map<String, List<RdbForeignKey>> fetchForeignKeys(Connection conn, String catalog, String schema, List<String> tabs) {
            return Map.of();
        }

        @Override
        protected List<RdbTable> fetchTableByPart(Connection conn, String catalog, String schema, List<String> tabs) {
            throw new UnsupportedOperationException();
        }

        @Override
        protected List<RdbTable> fetchViewByPart(Connection conn, String catalog, String schema, List<String> tabs) {
            throw new UnsupportedOperationException();
        }

        @Override
        protected List<RdbTable> fetchMaterializedByPart(Connection conn, String catalog, String schema, List<String> tabs) {
            throw new UnsupportedOperationException();
        }
    }
}