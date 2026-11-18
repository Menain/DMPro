package com.clougence.clouddm.console.web.util;

import static org.junit.Assert.*;

import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.clougence.clouddm.console.web.constants.RdpTicketProcessActivityStatus;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalProcessStatus;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalProcessActivityDO;
import com.clougence.utils.JsonUtils;

public class ExternalApprovalActivityConversionTest {
    private DmApprovalProcessActivityDO legacyActivity(String status) {
        var row = new DmApprovalProcessActivityDO();
        row.setActivityId("ext-1730000000000");
        row.setActivityTitle("External Approval");
        row.setTaskStatus(status);
        row.setContext("  " + JsonUtils.toJson(Map.of("userName", "reviewer", "remark", "review comment", "finishTime", new Date())));
        return row;
    }

    @Test
    public void existingObjectContextRestoresApprovedAndRejectedDetails() {
        for (String status : List.of("COMPLETED", "REFUSE")) {
            var visible = RdpConvertUtils.convertToTicketActivityVO(ApprovalProcessStatus.FINISH, legacyActivity(status));
            assertEquals(1, visible.size());
            assertEquals(RdpTicketProcessActivityStatus.valueOf(status), visible.get(0).getActivityStatus());
            assertEquals("review comment", visible.get(0).getRemark());
            assertEquals(List.of("reviewer"), visible.get(0).getApprovalUserList());
            assertNotNull(visible.get(0).getFinishTime());
        }
    }

    @Test
    public void existingCancellationAndClosedActivitiesRemainReadable() {
        var cancelled = RdpConvertUtils.convertToTicketActivityVO(ApprovalProcessStatus.CLOSED, legacyActivity("CANCELED"));
        assertEquals(1, cancelled.size());
        assertEquals(RdpTicketProcessActivityStatus.CANCELED, cancelled.get(0).getActivityStatus());
        assertEquals(List.of("reviewer"), cancelled.get(0).getApprovalUserList());
        assertTrue(RdpConvertUtils.convertToTicketActivityVO(ApprovalProcessStatus.CLOSED, legacyActivity("CLOSE")).isEmpty());
    }

    @Test
    public void existingObjectStatusTakesPrecedenceOverRowStatus() {
        var row = legacyActivity("COMPLETED");
        row.setContext("{\"status\":\"REFUSE\",\"userName\":\"reviewer\"}");
        assertEquals(RdpTicketProcessActivityStatus.REFUSE,
            RdpConvertUtils.convertToTicketActivityVO(ApprovalProcessStatus.FINISH, row).get(0).getActivityStatus());
    }

    @Test
    public void normalArrayActivitiesKeepMultipleReviewersAndTheirComments() {
        var row = legacyActivity("COMPLETED");
        row.setActivityId("provider-node");
        row.setContext("[{\"status\":\"COMPLETED\",\"userName\":\"alice\",\"remark\":\"approved\"},"
            + "{\"status\":\"REFUSE\",\"userName\":\"bob\",\"remark\":\"rejected\"}]");
        var visible = RdpConvertUtils.convertToTicketActivityVO(ApprovalProcessStatus.FINISH, row);
        assertEquals(2, visible.size());
        assertEquals("approved", visible.get(0).getRemark());
        assertEquals(List.of("alice"), visible.get(0).getApprovalUserList());
        assertEquals("rejected", visible.get(1).getRemark());
        assertEquals(List.of("bob"), visible.get(1).getApprovalUserList());
    }
}
