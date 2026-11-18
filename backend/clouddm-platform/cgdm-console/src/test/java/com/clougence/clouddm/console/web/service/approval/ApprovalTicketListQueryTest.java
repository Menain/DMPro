package com.clougence.clouddm.console.web.service.approval;

import static org.junit.Assert.*;

import java.io.InputStream;
import java.util.List;
import java.util.Map;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.Before;
import org.junit.Test;

import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.ArgApprovalQueryObj;

/** List filtering must happen in SQL so pagination and totals exclude release approvals. */
public class ApprovalTicketListQueryTest {
    private static final String NAMESPACE = "com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper.";
    private Configuration configuration;

    @Before
    public void loadMapper() throws Exception {
        configuration = new Configuration();
        String resource = "mybatis/mapper/DmApprovalMapper.xml";
        try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(input);
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
    }

    @Test
    public void allAndSelfCreatedListsExcludeReleaseApprovalsBeforePagination() {
        for (var query : List.of(ArgApprovalQueryObj.builder().build(),
            ArgApprovalQueryObj.builder().uids(List.of("applicant")).build())) {
            String sql = listSql("listTicketByConditionAndPage", query);
            assertTrue(sql, sql.contains("WHERE appro_biz != 'DM_PROD_RELEASE'"));
            assertTrue(sql, sql.contains("primary_uid = ?"));
            assertTrue(sql, sql.contains("deleted = false"));
        }
    }

    @Test
    public void pendingListAndExplicitSearchCannotIncludeReleaseApprovals() {
        var query = ArgApprovalQueryObj.builder().ticketId(42L).ticketBizId("release-approval")
            .approvalPersonUid("approver").ticketTitleName("release").ticketStatus(ApprovalStatus.WAIT_EXEC)
            .ownershipTicketIds(List.of(42L)).build();
        String pending = listSql("listConfirmTicketByConditionAndPage", query);
        assertTrue(pending, pending.contains("WHERE a.appro_biz != 'DM_PROD_RELEASE'"));
        assertTrue(pending, pending.contains("AND a.id = ?"));
        assertTrue(pending, pending.contains("AND b.person_uid = ?"));
        String all = listSql("listTicketByConditionAndPage", query);
        assertTrue(all, all.contains("WHERE appro_biz != 'DM_PROD_RELEASE'"));
        assertTrue(all, all.contains("AND id = ?"));
    }

    @Test
    public void releaseApprovalsRemainAvailableToDetailsAndScheduler() {
        String detail = configuration.getMappedStatement(NAMESPACE + "queryById")
            .getBoundSql(Map.of("id", 42L)).getSql();
        String scheduled = configuration.getMappedStatement(NAMESPACE + "listUnFinishTicketIdList")
            .getBoundSql(Map.of()).getSql();
        assertFalse(detail, detail.contains("DM_PROD_RELEASE"));
        assertFalse(scheduled, scheduled.contains("DM_PROD_RELEASE"));
    }

    private String listSql(String method, ArgApprovalQueryObj query) {
        return configuration.getMappedStatement(NAMESPACE + method)
            .getBoundSql(Map.of("ticketQuery", query, "puid", "tenant"))
            .getSql().replaceAll("\\s+", " ").trim();
    }
}
