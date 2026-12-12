package com.clougence.clouddm.console.web.component.bridge;

import static org.junit.Assert.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.component.publiclink.PublicSnapshotWriter;
import com.clougence.clouddm.console.web.model.fo.openapi.DbChangeLedgerPreviewFO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.GovLedgerTicketVO;
import com.clougence.clouddm.console.web.service.governance.GovLedgerService;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.access.TicketDbStmtDal;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.model.approval.*;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;
import com.clougence.utils.JsonUtils;

public class TicketSelectionPublicLinkServiceTest {
    private static final String TOKEN = "aB1234567890cDef";
    private TicketSelectionPublicLinkService service;
    private DmApprovalMapper approvals;
    private GovLedgerService ledger;
    private TicketDbStmtDal statements;
    private ReleasePublicLinkService releaseLinks;
    private PublicSnapshotWriter writer;
    private DmApprovalDO first, second;

    @Before
    public void setup() {
        service = new TicketSelectionPublicLinkService();
        var dal = mock(ApprovalDal.class);
        approvals = mock(DmApprovalMapper.class);
        when(dal.approvalMapper()).thenReturn(approvals);
        statements = mock(TicketDbStmtDal.class, RETURNS_DEEP_STUBS);
        ledger = mock(GovLedgerService.class);
        releaseLinks = mock(ReleasePublicLinkService.class);
        writer = mock(PublicSnapshotWriter.class);
        ReflectionTestUtils.setField(service, "approvalDal", dal);
        ReflectionTestUtils.setField(service, "ticketDbStmtDal", statements);
        ReflectionTestUtils.setField(service, "govLedgerService", ledger);
        ReflectionTestUtils.setField(service, "releasePublicLinkService", releaseLinks);
        ReflectionTestUtils.setField(service, "snapshotWriter", writer);
        first = ticket(51, "LOW");
        second = ticket(12, "HIGH");
        when(approvals.selectBatchIds(anyCollection())).thenReturn(List.of(first, second));
        when(ledger.list(eq("tenant"), any())).thenReturn(List.of(candidate(51), candidate(12)));
        long expiry = System.currentTimeMillis() + 86_400_000L;
        when(releaseLinks.reserveSelectionLink(eq("tenant"), anyList()))
            .thenReturn(new ReleasePublicLinkService.ReservedSelection(TOKEN, expiry));
        when(releaseLinks.selectionLink(TOKEN)).thenReturn("https://ops.example.com/public/release/" + TOKEN + ".html");
        when(releaseLinks.resolveSelectionToken("tenant", TOKEN))
            .thenReturn(new ReleasePublicLinkService.SelectionGrant("tenant", List.of(12L, 51L), expiry));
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

    @Test
    public void createReservesTheSingleReleasePathTokenAndRendersSelection() {
        var preview = service.create("tenant", form(51L, 12L));
        assertEquals("https://ops.example.com/public/release/" + TOKEN + ".html", preview.ticketLink());
        assertEquals("高", preview.riskLevel());
        verify(releaseLinks).reserveSelectionLink("tenant", List.of(12L, 51L));
        verify(writer).writeSelectionAtReleasePath(eq(TOKEN), argThat(selection ->
            selection.tickets().size() == 2
                && "orders".equals(selection.tickets().get(0).groups().get(0).dbName())
                && selection.tickets().get(0).groups().get(0).sqlContent().contains("UPDATE orders")));
        String json = JsonUtils.toJson(writerCapture());
        for (String internalField : List.of("primaryUid", "ownerUid", "execDetail", "tokenCipher", "password")) {
            assertFalse(json, json.contains("\"" + internalField + "\""));
        }
    }

    private Object writerCapture() {
        var captor = org.mockito.ArgumentCaptor.forClass(com.clougence.clouddm.console.web.model.vo.openapi.PublicTicketSelectionVO.class);
        verify(writer).writeSelectionAtReleasePath(eq(TOKEN), captor.capture());
        return captor.getValue();
    }

    @Test
    public void snapshotWriteFailureFailsTheRequest() {
        doThrow(new IllegalStateException("disk full")).when(writer).writeSelectionAtReleasePath(eq(TOKEN), any());
        assertThrows(IllegalStateException.class, () -> service.create("tenant", form(12L, 51L)));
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
        verifyNoInteractions(releaseLinks, writer);
    }

    @Test
    public void emptyDuplicateNullNegativeAndExcessIdsAreRejected() {
        for (DbChangeLedgerPreviewFO fo : List.of(form(), form(1L, 1L), form((Long) null), form(-1L))) {
            assertThrows(ErrorMessageException.class, () -> service.create("tenant", fo));
        }
        var fo = new DbChangeLedgerPreviewFO(); fo.setTicketIds(java.util.stream.LongStream.rangeClosed(1, 51).boxed().toList());
        assertThrows(ErrorMessageException.class, () -> service.create("tenant", fo));
        verifyNoInteractions(approvals, ledger);
    }

    @Test
    public void sixteenCharTokenResolvesThroughTheReleaseService() {
        assertEquals(List.of(12L, 51L), service.resolveForRelease("tenant", TOKEN).ticketIds());
        verify(releaseLinks).resolveSelectionToken("tenant", TOKEN);
    }

    @Test
    public void foreignTicketTenantIsRejectedDuringResolution() {
        first.setPrimaryUid("other");
        assertThrows(ErrorMessageException.class, () -> service.resolveForRelease("tenant", TOKEN));
    }

    @Test
    public void tamperedOrExpiredTokenDoesNotExposeSql() {
        when(releaseLinks.resolveSelectionToken("tenant", "BB1234567890cDef"))
            .thenThrow(new ErrorMessageException("Temporary token does not exist or has expired"));
        clearInvocations(statements.stmtMapper());
        assertThrows(ErrorMessageException.class, () -> service.resolveForRelease("tenant", "BB1234567890cDef"));
        verify(statements.stmtMapper(), never()).queryByTicketId(anyLong());
    }
}