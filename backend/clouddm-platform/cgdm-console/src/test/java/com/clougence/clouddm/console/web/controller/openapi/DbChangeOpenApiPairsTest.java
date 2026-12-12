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
package com.clougence.clouddm.console.web.controller.openapi;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.List;

import org.junit.Test;

import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.console.web.model.fo.openapi.DbPairListFO;
import com.clougence.clouddm.console.web.model.vo.dbpair.DbPairVO;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;
import com.clougence.clouddm.console.web.service.dbpair.DbPairService;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The /pairs endpoint is the read-only source for {@code groups[].pairId}. It must scope the lookup
 * to the caller's tenant and forward the filters unchanged — otherwise callers see pairs that
 * submission then rejects.
 */
public class DbChangeOpenApiPairsTest {

    @Test
    public void pairs_forwardsTenantAndFilters() throws Exception {
        DbPairVO pair = new DbPairVO();
        pair.setId(7L);
        pair.setPreDbName("redbear-lingqi-pre");
        pair.setProdDbName("redbear-lingqi-prod");

        DbPairService service = mock(DbPairService.class);
        when(service.availablePairs("puid-1", null, 1L, 11L)).thenReturn(List.of(pair));

        DbChangeOpenApi api = new DbChangeOpenApi();
        Field field = DbChangeOpenApi.class.getDeclaredField("dbPairService");
        field.setAccessible(true);
        field.set(api, service);

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(RdpUserService.PUID)).thenReturn("puid-1");

        DbPairListFO fo = new DbPairListFO();
        fo.setProjectId(1L);
        fo.setProjectGroupId(11L);

        ResWebData<?> result = api.pairs(fo, request);

        assertTrue(result.isSuccess());
        assertEquals(List.of(pair), result.getData());
        verify(service).availablePairs("puid-1", null, 1L, 11L);
    }
}
