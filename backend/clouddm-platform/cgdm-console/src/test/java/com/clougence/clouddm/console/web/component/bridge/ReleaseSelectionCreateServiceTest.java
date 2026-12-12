package com.clougence.clouddm.console.web.component.bridge;

import static org.junit.Assert.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.HashMap;
import java.util.Map;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.model.fo.openapi.*;
import com.clougence.clouddm.console.web.model.vo.openapi.OpenDbChangeReleaseCreateVO;
import com.clougence.clouddm.console.web.service.governance.GovOpenApiService;
import com.clougence.clouddm.platform.dal.mapper.prodrelease.DmReleaseSelectionCreateMapper;
import com.clougence.clouddm.platform.dal.model.prodrelease.*;

public class ReleaseSelectionCreateServiceTest {
    private ReleaseSelectionCreateService service;
    private TicketSelectionPublicLinkService links;
    private GovOpenApiService releases;
    private DmReleaseSelectionCreateMapper mapper;
    private PlatformTransactionManager transactions;
    private TransactionStatus tx;
    private final Map<String, DmReleaseSelectionCreateDO> receipts = new HashMap<>();
    private static final String TOKEN = "aB1234567890cDef";

    @Before
    public void setup() {
        var target = new ReleaseSelectionCreateService();
        links = mock(TicketSelectionPublicLinkService.class);
        releases = mock(GovOpenApiService.class);
        mapper = mock(DmReleaseSelectionCreateMapper.class);
        ReflectionTestUtils.setField(target, "ticketSelectionPublicLinkService", links);
        ReflectionTestUtils.setField(target, "govOpenApiService", releases);
        ReflectionTestUtils.setField(target, "receiptMapper", mapper);
        transactions = mock(PlatformTransactionManager.class);
        tx = mock(TransactionStatus.class);
        when(transactions.getTransaction(any())).thenReturn(tx);
        var factory = new ProxyFactory(target);
        factory.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        service = (ReleaseSelectionCreateService) factory.getProxy();
        when(links.resolveForRelease("tenant", TOKEN)).thenReturn(
            new TicketSelectionPublicLinkService.Grant("tenant", List.of(12L, 51L), System.currentTimeMillis() + 10000));
        var created = new OpenDbChangeReleaseCreateVO();
        created.setReleaseId(500L); created.setReleaseNo("REL-500"); created.setTicketId(300L);
        when(releases.createRelease(eq("tenant"), eq("bot"), any())).thenReturn(created);
        when(releases.resolveDingtalkApplicantAccount("tenant", "ding-user-1")).thenReturn("zhangsan");
        // Models unique receipt lookup; this does not simulate MySQL locking or database rollback.
        when(mapper.reserve(any())).thenAnswer(call -> {
            DmReleaseSelectionCreateDO row = call.getArgument(0);
            if (receipts.values().stream().noneMatch(r -> r.getRequestKey().equals(row.getRequestKey()))) receipts.put(row.getRequestKey(), row);
            return 1;
        });
        when(mapper.lockByRequestKey(anyString())).thenAnswer(call -> receipts.get(call.getArgument(0)));
        when(mapper.complete(any())).thenReturn(1);
    }

    private DbChangeReleaseCreateByTokenFO form() {
        var fo = new DbChangeReleaseCreateByTokenFO();
        fo.setSelectionToken(TOKEN); fo.setExternalFlowId("ding-instance-123");
        fo.setDingtalkUserId("ding-user-1");
        fo.setExecutionMode(ReleaseExecutionMode.PER_TICKET_CONFIRM);
        fo.setTitle("订单发布"); fo.setChangeDesc("订单变更"); return fo;
    }

