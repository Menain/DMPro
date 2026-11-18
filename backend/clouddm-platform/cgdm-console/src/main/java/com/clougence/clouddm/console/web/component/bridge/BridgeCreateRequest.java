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
package com.clougence.clouddm.console.web.component.bridge;

import java.util.List;

import lombok.Getter;
import lombok.Setter;

/**
 * flows/create request body (task 10-09-dingtalk-approval-bridge, design §2.1 — single-side
 * proposal, bilateral confirmation at联调). Wire shape:
 * <pre>
 * {"bizType":"TICKET|RELEASE","bizId":"&lt;ticketId|releaseId&gt;","bizNo":"&lt;工单号|releaseNo&gt;",
 *  "title":"...","applicant":{"account":"...","name":"..."},"summary":"≤200 chars",
 *  "context":{"puid":"...","approBiz":"PROD_DML|DM_PROD_RELEASE","round":1},
 *  "ticketTitles":["商品配置批量更新","订单索引调整"]}
 * </pre>
 * {@code (bizType,bizId)} is the bridge-side dedup key — repeated creates for the same pair
 * return the SAME flowId ({@code duplicated=true}) instead of spawning a second DingTalk
 * instance (the double-send safety net behind the local row-level CAS claims).
 * <p>
 * {@code ticketTitles} (task 11-14-bridge-ticket-titles, ADDITIVE): RELEASE-only plain-title
 * array of the source tickets merged into the release — e.g.
 * {@code {"bizType":"RELEASE","bizId":"25",…,"ticketTitles":["商品配置批量更新","订单索引调整"]}} —
 * rendered as the ticket checklist of the autoOps/DingTalk approval form. TICKET flows (and
 * releases whose titles cannot be resolved) keep it null. The same unknown-key tolerance (§10.2)
 * that covers {@code round} makes the field invisible to a not-yet-upgraded bridge — zero
 * breakage.
 */
@Getter
@Setter
public class BridgeCreateRequest {

    private String    bizType;
    private String    bizId;
    private String    bizNo;
    private String    title;
    private Applicant applicant;
    /** Release: applicant change description (≤2048 chars). Other tickets: SQL summary (≤200 chars). */
    private String    summary;
    /** Three-day read-only public release detail URL; release flows only. */
    private String    releaseLink;
    /**
     * Plain titles of the source tickets merged into this release — deduped and ordered by the
     * release stmt rows, capped at 100 entries (first 99 + the aggregate tail "等共 N 个工单",
     * a fixed cross-system payload copy — NOT i18n'd). Task 11-14-bridge-ticket-titles,
     * ADDITIVE: RELEASE flows only; TICKET flows and unresolvable/degraded lookups keep this
     * null, serialized as a JSON null exactly like {@link #releaseLink} (no special-casing —
     * JsonUtils' mapper writes nulls as-is). Unknown-key tolerance (§10.2) keeps a
     * not-yet-upgraded bridge unaffected.
     */
    private List<String> ticketTitles;
    private Context   context;

    @Getter
    @Setter
    public static class Applicant {
        /** platform account uid of the applicant (ticket ownerUid / release creator). */
        private String account;
        /** display name (degrades to the raw account when the lookup fails). */
        private String name;
        private String dingUserId;
        private String dingDeptId;

        public Applicant() {
        }

        public Applicant(String account, String name) {
            this.account = account;
            this.name = name;
        }
    }

    @Getter
    @Setter
    public static class Context {
        /** tenant realm (primary uid). */
        private String puid;
        /** ticket type (PROD_DML) or DM_PROD_RELEASE for release approval rows. */
        private String approBiz;
        /**
         * Approval round of this initiation (ADR-012, additive 2026-10-11): dm_approval.approval_round
         * at send time — 1 for a first send, N+1 after each release-resubmit round reset. The
         * bridge is asked to persist it with the (bizType,bizId)↔flowId mapping and echo it back
         * as externalRound on inbound commands (ROUND_MISMATCH guard). Unknown-key tolerance
         * (§10.2) makes this invisible to a not-yet-upgraded bridge — zero breakage.
         */
        private Integer round;
        private String riskLevel;
        private String projectId;
        private String projectName;
        private String projectGroupId;
        private String projectGroupName;

        public Context() {
        }

        public Context(String puid, String approBiz) {
            this.puid = puid;
            this.approBiz = approBiz;
        }
    }
}
