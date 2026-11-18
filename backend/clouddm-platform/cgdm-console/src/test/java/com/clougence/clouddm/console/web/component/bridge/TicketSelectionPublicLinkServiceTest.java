package com.clougence.clouddm.console.web.component.bridge;

import static org.junit.Assert.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeLedgerPreviewFO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.GovLedgerTicketVO;
import com.clougence.clouddm.console.web.service.governance.GovLedgerService;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.mapper.approval.DmTicketSelectionLinkMapper;
import com.clougence.clouddm.platform.dal.model.approval.*;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.utils.JsonUtils;

public class TicketSelectionPublicLinkServiceTest {
    private TicketSelectionPublicLinkService service;
    private DmApprovalMapper approvals;
    private DmTicketSelectionLinkMapper links;
    private GovLedgerService ledger;
    private TicketDbStmtDal statements;
    private DmApprovalDO first, second;
    private final Map<String, DmTicketSelectionLinkDO> stored = new ConcurrentHashMap<>();
    private final AtomicInteger writes = new AtomicInteger();

    @Before
    public void setup() {
        service = new TicketSelectionPublicLinkService();
        var dal = mock(ApprovalDal.class);
        approvals = mock(DmApprovalMapper.class);
        when(dal.approvalMapper()).thenReturn(approvals);
        statements = mock(TicketDbStmtDal.class, RETURNS_DEEP_STUBS);
        links = mock(DmTicketSelectionLinkMapper.class);
        ledger = mock(GovLedgerService.class);
        var system = mock(SystemDal.class);
        when(system.fetchSystemConf("dingBridgePublicBaseUrl", String.class)).thenReturn("https://ops.example.com");
        ReflectionTestUtils.setField(service, "approvalDal", dal);
        ReflectionTestUtils.setField(service, "ticketDbStmtDal", statements);
        ReflectionTestUtils.setField(service, "linkMapper", links);
        ReflectionTestUtils.setField(service, "govLedgerService", ledger);
        ReflectionTestUtils.setField(service, "systemDal", system);
        first = ticket(51, "LOW"); second = ticket(12, "HIGH");
        when(approvals.selectBatchIds(anyCollection())).thenReturn(List.of(first, second));
        when(ledger.list(eq("tenant"), any())).thenReturn(List.of(candidate(51), candidate(12)));
        when(links.queryBySelection(anyString())).thenAnswer(call -> {
            var row = stored.get(call.getArgument(0));
            return row != null && row.getExpireAt().after(new Date()) ? row : null;
        });
        when(links.queryByToken(anyString())).thenAnswer(call -> stored.values().stream()
            .filter(row -> row.getTokenHash().equals(call.getArgument(0)) && row.getExpireAt().after(new Date())).findFirst().orElse(null));
        when(links.insertOrRenew(any())).thenAnswer(call -> {
            DmTicketSelectionLinkDO row = call.getArgument(0);
            stored.compute(row.getSelectionHash(), (key, old) -> {
                if (old == null || !old.getExpireAt().after(new Date())) { writes.incrementAndGet(); return row; }
                return old;
            });
            return 1;
        });
        DmTicketDbStmtDO group = new DmTicketDbStmtDO();
        group.setId(4L); group.setDbName("orders"); group.setSqlContent("UPDATE orders SET active=1 WHERE id=1;");
        group.setExecStatus("PENDING");
        when(statements.stmtMapper().queryByTicketId(anyLong())).thenReturn(List.of(group));
    }

    private DmApprovalDO ticket(long id, String risk) {
        var row = new DmApprovalDO(); row.setId(id); row.setPrimaryUid("tenant"); row.setProjectGroupId(9L);
        row.setApproBiz(ApprovalBiz.DM_CHANGE); row.setTicketStatus(ApprovalStatus.WAIT_RELEASE); row.setTicketTitle("工单" + id);
        var mo = new ApprovalMO(); mo.setTicketType("PROD_DML"); mo.setRiskLevel(risk);
        mo.setProjectName("灵启项目"); mo.setProjectGroupName("智能创作"); row.setTicketInfo(JsonUtils.toJson(mo));
        return row;
    }
    private GovLedgerTicketVO candidate(long id) { var row = new GovLedgerTicketVO(); row.setTicketId(id); return row; }
    private DbChangeLedgerPreviewFO form(Long... ids) { var fo = new DbChangeLedgerPreviewFO(); fo.setTicketIds(java.util.Arrays.asList(ids)); return fo; }
    private String token(String url) { return url.substring(url.indexOf("token=") + 6); }

    @Test
    public void commandResolutionChecksPreviewExpiryAndCallerOwnership() {
        String token = token(service.create("tenant", form(51L, 12L)).ticketLink());
        assertEquals(List.of(12L, 51L), service.resolveForRelease("tenant", token).ticketIds());
        assertThrows(ErrorMessageException.class, () -> service.resolveForRelease("other", token));
        first.setPrimaryUid("other");
        assertThrows(ErrorMessageException.class, () -> service.resolveForRelease("tenant", token));
        first.setPrimaryUid("tenant");
        stored.values().iterator().next().setExpireAt(new Date(1));
        assertThrows(ErrorMessageException.class, () -> service.resolveForRelease("tenant", token));
    }

