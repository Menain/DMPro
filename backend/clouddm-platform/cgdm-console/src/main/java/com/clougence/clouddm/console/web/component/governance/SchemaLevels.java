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
import java.util.Map;

import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.dsconfig.mode.DsConfig;
import com.clougence.clouddm.console.web.component.dsconfig.mode.DsLevels;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.schema.umi.struts.UmiTypes;
import com.clougence.utils.StringUtils;

/**
 * Builds the levels parameter used by the structure-governance chain from a governed
 * (datasource, database, schema) triple.
 * <p>
 * MySQL declares a single namespace level (Env → Instance → Schema, where "Schema" is the
 * database), so the schema argument is ignored there and the produced levels are identical
 * to the pre-existing three-element form. PostgreSQL declares two levels
 * (Env → Instance → Catalog → Schema): the database fills Catalog and the optional schema
 * fills the fourth level. Appending a fourth level to a datasource that does not declare
 * one would make {@code parseLevels} read past {@code levelsDef}, hence the capability check.
 */
public final class SchemaLevels {

    private SchemaLevels() {
    }

    public static Map<UmiTypes, Object> param(DmDsConfigService config, DmDsDO ds, String dbName, String schemaName) {
        List<String> levels = new ArrayList<>(4);
        levels.add(String.valueOf(ds.getDsEnvId()));
        levels.add(String.valueOf(ds.getId()));
        levels.add(dbName);
        if (StringUtils.isNotBlank(schemaName) && hasFourthLevel(config, ds)) {
            levels.add(schemaName.trim());
        }
        DsLevels dsLevels = config.parseLevels(levels);
        return dsLevels.levelsParam();
    }

    private static boolean hasFourthLevel(DmDsConfigService config, DmDsDO ds) {
        DsConfig cfg = config.dsConstantSettings(ds.getDataSourceType());
        return cfg != null && cfg.getCategories() != null && cfg.getCategories().getLevels() != null
               && cfg.getCategories().getLevels().size() > 3;
    }
}