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
package com.clougence.clouddm.console.web.service.governance;

import java.util.List;

import com.clougence.clouddm.console.web.model.fo.prodrelease.GovLedgerDetailFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.GovLedgerExcludeFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.GovLedgerExclusionQueryFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.GovLedgerRestoreFO;
import com.clougence.clouddm.console.web.model.vo.govticket.GovTicketV2GroupVO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.GovLedgerExclusionVO;
import com.clougence.clouddm.console.web.model.vo.prodrelease.GovLedgerTicketVO;

/**
 * Ledger reads have no tenant filtering (D6); ownership writes enforce tenant and actor permissions.
 */
public interface GovLedgerService {

    /**
     * List all candidate pre-release tickets (FINISHED + PRE_DDL + all stmts SUCCESS),
     * with preDbs / prodDbs aggregated for cross-db merge into a release.
     */
    List<GovLedgerTicketVO> list(String puid);

    List<GovLedgerTicketVO> list(String puid, com.clougence.clouddm.console.web.model.fo.ownership.OwnershipFilterFO filter);

    void correctOwnership(String puid, String uid, boolean administrator,
        com.clougence.clouddm.console.web.model.fo.ownership.OwnershipCorrectFO fo);

    /**
     * Get all statement group details for a ticket across every pre-release db (read-only, no auth).
     */
    List<GovTicketV2GroupVO> detail(String puid, GovLedgerDetailFO fo);

    /**
     * Remove a ticket from the change ledger so it can no longer be offered to, or merged
     * into, a production release. Used when the change has already been executed on PROD
     * out-of-band and a replay would be a duplicate execution.
     * <p>
     * Only an administrator (primary account or maintainer) may act; the ticket must
     * currently be a ledger candidate and must not already be merged into a release.
     */
    void exclude(String puid, String uid, boolean administrator, GovLedgerExcludeFO fo);

    /** Put an excluded ticket back into the ledger. Same administrator gate as {@link #exclude}. */
    void restore(String puid, String uid, boolean administrator, GovLedgerRestoreFO fo);

    /** Active exclusions, newest first, for the restore surface. */
    List<GovLedgerExclusionVO> listExclusions(String puid, GovLedgerExclusionQueryFO fo);
}
