/*
 * Copyright 2026 杭州开云集致科技有限公司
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
package com.clougence.clouddm.platform.dal.mapper.prodrelease;

import java.util.Date;
import java.util.List;

import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.clougence.clouddm.platform.dal.model.prodrelease.DmProdReleaseDO;

public interface DmProdReleaseMapper extends BaseMapper<DmProdReleaseDO> {

    /**
     * Conditional status update — the single point for release state transitions.
     * Returns affected rows: 0 = illegal transition or concurrent conflict (idempotent no-op).
     */
    int transitStatus(@Param("id") long id, @Param("toStatus") String toStatus, @Param("expectedFrom") List<String> expectedFrom);

    /**
     * Single-field update for approval_id (written after ticket creation).
     */
    int updateActiveTicketId(@Param("id") long id, @Param("ticketId") long ticketId);

    int updateApprovalId(@Param("id") long id, @Param("approvalId") long approvalId);

    /**
     * Single-field update for gate_result (stores merge snapshot / rejection evidence).
     */
    int updateGateResult(@Param("id") long id, @Param("gateResult") String gateResult);

    DmProdReleaseDO queryById(@Param("id") long id);

    /**
     * Lookup by release number (used by open API release-return endpoint).
     */
    DmProdReleaseDO queryByReleaseNo(@Param("releaseNo") String releaseNo);

    /**
     * Locking read (FOR UPDATE) — serializes concurrent release-stmt job completion
     * callbacks per release (completion-aggregation race fix, 2026-09-12).
     */
    DmProdReleaseDO selectByIdForUpdate(@Param("id") long id);

    /**
     * Paginated list with tenant filter on primary_uid.
     * since: optional lower bound on gmt_create (null = no time filter).
     * finished: true = only closed releases (DONE/REJECTED/CANCELLED plus a whole-release
     * RETURNED), false = only the rest, null = both. Partitions the list for the 未完结 /
     * 已完结 tabs; it composes with {@code status} rather than replacing it (the status
     * dropdown still narrows one state).
     */
    IPage<DmProdReleaseDO> listByConditionAndPage(
        Page<?> page,
        @Param("puid") String puid,
        @Param("status") String status,
        @Param("since") Date since,
        @Param("finished") Boolean finished);

    /**
     * List all non-terminal (active) releases. Used by schema drift patrol (sub-task C)
     * to build the EXEMPT_ACTIVE table set.
     */
    List<DmProdReleaseDO> listActive();
}
