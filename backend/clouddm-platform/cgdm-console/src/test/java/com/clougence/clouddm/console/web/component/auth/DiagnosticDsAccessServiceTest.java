package com.clougence.clouddm.console.web.component.auth;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.console.web.service.dbpair.DbPairService;
import com.clougence.clouddm.sdk.security.auth.AuthKind;
import com.clougence.clouddm.sdk.security.auth.def.SecDataAuthLabel;

/**
 * Ops diagnostic pages must stay readable for a pair's production datasource when the caller can
 * read the pair's PRE side, even though production datasources grant nobody direct access.
 */
public class DiagnosticDsAccessServiceTest {

    private static final String     PUID       = "puid-1";
    private static final String     UID        = "uid-1";
    private static final long       PROD_DS_ID = 20L;
    private static final long       PRE_DS_ID  = 10L;

    private DiagnosticDsAccessService service;
    private DmAuthServiceForBiz     authServiceForBiz;
    private DbPairService           dbPairService;

    @Before
    public void setUp() {
        service = new DiagnosticDsAccessService();
        authServiceForBiz = mock(DmAuthServiceForBiz.class);
        dbPairService = mock(DbPairService.class);
        ReflectionTestUtils.setField(service, "dmAuthServiceForBiz", authServiceForBiz);
        ReflectionTestUtils.setField(service, "dbPairService", dbPairService);
    }

    @Test
    public void canView_directQueryAuth_passesWithoutPairLookup() {
        when(authServiceForBiz.checkResPathChildrenWithoutError(eq(PUID), eq(UID), eq(PROD_DS_ID), eq(AuthKind.DataSource), any(),
            eq(SecDataAuthLabel.DM_DAUTH_QUERY))).thenReturn(true);

        assertTrue(service.canView(PUID, UID, PROD_DS_ID));
        verify(dbPairService, never()).preDsIdsPairedToProd(anyLong());
    }

    @Test
    public void canView_prodReachableThroughAuthorizedPre() {
        when(dbPairService.preDsIdsPairedToProd(PROD_DS_ID)).thenReturn(List.of(PRE_DS_ID));
        when(authServiceForBiz.checkResPathChildrenWithoutError(eq(PUID), eq(UID), eq(PRE_DS_ID), eq(AuthKind.DataSource), any(),
            eq(SecDataAuthLabel.DM_DAUTH_QUERY))).thenReturn(true);

        assertTrue(service.canView(PUID, UID, PROD_DS_ID));
    }

    @Test
    public void canView_pairedPreWithoutAuth_denied() {
        when(dbPairService.preDsIdsPairedToProd(PROD_DS_ID)).thenReturn(List.of(PRE_DS_ID));

        assertFalse(service.canView(PUID, UID, PROD_DS_ID));
    }

    @Test
    public void canView_noPairAndNoDirectAuth_denied() {
        when(dbPairService.preDsIdsPairedToProd(PROD_DS_ID)).thenReturn(Collections.emptyList());

        assertFalse(service.canView(PUID, UID, PROD_DS_ID));
    }

    @Test
    public void canView_nullPairResult_denied() {
        when(dbPairService.preDsIdsPairedToProd(PROD_DS_ID)).thenReturn(null);

        assertFalse(service.canView(PUID, UID, PROD_DS_ID));
    }
}