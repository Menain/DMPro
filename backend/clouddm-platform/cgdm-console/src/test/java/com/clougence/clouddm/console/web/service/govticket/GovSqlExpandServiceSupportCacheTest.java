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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.base.metadata.ds.DataSourceType;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.model.vo.govticket.GovTicketV2PrepareSqlVO;
import com.clougence.clouddm.platform.dal.access.DbPairDal;
import com.clougence.clouddm.platform.dal.model.dbpair.DmDbPairDO;
import com.clougence.clouddm.sdk.sql.SqlEngineSpi;
import com.clougence.clouddm.sdk.sql.SqlParserParameters;
import com.clougence.clouddm.sdk.sql.parser.SplitAnalysisSpi;

/**
 * Dialects without session expansion (PG's {@code @>}, {@code @@}, {@code @?}) must not resolve
 * the datasource config + parser parameters on every call: the negative capability is memoized.
 */
public class GovSqlExpandServiceSupportCacheTest {

    @Test
    public void unsupportedDialectResolvesConfigOnlyOnce() {
        GovSqlExpandService service = new GovSqlExpandService();

        DbPairDal pairs = mock(DbPairDal.class, org.mockito.Mockito.RETURNS_DEEP_STUBS);
        DmDbPairDO pair = new DmDbPairDO();
        pair.setPreDsId(10L);
        pair.setPreDbName("db");
        when(pairs.pairMapper().selectById(1L)).thenReturn(pair);

        DataSourceConfig config = new DataSourceConfig();
        config.setDataSourceType(DataSourceType.PostgreSQL);
        SqlEngineSpi engine = mock(SqlEngineSpi.class);
        SplitAnalysisSpi spi = mock(SplitAnalysisSpi.class);
        when(spi.supportsSessionExpansion()).thenReturn(false);
        when(engine.splitAnalysisSpi(any())).thenReturn(spi);

        DmDsConfigService configService = mock(DmDsConfigService.class);
        when(configService.fetchDsConfigFromExists(10L)).thenReturn(config);
        when(configService.fetchSqlEngineSpi(config)).thenReturn(engine);
        when(configService.fetchSqlParserParameters(eq(config), any()))
            .thenReturn(SqlParserParameters.empty());

        ReflectionTestUtils.setField(service, "pairs", pairs);
        ReflectionTestUtils.setField(service, "configService", configService);

        String sql = "SELECT payload @> '{\"a\":1}'::jsonb FROM t";
        GovTicketV2PrepareSqlVO.GroupResult first = service.expandGroup("PRE_DDL", 1L, sql);
        GovTicketV2PrepareSqlVO.GroupResult second = service.expandGroup("PRE_DDL", 1L, sql);

        assertFalse(first.isChanged());
        assertFalse(second.isChanged());
        verify(configService, times(1)).fetchDsConfigFromExists(10L);
    }
}