    @Test
    public void reorderedSetReusesPersistentLinkWithoutNewRowsOrExtendingExpiry() {
        var created = service.create("tenant", form(51L, 12L));
        Date expiry = stored.values().iterator().next().getExpireAt();
        when(ledger.list(eq("tenant"), any())).thenReturn(List.of()); // Already merged: original valid link remains usable.
        first.setProjectGroupId(8L); // Reuse depends on the ID set, not current group membership.
        var reused = service.create("tenant", form(12L, 51L));
        assertEquals(created.ticketLink(), reused.ticketLink());
        assertEquals("高", reused.riskLevel());
        assertEquals(1, writes.get()); assertEquals(expiry, stored.values().iterator().next().getExpireAt());
        var publicDetail = service.detail(token(created.ticketLink()));
        assertEquals(List.of("12", "51"), publicDetail.tickets().stream().map(t -> t.ticketId()).toList());
        assertEquals("orders", publicDetail.tickets().get(0).groups().get(0).dbName());
        assertTrue(publicDetail.tickets().get(0).groups().get(0).sqlContent().contains("UPDATE orders"));
        String json = JsonUtils.toJson(publicDetail);
        for (String internalField : List.of("primaryUid", "ownerUid", "execDetail", "tokenCipher", "password")) {
            assertFalse(json, json.contains("\"" + internalField + "\""));
        }
    }

    @Test
    public void reuseKeyOnlyContainsTicketSetAndRiskIsRecomputed() {
        var original = service.create("tenant", form(12L, 51L));
        // Simulate ownership transfer: same global ticket IDs still resolve to the same reusable link.
        first.setPrimaryUid("other"); second.setPrimaryUid("other");
        var mo = JsonUtils.toObj(second.getTicketInfo(), ApprovalMO.class); mo.setRiskLevel("CRITICAL"); second.setTicketInfo(JsonUtils.toJson(mo));
        var reused = service.create("other", form(51L, 12L));
        assertEquals(original.ticketLink(), reused.ticketLink()); assertEquals("极高", reused.riskLevel());
        assertEquals(1, writes.get());
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", form(12L, 51L)));
    }

    @Test
    public void expiryRenewsLinkAndOldTokenIsRejected() {
        var original = service.create("tenant", form(12L, 51L));
        stored.values().iterator().next().setExpireAt(new Date(1));
        assertThrows(ErrorMessageException.class, () -> service.detail(token(original.ticketLink())));
        var renewed = service.create("tenant", form(51L, 12L));
        assertNotEquals(original.ticketLink(), renewed.ticketLink()); assertEquals(2, writes.get());
        assertThrows(ErrorMessageException.class, () -> service.detail(token(original.ticketLink())));
        assertNotNull(service.detail(token(renewed.ticketLink())));
    }

    @Test
    public void concurrentCallsReadTheDatabaseWinner() throws Exception {
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        var firstLookups = new AtomicInteger();
        when(links.queryBySelection(anyString())).thenAnswer(call -> {
            if (firstLookups.incrementAndGet() <= 2) { barrier.await(5, java.util.concurrent.TimeUnit.SECONDS); return null; }
            return stored.get(call.getArgument(0));
        });
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var a = executor.submit(() -> service.create("tenant", form(12L, 51L)));
            var b = executor.submit(() -> service.create("tenant", form(51L, 12L)));
            assertEquals(a.get(10, java.util.concurrent.TimeUnit.SECONDS).ticketLink(), b.get(10, java.util.concurrent.TimeUnit.SECONDS).ticketLink());
            assertEquals(1, writes.get());
        } finally { executor.shutdownNow(); }
    }

    @Test
    public void missingForeignNonLedgerAndWrongGroupCannotCreateLinks() {
        assertThrows(ErrorMessageException.class, () -> service.create("other", form(12L, 51L)));
        first.setProjectGroupId(8L);
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", form(12L, 51L)));
        first.setProjectGroupId(9L);
        when(ledger.list(eq("tenant"), any())).thenReturn(List.of(candidate(12)));
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", form(12L, 51L)));
        when(approvals.selectBatchIds(anyCollection())).thenReturn(List.of(first));
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", form(12L, 51L)));
        assertEquals(0, writes.get());
    }

    @Test
    public void emptyDuplicateNullNegativeAndExcessIdsAreRejected() {
        for (DbChangeLedgerPreviewFO fo : List.of(form(), form(1L, 1L), form((Long) null), form(-1L))) {
            assertThrows(ErrorMessageException.class, () -> service.create("tenant", fo));
        }
        var fo = new DbChangeLedgerPreviewFO(); fo.setTicketIds(java.util.stream.LongStream.rangeClosed(1, 51).boxed().toList());
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", fo));
        verifyNoInteractions(approvals, ledger, links);
    }

    @Test
    public void tamperedTokenAndMovedTicketDoNotExposeSql() {
        var created = service.create("tenant", form(12L, 51L));
        String validToken = token(created.ticketLink());
        String bad = (validToken.charAt(0) == 'A' ? "B" : "A") + validToken.substring(1);
        assertThrows(ErrorMessageException.class, () -> service.detail(bad));
        first.setPrimaryUid("other");
        assertThrows(ErrorMessageException.class, () -> service.detail(validToken));
        verify(statements.stmtMapper(), never()).queryByTicketId(anyLong());
    }
}
