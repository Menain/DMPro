package com.clougence.clouddm.console.web.controller.slowsql;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.console.web.component.auth.DmResAuthService;
import com.clougence.clouddm.console.web.model.fo.slowsql.SlowSqlTopQueryFO;
import com.clougence.clouddm.console.web.model.vo.slowsql.SlowSqlInstanceVO;
import com.clougence.clouddm.console.web.model.vo.slowsql.SlowSqlTopListVO;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;
import com.clougence.clouddm.console.web.service.dbpair.DbPairService;
import com.clougence.clouddm.console.web.service.slowsql.SlowSqlService;
import com.clougence.clouddm.sdk.security.auth.AuthKind;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The slow SQL surface is datasource-scoped, and production datasources grant nobody direct access.
 * A caller authorized on a pair's PRE datasource must still see and query the pair's production
 * datasource, exactly as the governance OpenAPI does.
 */
public class SlowSqlControllerAccessTest {

    private static final String UID      = "uid-1";
    private static final Long   PRE_DS   = 1L;
    private static final Long   PROD_DS  = 99L;
    private static final Long   OTHER_DS = 42L;

    private SlowSqlController  controller;
    private SlowSqlService     slowSqlService;
    private DmResAuthService   dmResAuthService;
    private DbPairService      dbPairService;
    private HttpServletRequest request;

    @Before
    public void setUp() throws Exception {
        controller = new SlowSqlController();
        slowSqlService = mock(SlowSqlService.class);
        dmResAuthService = mock(DmResAuthService.class);
        dbPairService = mock(DbPairService.class);
        request = mock(HttpServletRequest.class);

        when(request.getAttribute(RdpUserService.UID)).thenReturn(UID);
        when(dmResAuthService.listResByUserContainAnyAuth(UID, AuthKind.DataSource)).thenReturn(Arrays.asList(PRE_DS));

        ReflectionTestUtils.setField(controller, "slowSqlService", slowSqlService);
        ReflectionTestUtils.setField(controller, "dmResAuthService", dmResAuthService);
        ReflectionTestUtils.setField(controller, "dbPairService", dbPairService);
    }

    @Test
    public void listInstances_includesProdReachableThroughPair() {
        when(dbPairService.prodDsIdsReachableThrough(any())).thenReturn(Set.of(PROD_DS));
        when(slowSqlService.listInstances()).thenReturn(Arrays.asList(instance(PRE_DS), instance(PROD_DS), instance(OTHER_DS)));

        ResWebData<List<SlowSqlInstanceVO>> resp = controller.listInstances(request);

        List<Long> dsIds = resp.getData().stream().map(SlowSqlInstanceVO::getDsId).collect(Collectors.toList());
        assertEquals(Arrays.asList(PRE_DS, PROD_DS), dsIds);
    }

    @Test
    public void listInstances_withoutPairsKeepsOnlyDirectAuth() {
        when(dbPairService.prodDsIdsReachableThrough(any())).thenReturn(Collections.emptySet());
        when(slowSqlService.listInstances()).thenReturn(Arrays.asList(instance(PRE_DS), instance(PROD_DS)));

        ResWebData<List<SlowSqlInstanceVO>> resp = controller.listInstances(request);

        List<Long> dsIds = resp.getData().stream().map(SlowSqlInstanceVO::getDsId).collect(Collectors.toList());
        assertEquals(Collections.singletonList(PRE_DS), dsIds);
    }

    @Test
    public void listTopSqls_allowsProdDsReachableThroughPair() {
        when(dbPairService.prodDsIdsReachableThrough(any())).thenReturn(Set.of(PROD_DS));
        SlowSqlTopListVO expected = new SlowSqlTopListVO();
        when(slowSqlService.listTopSqls(any())).thenReturn(expected);

        SlowSqlTopQueryFO fo = new SlowSqlTopQueryFO();
        fo.setDsId(PROD_DS);
        ResWebData<SlowSqlTopListVO> resp = controller.listTopSqls(fo, request);

        assertEquals(expected, resp.getData());
    }

    @Test
    public void listTopSqls_rejectsUnreachableDs() {
        when(dbPairService.prodDsIdsReachableThrough(any())).thenReturn(Collections.emptySet());

        SlowSqlTopQueryFO fo = new SlowSqlTopQueryFO();
        fo.setDsId(OTHER_DS);
        try {
            controller.listTopSqls(fo, request);
            fail("should reject a datasource the caller cannot reach");
        } catch (ErrorMessageException ignored) {
        }
        verify(slowSqlService, never()).listTopSqls(any());
    }

    private SlowSqlInstanceVO instance(long dsId) {
        SlowSqlInstanceVO vo = new SlowSqlInstanceVO();
        vo.setDsId(dsId);
        vo.setDsName("ds-" + dsId);
        return vo;
    }
}