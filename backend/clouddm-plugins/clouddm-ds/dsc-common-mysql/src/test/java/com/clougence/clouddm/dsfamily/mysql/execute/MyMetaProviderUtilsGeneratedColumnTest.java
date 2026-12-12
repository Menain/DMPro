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
package com.clougence.clouddm.dsfamily.mysql.execute;

import static org.junit.Assert.assertEquals;

import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.clougence.adapter.mysql.MyUmiAttributeNames;
import com.clougence.schema.umi.special.rdb.RdbColumn;

/**
 * MySQL 8 把表达式默认值（如 CURRENT_TIMESTAMP）的 EXTRA 记为 DEFAULT_GENERATED；
 * 它和 VIRTUAL/STORED GENERATED 是两回事。前者被误判为生成列会让对齐 SQL 整表放弃。
 */
public class MyMetaProviderUtilsGeneratedColumnTest {

    private final MyMetaProviderUtils utils = new MyMetaProviderUtils();

    @Test
    public void convertColumn_defaultGeneratedTimestampIsNotAGeneratedColumn() throws Exception {
        RdbColumn column = columnWithExtra("DEFAULT_GENERATED");

        assertEquals("false", column.getAttribute(MyUmiAttributeNames.GENERATED));
    }

    @Test
    public void convertColumn_defaultGeneratedOnUpdateIsNotAGeneratedColumn() throws Exception {
        RdbColumn column = columnWithExtra("DEFAULT_GENERATED on update CURRENT_TIMESTAMP");

        assertEquals("false", column.getAttribute(MyUmiAttributeNames.GENERATED));
        assertEquals("current_timestamp", column.getAttribute(MyUmiAttributeNames.CURRENT_UPDATE_TYPE));
    }

    @Test
    public void convertColumn_virtualGeneratedColumnIsFlagged() throws Exception {
        RdbColumn column = columnWithExtra("VIRTUAL GENERATED");

        assertEquals("true", column.getAttribute(MyUmiAttributeNames.GENERATED));
    }

    @Test
    public void convertColumn_storedGeneratedColumnIsFlagged() throws Exception {
        RdbColumn column = columnWithExtra("STORED GENERATED");

        assertEquals("true", column.getAttribute(MyUmiAttributeNames.GENERATED));
    }

    private RdbColumn columnWithExtra(String extra) throws Exception {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("TABLE_NAME", "automation_chat_listen_message");
        values.put("COLUMN_NAME", "create_time");
        values.put("DATA_TYPE", "datetime");
        values.put("IS_NULLABLE", "NO");
        values.put("COLUMN_TYPE", "datetime");
        values.put("EXTRA", extra);

        List<RdbColumn> columns = utils.convertColumn(resultSet(values));
        return columns.get(0);
    }

    /** 单行 ResultSet：getString(label) 读 values，getInt 返回 0（wasNull=true）。 */
    private static ResultSet resultSet(Map<String, String> values) {
        boolean[] consumed = new boolean[1];
        return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(), new Class<?>[] { ResultSet.class }, (proxy, method, args) -> {
            switch (method.getName()) {
                case "next":
                    return !consumed[0] && (consumed[0] = true);
                case "getString":
                    return args[0] instanceof String ? values.get(args[0]) : null;
                case "getInt":
                    return 0;
                case "getLong":
                    return 0L;
                case "wasNull":
                    return true;
                case "close":
                    return null;
                case "toString":
                    return "mockResultSet";
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                default:
                    return defaultValue(method.getReturnType());
            }
        });
    }

    private static Object defaultValue(Class<?> returnType) {
        if (!returnType.isPrimitive()) {
            return null;
        }
        if (returnType == boolean.class) {
            return false;
        }
        if (returnType == long.class) {
            return 0L;
        }
        if (returnType == double.class) {
            return 0D;
        }
        if (returnType == float.class) {
            return 0F;
        }
        if (returnType == short.class) {
            return (short) 0;
        }
        if (returnType == byte.class) {
            return (byte) 0;
        }
        if (returnType == char.class) {
            return (char) 0;
        }
        return 0;
    }
}