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
package com.clougence.clouddm.console.web.service.permpgroup;

import java.util.List;

import com.clougence.clouddm.console.web.model.vo.permpgroup.DingDeptVO;

/**
 * DingTalk department → permission-group mapping (task 10-25-dept-permgroup-mapping).
 * All raw claim values are UNTRUSTED external input and are normalized exclusively through
 * {@link com.clougence.clouddm.console.web.util.DingDeptClaimParser}.
 */
public interface PermGroupDeptService {

    /**
     * R2 — passive dictionary precipitation on every OIDC callback login (new AND existing
     * users): parse + zip the raw claims and upsert dm_dingtalk_dept (deptId unique per tenant,
     * a non-null observed name overwrites, a null name keeps the previously precipitated one,
     * last_seen refreshes). Blank/unparsable input is a no-op. Exceptions MAY propagate — the
     * caller (CallbackController) owns the never-block-login try/catch.
     */
    void upsertDictOnLogin(String puid, String rawDeptIds, String rawDeptNames);

    /**
     * R8 — read-only dictionary listing for the binding-form dropdown, last_seen descending.
     */
    List<DingDeptVO> listDict(String puid);

    /**
     * R4/R5/R7/R16 — login-time dept→permission-group reconcile (design §14), wired at TWO points
     * that share this single method: ①first provisioning (LoginServiceImpl.loginByProvider, after
     * a successful addProviderUser — a brand-new user reconciles from an empty membership, which
     * reproduces exactly the old first-provision auto-grant semantics) and ②every existing-user
     * OIDC direct login (CallbackController, after login success and BEFORE the needMfa branch so
     * MFA users are reconciled too). Semantics:
     * <ul>
     * <li>no dept claim (any non-OIDC provider, unset claims) → zero action, fully dormant
     *     (R16④ — dormancy gate unchanged);</li>
     * <li>match the tenant's group↔dept bindings, union over multiple departments;
     *     missing/inactive/foreign-tenant groups are skipped with a log;</li>
     * <li>match non-empty → idempotently ADD the difference (matched − current memberships);
     *     when the configured default group D (RootUserConfig oidcDeptDefaultPermGroupId) is
     *     valid, the user is currently in D and D is not among the matched groups → REMOVE
     *     from D (R16② user ruling 2026-10-26: unconditional revoke — the member table has no
     *     source column, manually-added D members are revoked as well, accepted);</li>
     * <li>match empty → backfill ADD of D when valid and not already a member (R16③ — keeps the
     *     "no bound group ⇒ always in the default group" invariant; an admin's manual removal is
     *     re-added on the next login, accepted); D unset/invalid → no-op;</li>
     * <li>bound groups NEVER revoke each other — only the default group participates in removal;</li>
     * <li>every add/remove goes through the existing materializing membership engine and writes an
     *     ADD/REMOVE_PERM_GROUP_MEMBER audit row (subject = the real root uid, SYSTEM_AUTO channel,
     *     synthetic URI) — ONLY when an actual change happened, so repeated logins stay zero-audit
     *     zero-noise (R16⑤);</li>
     * <li>NEVER throws: provisioning/login transactions are already committed and login must not
     *     be blocked (R5/R16⑥) — every failure degrades to an error log, per-group failures are
     *     isolated.</li>
     * </ul>
     */
    void reconcileOnLogin(String puid, String uid, String rawDeptIds, String rawDeptNames);
}
