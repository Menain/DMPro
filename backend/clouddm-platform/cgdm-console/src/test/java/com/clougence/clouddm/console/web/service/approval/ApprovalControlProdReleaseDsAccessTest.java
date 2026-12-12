package com.clougence.clouddm.console.web.service.approval;

import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Collections;
import java.util.List;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.approval.schedule.ApprovalTaskScheduler;
import com.clougence.clouddm.console.web.component.auth.DmResAuthService;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.console.web.component.dsconfig.mode.DsLevels;
import com.clougence.clouddm.console.web.model.fo.ticket.DmAddTicketFO;
import com.clougence.clouddm.console.web.service.envparam.DmEnvParamService;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;

/**
 * Production datasources grant nobody direct access, so a ticket raised by the release flow must not
 * require datasource authorization on the PROD side. Tickets an applicant files themselves keep the
 * guard, otherwise a role label alone would let them target any datasource.
 */
@RunWith(MockitoJUnitRunner.Silent.class)
public class ApprovalControlProdReleaseDsAccessTest {

    private static final String PUID = "tenant";
    private static final String UID = "applicant";

    @InjectMocks
    private ApprovalControlServiceImpl service;
    @Mock
    private DmDsConfigService          dmDsConfigService;
    @Mock(answer = org.mockito.Answers.RETURNS_DEEP_STUBS)
    private SystemDal                  systemDal;
    @Mock
    private DmEnvParamService          dmEnvParamService;
    @Mock
    private DmResAuthService           dmResAuthService;
    @Mock
    private ApprovalTaskScheduler      approvalTaskScheduler;
    @Mock
    private PlatformTransactionManager txManager;

    @Test
    public void prodReleaseTicketSkipsDatasourceAuthorization() {
        stubLevelsWithProdDs();
        stubTransaction();
        when(dmResAuthService.listResByUserContainAnyAuth(anyString(), any())).thenReturn(Collections.emptyList());
        // Rejection here comes from the env ticket configuration, which is checked after the access guard.
        when(dmEnvParamService.querySqlTicketInfoParam(anyString(), anyLong())).thenReturn(null);

        try {
            service.createSqlTicket(PUID, UID, ticketFO(), ApprovalBiz.DM_PROD_RELEASE);
            fail("An env without ticket configuration must still be rejected");
        } catch (ErrorMessageException expected) {
            verify(dmResAuthService, never()).listResByUserContainAnyAuth(anyString(), any());
        }
    }

    @Test
    public void applicantTicketStillRequiresDatasourceAuthorization() {
        stubLevelsWithProdDs();
        stubTransaction();
        when(dmResAuthService.listResByUserContainAnyAuth(anyString(), any())).thenReturn(Collections.emptyList());

        try {
            service.createSqlTicket(PUID, UID, ticketFO(), ApprovalBiz.DM_QUERY);
            fail("An applicant without datasource authorization must be rejected");
        } catch (ErrorMessageException expected) {
            verify(dmResAuthService).listResByUserContainAnyAuth(eq(UID), any());
            verify(dmEnvParamService, never()).querySqlTicketInfoParam(anyString(), anyLong());
        }
    }

    private void stubLevelsWithProdDs() {
        DmDsDO ds = new DmDsDO();
        ds.setId(20L);
        ds.setDsEnvId(200L);
        when(dmDsConfigService.parseLevels(anyList()))
            .thenReturn(new DsLevels("200", ds, List.of("200", "20", "prod_db"), List.of("200", "20", "prod_db"),
                null, null));
    }

    private void stubTransaction() {
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
    }

    private DmAddTicketFO ticketFO() {
        DmAddTicketFO fo = new DmAddTicketFO();
        fo.setTicketTitle("Production release");
        fo.setRawSql("-- Production release");
        fo.setDbLevels(List.of("200", "20", "prod_db"));
        return fo;
    }
}
