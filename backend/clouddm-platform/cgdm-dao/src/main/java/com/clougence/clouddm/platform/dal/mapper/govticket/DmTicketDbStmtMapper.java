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
package com.clougence.clouddm.platform.dal.mapper.govticket;

import java.util.List;

import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.clougence.clouddm.platform.dal.model.govticket.DmTicketDbStmtDO;

public interface DmTicketDbStmtMapper extends BaseMapper<DmTicketDbStmtDO> {

    List<DmTicketDbStmtDO> queryByTicketId(@Param("ticketId") long ticketId);

    DmTicketDbStmtDO queryById(@Param("id") long id);

    List<DmTicketDbStmtDO> queryByDsAndDb(@Param("dsId") long dsId, @Param("dbName") String dbName);

    int updateExecStatus(@Param("id") long id, @Param("execStatus") String execStatus, @Param("execDetail") String execDetail);

    /**
     * Update sql_content + precheck_result + reset exec_status to PENDING + clear exec_detail
     * for a stmt group during resubmit (REVISION -> WAIT_APPROVAL). The stmt id stays the same
     * (in-place edit) so snapshot rows and release source pointers remain valid.
     */
    int updateSqlForRevision(@Param("id") long id, @Param("sqlContent") String sqlContent,
                             @Param("precheckResult") String precheckResult);

    /**
     * B6 M2: write the segment runtime state JSON (dm_ticket_db_stmt.exec_segments).
     * ONLY legal inside the advanceSegment ticket-row-lock window (same transaction as the
     * exec_status write); {@code null} clears the runtime (resubmit reset — the fresh
     * authoritative precheck recomputes the plan from scratch).
     */
    int updateExecSegments(@Param("id") long id, @Param("execSegments") String execSegments);

    /**
     * Latch a segmented group into the execution-unit model once its DML_BATCH failure has a
     * durable revision boundary (the group detail then returns {@code execution}). Execution still
     * runs through the segment chain — the model version only opens the revision surface.
     */
    int updateExecutionModelVersion(@Param("id") long id, @Param("version") Integer version);
}