    @Test
    public void resolvesExactSelectionAndBindsTheSamePublicLinkWithoutOutbound() {
        var result = service.create("tenant", "bot", form());
        assertEquals("CREATED", result.creationResult());
        assertEquals(Long.valueOf(500), result.releaseId()); assertEquals(Long.valueOf(300), result.ticketId());
        assertEquals(List.of(12L, 51L), result.sourceTicketIds());
        var captured = ArgumentCaptor.forClass(DbChangeReleaseCreateFO.class);
        verify(releases).createRelease(eq("tenant"), eq("bot"), captured.capture());
        assertEquals(List.of(12L, 51L), captured.getValue().getTicketIds());
        assertEquals(Boolean.TRUE, captured.getValue().getSkipOutbound());
        assertEquals(ReleaseExecutionMode.PER_TICKET_CONFIRM, captured.getValue().getExecutionMode());
        assertEquals("zhangsan", captured.getValue().getCreatorAccount());
        assertEquals(TOKEN, captured.getValue().getPublicLinkToken()); verify(transactions).commit(tx);
        assertFalse(receipts.values().iterator().next().getTokenHash().contains(TOKEN));
    }

    @Test
    public void fallsBackToOpsUserWhenDingtalkApplicantCannotBeMapped() {
        when(releases.resolveDingtalkApplicantAccount("tenant", "ding-user-1")).thenReturn(null);
        service.create("tenant", "bot", form());
        var captured = ArgumentCaptor.forClass(DbChangeReleaseCreateFO.class);
        verify(releases).createRelease(eq("tenant"), eq("bot"), captured.capture());
        assertEquals("", captured.getValue().getCreatorAccount());
    }

    @Test
    public void missingDingtalkApplicantRetainsCreatorAccountCompatibility() {
        var fo = form(); fo.setDingtalkUserId(null); fo.setCreatorAccount("lisi");
        service.create("tenant", "bot", fo);
        var captured = ArgumentCaptor.forClass(DbChangeReleaseCreateFO.class);
        verify(releases).createRelease(eq("tenant"), eq("bot"), captured.capture());
        assertEquals("lisi", captured.getValue().getCreatorAccount());
    }

    @Test
    public void replayAfterPreviewExpiryOrPromotionDoesNotResolveOrCreateAgain() {
        service.create("tenant", "bot", form());
        when(links.resolveForRelease(anyString(), anyString())).thenThrow(new ErrorMessageException("expired"));
        var result = service.create("tenant", "another-bot", form());
        assertEquals("EXISTING", result.creationResult()); assertEquals(Long.valueOf(500), result.releaseId());
        assertEquals(List.of(12L, 51L), result.sourceTicketIds());
        verify(links, times(1)).resolveForRelease(anyString(), anyString());
        verify(releases, times(1)).createRelease(anyString(), anyString(), any());
    }

    @Test
    public void sameTokenCanBeSubmittedByAnotherFlowAndTenantStillCannotReplay() {
        service.create("tenant", "bot", form());
        var fo = form(); fo.setExternalFlowId("another-flow");
        var second = service.create("tenant", "bot", fo);
        assertEquals("CREATED", second.creationResult());
        assertEquals(2, receipts.size());
        when(links.resolveForRelease(eq("foreign"), anyString())).thenThrow(new ErrorMessageException("foreign tenant"));
        assertThrows(ErrorMessageException.class, () -> service.create("foreign", "bot", form()));
        verify(releases, times(2)).createRelease(anyString(), anyString(), any());
        verify(transactions).rollback(tx);
    }

    @Test
    public void failedFlowCanRetrySamePreviewTokenWithAnotherFlow() {
        when(releases.createRelease(eq("tenant"), eq("bot"), any())).thenThrow(new ErrorMessageException("source not ready"));
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", "bot", form()));
        var retry = form(); retry.setExternalFlowId("ding-instance-retry");
        when(releases.createRelease(eq("tenant"), eq("bot"), any())).thenReturn(createdRelease());
        var result = service.create("tenant", "bot", retry);
        assertEquals("CREATED", result.creationResult());
    }

