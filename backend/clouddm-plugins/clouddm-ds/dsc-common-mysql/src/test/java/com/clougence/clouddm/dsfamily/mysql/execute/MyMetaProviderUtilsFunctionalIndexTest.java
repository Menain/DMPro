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
package com.clougence.clouddm.dsfamily.mysql.execute;

import static org.junit.Assert.*;

import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Test;

import com.clougence.schema.umi.special.rdb.RdbIndex;
import com.clougence.schema.umi.struts.UmiConstraint;

/**
 * MySQL 8 函数索引在 INFORMATION_SCHEMA.STATISTICS 中 COLUMN_NAME 为 NULL；这类 key part 不能
 * 进入以列名为 key 的 JSON 属性 map（Jackson 不允许 null key），必须被跳过而不是抛
 * "Null key for a Map not allowed in JSON"。
 */
public class MyMetaProviderUtilsFunctionalIndexTest {

    private final MyMetaProviderUtils utils = new MyMetaProviderUtils();

    @Test
    public void convertIndex_skipsFunctionalKeyPartWithoutColumnName() throws Exception {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("TABLE_SCHEMA", "demo");
        values.put("TABLE_NAME", "t_user");
        values.put("INDEX_NAME", "idx_lower_name");
        values.put("INDEX_TYPE", "BTREE");
        values.put("NON_UNIQUE", "1");
        values.put("COLUMN_NAME", null);

        java.util.List<RdbIndex> indices = utils.convertIndex(resultSet(values));

        assertTrue("functional key part must be skipped", indices.isEmpty());
    }

    @Test
    public void mapToPkExt_skipsFunctionalKeyPartWithoutColumnName() throws Exception {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("COLUMN_NAME", null);

        Map<String, UmiConstraint> constraints = new LinkedHashMap<>();
        utils.mapToPkExt(resultSet(values), constraints);

        assertTrue(constraints.isEmpty());
    }

    @Test
    public void mapToUkExt_skipsFunctionalKeyPartWithoutColumnName() throws Exception {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("COLUMN_NAME", null);

        Map<String, UmiConstraint> constraints = new LinkedHashMap<>();
        utils.mapToUkExt(resultSet(values), constraints);

        assertTrue(constraints.isEmpty());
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