    private OpenDbChangeReleaseCreateVO createdRelease() {
        var created = new OpenDbChangeReleaseCreateVO();
        created.setReleaseId(501L); created.setReleaseNo("REL-501"); created.setTicketId(301L);
        return created;
    }

    @Test
    public void sameFlowCannotChangeTokenExecutionModeOrPayload() {
        service.create("tenant", "bot", form());
        var token = form(); token.setSelectionToken("bB1234567890cDef");
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", "bot", token));
        var mode = form(); mode.setExecutionMode(ReleaseExecutionMode.AUTO);
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", "bot", mode));
        var title = form(); title.setTitle("different");
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", "bot", title));
        verify(releases, times(1)).createRelease(anyString(), anyString(), any());
    }

    @Test
    public void invalidExpiredOrForeignSelectionAbortsBeforeCreationAndRollsBack() {
        when(links.resolveForRelease(anyString(), anyString())).thenThrow(new ErrorMessageException("invalid or expired"));
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", "bot", form()));
        verify(releases, never()).createRelease(anyString(), anyString(), any());
        verify(mapper, never()).complete(any()); verify(transactions).rollback(tx);
    }

    @Test
    public void sourceEligibilityFailureRollsBackWithoutCompletingReceipt() {
        when(releases.createRelease(anyString(), anyString(), any())).thenThrow(new ErrorMessageException("source occupied"));
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", "bot", form()));
        verify(mapper, never()).complete(any()); verify(transactions).rollback(tx);
    }

    @Test
    public void receiptPersistenceFailureRollsBackCreationTransaction() {
        when(mapper.complete(any())).thenReturn(0);
        assertThrows(IllegalStateException.class, () -> service.create("tenant", "bot", form()));
        verify(transactions).rollback(tx); verify(transactions, never()).commit(any());
    }

    @Test
    public void requiresCallerExplicitExecutionModeAndRealFlowId() {
        assertThrows(ErrorMessageException.class, () -> service.create(null, "bot", form()));
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", null, form()));
        var fo = form(); fo.setExecutionMode(null);
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", "bot", fo));
        fo.setExecutionMode(ReleaseExecutionMode.AUTO); fo.setExternalFlowId("null");
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", "bot", fo));
        fo.setExternalFlowId("flow"); fo.setSelectionToken("invalid");
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", "bot", fo));
        verifyNoInteractions(links, releases, mapper);
    }
    @Test
    public void httpRouteBindsAuthenticatedCallerAndReturnsDistinctIdsInSuccessEnvelope() throws Exception {
        var controller = new com.clougence.clouddm.console.web.controller.openapi.DbChangeOpenApi();
        ReflectionTestUtils.setField(controller, "releaseSelectionCreateService", service);
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
            .post("/api/open/dbchange/releases/create-by-token")
            .requestAttr(com.clougence.clouddm.console.web.service.auth.RdpUserService.PUID, "tenant")
            .requestAttr(com.clougence.clouddm.console.web.service.auth.RdpUserService.UID, "bot")
            .contentType("application/json").content(com.clougence.utils.JsonUtils.toJson(form())))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("1"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.creationResult").value("CREATED"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.releaseId").value(500))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.ticketId").value(300))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.sourceTicketIds[0]").value(12))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.sourceTicketIds[1]").value(51));
    }

    @Test
    public void httpRejectsMissingExecutionModeBeforeWritingReceipt() throws Exception {
        var controller = new com.clougence.clouddm.console.web.controller.openapi.DbChangeOpenApi();
        ReflectionTestUtils.setField(controller, "releaseSelectionCreateService", service);
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
        var fo = form(); fo.setExecutionMode(null);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
            .post("/api/open/dbchange/releases/create-by-token")
            .contentType("application/json").content(com.clougence.utils.JsonUtils.toJson(fo)))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        verifyNoInteractions(links, releases, mapper);
    }

}
