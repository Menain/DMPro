<template>
  <div class="page-shell page-shell--has-fab db-change-release-detail">
    <div class="page-shell__body page-shell__body--detail">
      <div class="release-detail-back">
        <Button type="primary" ghost @click="handleBack">
          {{ $t('fan-hui') }}
        </Button>
      </div>
      <div v-if="loading" class="gov-detail-loading">
        <Spin size="large" />
      </div>
      <template v-else-if="detail">
        <section class="page-section">
          <div class="page-section__title">{{ $t('gov-release-overview') }}</div>
          <div class="gov-overview-grid">
            <div class="gov-overview-item">
              <span class="gov-overview-label">{{ $t('ownership-title') }}</span>
              <span>{{ detail.projectName || $t('ownership-unassigned') }} / {{ detail.projectGroupName || '-' }}</span>
            </div>
            <div class="gov-overview-item">
              <span class="gov-overview-label">{{ $t('gov-release-no') }}</span>
              <span>{{ detail.releaseNo }}</span>
            </div>
            <div class="gov-overview-item">
              <span class="gov-overview-label">{{ $t('gov-release-title') }}</span>
              <span>{{ detail.title }}</span>
            </div>
            <div class="gov-overview-item">
              <span class="gov-overview-label">{{ $t('gov-release-status-label') }}</span>
              <Tag :color="statusColor(detail.status)">{{ releaseStatusText(detail.status) }}</Tag>
            </div>
            <div class="gov-overview-item">
              <span class="gov-overview-label">{{ $t('release-execution-mode') }}</span>
              <span>{{ $t(detail.executionMode === 'PER_TICKET_CONFIRM' ? 'release-execution-per-ticket' : 'release-execution-auto') }}</span>
            </div>
            <div v-if="detail.executeStatus" class="gov-overview-item">
              <span class="gov-overview-label">{{ $t('sqlExecution.snapshotProgress') }}</span>
              <span>{{ detail.executeStatus }}</span>
            </div>
            <div v-if="detail.executionUnitProgress" class="gov-overview-item">
              <span class="gov-overview-label">{{ $t('sqlExecution.unitProgressLabel') }}</span>
              <span>{{ detail.executionUnitProgress }}</span>
            </div>
            <div class="gov-overview-item">
              <span class="gov-overview-label">{{ $t('gov-release-creator') }}</span>
              <span>{{ detail.creatorDisplayName || $t('publicRelease.unknownCreator') }}</span>
            </div>
            <div v-if="detail.returnReason" class="gov-overview-item gov-overview-item--full">
              <span class="gov-overview-label">{{ $t('gov-release-return-reason-label') }}</span>
              <span class="gov-release-return-reason-text">{{ detail.returnReason }}</span>
            </div>
            <div class="gov-overview-item">
              <span class="gov-overview-label">{{ $t('chuang-jian-shi-jian') }}</span>
              <span>{{ formatDateTime(detail.gmtCreate) }}</span>
            </div>
          </div>
        </section>

        <p v-if="detail.executionMode === 'PER_TICKET_CONFIRM'" class="gov-release-confirmation-hint">
          {{ $t('release-execution-mode-hint') }}
          <span v-if="detail.activeTicketId">{{ $t('release-execution-current-ticket', { id: detail.activeTicketId }) }}</span>
          <span v-if="detail.status === 'PAUSED'">{{ $t('release-execution-paused-hint') }}</span>
        </p>

        <TicketProgress v-if="approvalBaseInfo" :ticket="approvalBaseInfo" />

        <!-- 审批进度和桥接数据随发布单详情一起刷新。 -->
        <section v-if="showBridgeOutbound" class="page-section bridge-outbound-section">
          <div class="page-section__title">{{ $t('ding-qiao-biao-ti') }}</div>
          <DingBridgeOutboundPanel
            :outbound-status="approvalBaseInfo.outboundStatus"
            :outbound-error="approvalBaseInfo.outboundError"
            :flow-id="approvalBaseInfo.approIdentity"
            :reissuing="bridgeReissuing"
            :can-reissue="canReissueFlow"
            :disabled="releaseWithdrawn"
            @reissue="handleReissueFlow"
          />
        </section>

        <Alert v-if="ghostReplayHint" type="warning" show-icon class="gov-ghost-replay-hint">
          {{ $t('gov-release-ghost-replay-hint') }}
        </Alert>
        <!-- B7 N3 发布链披露：分批源的生产重放为直接执行（长锁/超时风险黄旗） -->
        <Alert v-if="dmlBatchReplayHint" type="warning" show-icon class="gov-ghost-replay-hint">
          {{ $t('gov-release-dml-batch-replay-hint') }}
        </Alert>

        <section v-if="canReturnRelease || canCancelRelease || canManageReturnedRelease" class="page-section">
          <div class="gov-release-actions">
            <Button v-if="canReturnRelease" type="primary" ghost :disabled="releaseWithdrawn" :loading="returningRelease" @click="openReturnModal">
              {{ $t('gov-release-return-button') }}
            </Button>
            <Button v-if="canCancelRelease" type="error" ghost :disabled="releaseWithdrawn" :loading="cancellingRelease" @click="openCancelModal">
              {{ $t('gov-release-cancel-button') }}
            </Button>
            <template v-if="detail.status === 'RETURNED'">
              <Button type="primary" ghost :disabled="releaseWithdrawn" :loading="resubmitting" @click="openResubmitModal">
                {{ $t('gov-release-resubmit-button') }}
              </Button>
            </template>
          </div>
        </section>

        <section v-if="canExecuteModifiedRelease" class="page-section">
          <div class="gov-release-actions">
            <Button type="primary" :loading="executingRelease" :disabled="releaseWithdrawn" @click="handleExecuteModifiedRelease">
              {{ $t('publicRelease.resubmitExecution') }}
            </Button>
          </div>
        </section>

        <section v-if="canAdminRepairRelease" class="page-section">
          <div class="page-section__title">{{ $t('publicRelease.adminRepair.title') }}</div>
          <p class="gov-admin-repair-hint">{{ $t('publicRelease.adminRepair.hint') }}</p>
          <div class="gov-release-actions">
            <Button
              v-if="canForceRecoverRelease"
              type="warning"
              :loading="recoveringRelease"
              :disabled="releaseWithdrawn"
              @click="handleForceRecoverRelease"
            >
              {{ $t('publicRelease.forceRecover') }}
            </Button>
            <Button type="primary" ghost :disabled="releaseWithdrawn" @click="openAdminRepair('RETRY')">
              {{ $t('publicRelease.adminRepair.action.RELEASE_RETRY') }}
            </Button>
            <Button type="primary" ghost :disabled="releaseWithdrawn" @click="openAdminRepair('DONE')">
              {{ $t('publicRelease.adminRepair.action.RELEASE_DONE') }}
            </Button>
            <Button type="error" ghost :disabled="releaseWithdrawn" @click="openAdminRepair('CANCELLED')">
              {{ $t('publicRelease.adminRepair.action.RELEASE_CANCELLED') }}
            </Button>
          </div>
        </section>

        <section v-if="showGateResult" class="page-section">
          <div class="page-section__title">{{ $t('gov-release-gate-result') }}</div>
          <pre class="gov-gate-result-json">{{ formatJson(detail.gateResult) }}</pre>
        </section>

        <section v-if="detail.status === 'RETURNED' && detail.sourceTickets && detail.sourceTickets.length" class="page-section">
          <div class="page-section__title">{{ $t('gov-release-source-tickets') }}</div>
          <div class="gov-source-tickets">
            <div v-for="t in detail.sourceTickets" :key="t.ticketId" class="gov-source-ticket-row">
              <div class="gov-source-ticket-row__info">
                <span class="gov-source-ticket-row__id">{{ t.ticketId }}</span>
                <span class="gov-source-ticket-row__title">{{ t.ticketTitle }}</span>
                <Tag v-if="t.ticketType === 'PROD_DML'" size="small" color="warning">{{ $t('gov-v2-type-prod-dml') }}</Tag>
                <Tag v-else-if="t.ticketType === 'PRE_DDL'" size="small" color="primary">{{ $t('gov-v2-type-pre-ddl') }}</Tag>
              </div>
              <div class="gov-source-ticket-row__status">
                <Tag v-if="t.available" color="success">{{ $t('gov-release-source-ticket-available') }}</Tag>
                <Tag v-else color="error">{{ $t('gov-release-source-ticket-unavailable') }}</Tag>
                <span v-if="!t.available && t.unavailableReason" class="gov-source-ticket-row__reason">{{ t.unavailableReason }}</span>
              </div>
            </div>
          </div>
        </section>

        <section v-if="detail.stmtGroups && detail.stmtGroups.length" class="page-section">
          <div class="page-section__title">{{ $t('gov-release-stmt-groups') }}</div>
          <div class="gov-stmt-groups">
            <div v-for="group in productionGroups" :key="group.key" class="gov-stmt-group">
              <div class="gov-stmt-group__header" @click="toggleGroup(group)">
                <div class="gov-stmt-group__db">
                  <Icon type="ios-server-outline" />
                  <a v-if="group.sourceTicketId" @click.stop="goToTicket(group.sourceTicketId)">{{ group.ticketTitle }}</a>
                  <strong class="gov-stmt-group__db-label">{{ $t('sqlExecution.databaseNameLabel') }}：</strong>
                  <span class="gov-stmt-group__db-name">{{ group.prodDbName }}</span>
                </div>
                <div class="gov-stmt-group__state">
                  <span class="gov-stmt-group__state-label">{{ $t('dang-qian-zhuang-tai') }}：</span>
                  <span :class="['gov-stmt-group__status', `is-${groupExecStatus(group)}`]">{{ groupExecStatusText(group) }}</span>
                </div>
                <div class="gov-stmt-group__meta">
                  <span class="gov-stmt-group__ds-id">{{ $t('gov-release-ds-label') }}{{ group.prodDsId }}</span>
                  <span class="gov-stmt-group__count">{{ group.stmts.length }}</span>
                  <Icon class="gov-stmt-group__arrow" :type="isGroupCollapsed(group) ? 'ios-arrow-down' : 'ios-arrow-up'" />
                </div>
              </div>
              <div v-show="!isGroupCollapsed(group)" class="gov-stmt-group__body">
                <div v-for="stmt in group.stmts" :key="stmt.id" class="gov-stmt-card">
                  <div class="gov-stmt-card__header">
                    <span class="gov-stmt-card__seq">{{ $t('gov-release-seq-label') }}{{ stmt.seq }}</span>
                    <div class="gov-stmt-card__type-status">
                      <Tag v-if="stmt.sourceTicketType === 'PROD_DML'" size="small" color="warning">{{ $t('gov-v2-type-prod-dml') }}</Tag>
                      <Tag v-else-if="stmt.sourceTicketType === 'PRE_DDL'" size="small" color="primary">{{ $t('gov-v2-type-pre-ddl') }}</Tag>
                      <span :class="['gov-stmt-card__status', `is-${stmt.execStatus}`]">{{ stmtStatusText(stmt.execStatus) }}</span>
                    </div>
                  </div>
                  <SqlExecutionUnits v-if="stmt.execution" :execution="stmt.execution" production>
                    <template #failedActions>
                      <div class="gov-stmt-card__actions">
                        <Button
                          type="primary"
                          ghost
                          v-if="canReviseStmt(stmt)"
                          :disabled="releaseWithdrawn"
                          size="small"
                          @click="openStmtRevision(stmt)"
                        >
                          {{ $t('publicRelease.reEdit') }}
                        </Button>
                        <Button
                          type="primary"
                          ghost
                          v-if="canReturnStmt(stmt)"
                          :disabled="releaseWithdrawn"
                          size="small"
                          :loading="returning"
                          @click="openReturnStmtModal(stmt.id)"
                        >
                          {{ $t('publicRelease.returnCorrection') }}
                        </Button>
                      </div>
                    </template>
                  </SqlExecutionUnits>
                  <div v-else class="gov-stmt-card__sql">
                    <read-only-editor :text="stmt.sqlContent" :max-height="200" />
                  </div>
                  <!-- ADR-013 M3 冻结计划复核面（design D10）：有 manifest 才渲染；null-plan 存量语句保持原形态 -->
                  <div v-if="stmt.segments && stmt.segments.length" class="gov-stmt-card__plan">
                    <div class="gov-plan-title">{{ $t('gov-release-frozen-plan-title') }}（{{ stmt.segments.length }}）</div>
                    <Alert v-if="hasDmlBatchSegment(stmt)" type="warning" show-icon class="gov-plan-banner">
                      {{ $t('gov-release-dml-batch-block-banner') }}
                    </Alert>
                    <div class="gov-plan-row gov-plan-row--head">
                      <span class="gov-plan-col gov-plan-col--seg">{{ $t('gov-release-plan-col-seg') }}</span>
                      <span class="gov-plan-col gov-plan-col--type">{{ $t('gov-release-plan-col-type') }}</span>
                      <span class="gov-plan-col gov-plan-col--stmts">{{ $t('gov-release-plan-col-stmts') }}</span>
                      <span class="gov-plan-col gov-plan-col--table">{{ $t('gov-release-plan-col-table') }}</span>
                      <span class="gov-plan-col gov-plan-col--rows">{{ $t('gov-release-plan-col-rows') }}</span>
                      <span class="gov-plan-col gov-plan-col--key">{{ $t('gov-release-plan-col-batch-key') }}</span>
                      <span class="gov-plan-col gov-plan-col--status">{{ $t('gov-release-plan-col-status') }}</span>
                    </div>
                    <div v-for="s in stmt.segments" :key="s.segIdx" class="gov-plan-row">
                      <span class="gov-plan-col gov-plan-col--seg gov-mono">{{ s.segIdx }}</span>
                      <span class="gov-plan-col gov-plan-col--type">
                        <Tag :color="segmentTypeColor(s.type)" size="small">{{ s.type }}</Tag>
                      </span>
                      <span class="gov-plan-col gov-plan-col--stmts gov-mono">{{ segmentStmtsText(s) }}</span>
                      <span class="gov-plan-col gov-plan-col--table" :title="s.tableName">{{ s.tableName || '-' }}</span>
                      <span class="gov-plan-col gov-plan-col--rows gov-mono">{{ s.rowsEstimated != null ? s.rowsEstimated : '-' }}</span>
                      <span class="gov-plan-col gov-plan-col--key gov-mono">{{ batchKeyText(s) }}</span>
                      <span class="gov-plan-col gov-plan-col--status">
                        <Tag :color="segmentStatusColor(s.status)" size="small" :title="s.error || ''">{{ s.status }}</Tag>
                      </span>
                    </div>
                  </div>
                  <div class="gov-stmt-card__meta">
                    <span class="gov-mono">{{ $t('gov-release-hash') }}: {{ shortHash(stmt.hash) }}</span>
                    <span v-if="stmt.planHash" class="gov-mono">{{ $t('gov-release-plan-hash') }}: {{ shortHash(stmt.planHash) }}</span>
                    <span v-if="stmt.execDetail" class="gov-stmt-card__detail">{{ stmt.execDetail }}</span>
                  </div>
                  <p v-if="stmt.execStatus === 'REVISION'">{{ $t('publicRelease.revisionRequired') }}</p>
                  <div class="gov-stmt-card__actions">
                    <Button
                      type="primary"
                      ghost
                      v-if="canRetryStmt(stmt)"
                      size="small"
                      :loading="retrying"
                      :disabled="releaseWithdrawn"
                      @click="handleRetryStmt(stmt.id)"
                    >
                      {{ $t('gov-v2-retry') }}
                    </Button>
                    <!-- ADR-011 门禁 Override：仅 FAILED 且未按执行单元管理的语句 + GOV_SCHEMA_GATE_OVERRIDE 标签持有者可见（单元语句不走表结构门禁） -->
                    <Button
                      type="primary"
                      ghost
                      v-if="stmt.execStatus === 'FAILED' && canOverride && !stmt.execution"
                      :disabled="releaseWithdrawn"
                      size="small"
                      @click="openOverrideModal(stmt)"
                    >
                      {{ $t('gov-release-override-button') }}
                    </Button>
                    <!-- ADR-013 M3 路由 Override：仅 FAILED 且带冻结计划的语句 + GOV_ROUTE_OVERRIDE 标签持有者可见（端点同标签强制；与门禁 Override 完全隔离） -->
                    <Button
                      type="primary"
                      ghost
                      v-if="stmt.execStatus === 'FAILED' && canRouteOverride && stmt.segments && stmt.segments.length"
                      :disabled="releaseWithdrawn"
                      size="small"
                      @click="openRouteOverrideModal(stmt)"
                    >
                      {{ $t('gov-release-route-override-button') }}
                    </Button>
                    <Dropdown
                      v-if="canAdminRepairStmt(stmt)"
                      trigger="click"
                      transfer
                      placement="bottom-end"
                      @on-click="openAdminRepair($event, stmt)"
                    >
                      <Button type="primary" ghost size="small" :disabled="releaseWithdrawn">
                        {{ $t('publicRelease.adminRepair.stmtMenu') }}
                        <Icon type="ios-arrow-down" />
                      </Button>
                      <template #list>
                        <DropdownMenu>
                          <DropdownItem name="SUCCESS">{{ $t('publicRelease.adminRepair.action.STMT_SUCCESS') }}</DropdownItem>
                          <DropdownItem name="FAILED">{{ $t('publicRelease.adminRepair.action.STMT_FAILED') }}</DropdownItem>
                          <DropdownItem name="RETRY">{{ $t('publicRelease.adminRepair.action.STMT_RETRY') }}</DropdownItem>
                        </DropdownMenu>
                      </template>
                    </Dropdown>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </section>

        <!-- ADR-011 门禁 Override 记录：标签持有者可见（列表端点同标签强制），状态 未消费/已消费/已过期/已撤回 -->
        <section v-if="canOverride" class="page-section">
          <div class="page-section__title">{{ $t('gov-release-override-list-title') }}</div>
          <div v-if="!overrides.length" class="gov-override-empty">{{ $t('gov-release-override-empty') }}</div>
          <div v-else class="gov-override-list">
            <div class="gov-override-row gov-override-row--head">
              <span class="gov-override-col gov-override-col--gate">{{ $t('gov-release-override-col-gate') }}</span>
              <span class="gov-override-col gov-override-col--scope">{{ $t('gov-release-override-col-scope') }}</span>
              <span class="gov-override-col gov-override-col--reason">{{ $t('gov-release-override-col-reason') }}</span>
              <span class="gov-override-col gov-override-col--operator">{{ $t('gov-release-override-col-operator') }}</span>
              <span class="gov-override-col gov-override-col--expire">{{ $t('gov-release-override-col-expire') }}</span>
              <span class="gov-override-col gov-override-col--status">{{ $t('gov-release-override-col-status') }}</span>
              <span class="gov-override-col gov-override-col--action">{{ $t('gov-release-override-col-action') }}</span>
            </div>
            <div v-for="row in overrides" :key="row.id" class="gov-override-row">
              <span class="gov-override-col gov-override-col--gate gov-mono">{{ row.gateType }}</span>
              <span class="gov-override-col gov-override-col--scope">{{ overrideScopeText(row) }}</span>
              <span class="gov-override-col gov-override-col--reason" :title="row.reason">{{ row.reason }}</span>
              <span class="gov-override-col gov-override-col--operator">{{ row.operatorUid }}</span>
              <span class="gov-override-col gov-override-col--expire">{{ formatDateTime(row.expireAt) }}</span>
              <span class="gov-override-col gov-override-col--status">
                <Tag :color="overrideStatusColor(row.status)" size="small">{{ $t(`gov-release-override-status-${row.status}`) }}</Tag>
              </span>
              <span class="gov-override-col gov-override-col--action">
                <Button
                  type="primary"
                  ghost
                  v-if="row.status === 'ACTIVE'"
                  :disabled="releaseWithdrawn"
                  size="small"
                  @click="handleRevokeOverride(row)"
                >
                  {{ $t('gov-release-override-revoke-button') }}
                </Button>
              </span>
            </div>
          </div>
        </section>

        <!-- ADR-013 M3 路由 Override 记录：GOV_ROUTE_OVERRIDE 标签持有者可见（列表端点同标签强制），状态 待消费/已消费/已过期；与门禁 Override 记录完全隔离 -->
        <section v-if="canRouteOverride" class="page-section">
          <div class="page-section__title">{{ $t('gov-release-route-override-list-title') }}</div>
          <div v-if="!routeOverrides.length" class="gov-override-empty">{{ $t('gov-release-route-override-empty') }}</div>
          <div v-else class="gov-override-list">
            <div class="gov-override-row gov-override-row--head">
              <span class="gov-override-col gov-override-col--scope">{{ $t('gov-release-route-override-col-scope') }}</span>
              <span class="gov-override-col gov-override-col--reason">{{ $t('gov-release-route-override-col-reason') }}</span>
              <span class="gov-override-col gov-override-col--operator">{{ $t('gov-release-route-override-col-creator') }}</span>
              <span class="gov-override-col gov-override-col--expire">{{ $t('gov-release-route-override-col-expire') }}</span>
              <span class="gov-override-col gov-override-col--status">{{ $t('gov-release-route-override-col-status') }}</span>
              <span class="gov-override-col gov-override-col--consumed">{{ $t('gov-release-route-override-col-consumed') }}</span>
            </div>
            <div v-for="row in routeOverrides" :key="row.id" class="gov-override-row">
              <span class="gov-override-col gov-override-col--scope">{{ overrideScopeText(row) }}</span>
              <span class="gov-override-col gov-override-col--reason" :title="row.reason">{{ row.reason }}</span>
              <span class="gov-override-col gov-override-col--operator">{{ row.createdBy }}</span>
              <span class="gov-override-col gov-override-col--expire">{{ formatDateTime(row.expireAt) }}</span>
              <span class="gov-override-col gov-override-col--status">
                <Tag :color="routeOverrideStatusColor(row.status)" size="small">{{ $t(`gov-release-route-override-status-${row.status}`) }}</Tag>
              </span>
              <span class="gov-override-col gov-override-col--consumed gov-mono">{{ routeOverrideConsumedText(row) }}</span>
            </div>
          </div>
        </section>

        <section v-if="detail.events && detail.events.length" class="page-section">
          <div class="page-section__title">{{ $t('gov-event-timeline') }}</div>
          <div class="gov-event-timeline-list">
            <div v-for="(evt, idx) in detail.events" :key="idx" class="gov-event-timeline-row">
              <div class="gov-event-timeline-row__icon">
                <Icon :type="govEventIcon(evt.eventType)" />
              </div>
              <div class="gov-event-timeline-row__body">
                <div class="gov-event-timeline-row__header">
                  <strong>{{ govEventTypeText(evt.eventType) }}</strong>
                  <span v-if="evt.fromStatus || evt.toStatus" class="gov-event-timeline-row__transition">
                    {{ evt.fromStatus || '-' }}{{ $t('gov-arrow') }}{{ evt.toStatus || '-' }}
                  </span>
                  <span class="gov-event-timeline-row__time">{{ formatDateTime(evt.gmtCreate) }}</span>
                </div>
                <div v-if="evt.operatorUid" class="gov-event-timeline-row__operator">{{ $t('gov-event-operator') }}: {{ evt.operatorUid }}</div>
              </div>
            </div>
          </div>
        </section>
      </template>
      <div v-else class="gov-detail-empty">
        {{ $t('gov-release-not-found') }}
      </div>
    </div>
    <CCModal v-model="showStmtRevision" :title="$t('publicRelease.revise')" :footer-hide="true" width="960">
      <p>{{ $t('publicRelease.revisionHint') }}</p>
      <SqlExecutionUnits
        v-if="revisionStmt"
        :execution="revisionStmt.execution"
        production
        :editable="!releaseWithdrawn"
        revisable-only
        :draft-rows="revisionRows"
        @update:draftRows="revisionRows = $event"
      />
      <label for="release-revision-reason">{{ $t('publicRelease.reason') }}</label>
      <Input id="release-revision-reason" v-model="revisionReason" type="textarea" :rows="3" />
      <template #footer>
        <Button :disabled="revisingStmt" @click="showStmtRevision = false">{{ $t('qu-xiao') }}</Button>
        <Button
          type="primary"
          :loading="revisingStmt"
          :disabled="releaseWithdrawn || !revisionReason.trim() || revisionRows.some((row) => !row.sql.trim())"
          @click="submitStmtRevision"
        >
          {{ $t('publicRelease.revise') }}
        </Button>
      </template>
    </CCModal>
    <CCModal
      v-model="showReturnStmtModal"
      :title="$t('publicRelease.returnCorrection')"
      @on-ok="handleReturnStmtSubmit"
      @on-cancel="
        () => {
          showReturnStmtModal = false;
          returnStmtReason = '';
          returnStmtId = null;
        }
      "
    >
      <Input v-model="returnStmtReason" type="textarea" :rows="3" :placeholder="$t('gov-v2-return-reason-placeholder')" />
    </CCModal>

    <CCModal v-model="showAdminRepair" :title="adminRepairTitle" :footer-hide="true">
      <p class="gov-admin-repair-hint">{{ adminRepairEffect }}</p>
      <label for="release-admin-repair-reason">{{ $t('publicRelease.adminRepair.reasonLabel') }}</label>
      <Input
        id="release-admin-repair-reason"
        v-model="adminRepairReason"
        type="textarea"
        :rows="3"
        :maxlength="500"
        show-word-limit
        :placeholder="$t('publicRelease.adminRepair.reasonPlaceholder')"
      />
      <template #footer>
        <Button :disabled="adminRepairing" @click="showAdminRepair = false">{{ $t('qu-xiao') }}</Button>
        <Button type="primary" :disabled="!adminRepairReason.trim() || releaseWithdrawn" :loading="adminRepairing" @click="submitAdminRepair">
          {{ $t('que-ren') }}
        </Button>
      </template>
    </CCModal>

    <CCModal v-model="showReturnModal" :title="$t('gov-release-return-button')" :footer-hide="true">
      <label for="release-return-reason">{{ $t('gov-release-return-reason-label') }}</label>
      <Input
        id="release-return-reason"
        v-model="returnReason"
        type="textarea"
        :rows="4"
        :maxlength="1000"
        show-word-limit
        :placeholder="$t('gov-release-return-reason-placeholder')"
      />
      <template #footer>
        <Button :disabled="returningRelease" @click="showReturnModal = false">{{ $t('qu-xiao') }}</Button>
        <Button type="primary" :disabled="releaseWithdrawn" :loading="returningRelease" @click="handleReturnSubmit">{{ $t('que-ren') }}</Button>
      </template>
    </CCModal>

    <CCModal v-model="showCancelModal" :title="$t('gov-release-cancel-button')" :footer-hide="true">
      <Alert type="warning" show-icon>{{ $t('gov-release-cancel-hint') }}</Alert>
      <label for="release-cancel-reason">{{ $t('gov-release-cancel-reason-label') }}</label>
      <Input
        id="release-cancel-reason"
        v-model="cancelReason"
        type="textarea"
        :rows="4"
        :maxlength="500"
        show-word-limit
        :placeholder="$t('gov-release-cancel-reason-placeholder')"
      />
      <template #footer>
        <Button :disabled="cancellingRelease" @click="showCancelModal = false">{{ $t('qu-xiao') }}</Button>
        <Button type="error" :disabled="releaseWithdrawn" :loading="cancellingRelease" @click="handleCancelSubmit">{{ $t('que-ren') }}</Button>
      </template>
    </CCModal>

    <CCModal v-model="showResubmitModal" :title="$t('gov-release-resubmit-button')" :footer-hide="true" width="680">
      <div class="gov-resubmit-form">
        <div class="gov-resubmit-form__title-row">
          <span class="gov-resubmit-form__label">{{ $t('gov-release-title') }}</span>
          <Input v-model="resubmitTitle" :placeholder="$t('gov-ledger-title-placeholder')" maxlength="255" />
        </div>
        <div class="gov-resubmit-form__title-row">
          <span class="gov-resubmit-form__label">{{ $t('gov-release-change-desc-label') }}</span>
          <Input
            v-model="resubmitChangeDesc"
            type="textarea"
            :rows="3"
            :maxlength="2048"
            show-word-limit
            :placeholder="$t('gov-release-change-desc-placeholder')"
          />
        </div>
        <div class="gov-resubmit-form__label">{{ $t('gov-release-resubmit-exclude-hint') }}</div>
        <div class="gov-resubmit-tickets">
          <div v-for="t in resubmitSourceTickets" :key="t.ticketId" class="gov-resubmit-ticket-row" :class="{ 'is-disabled': !t.available }">
            <Checkbox v-model="t.checked" :disabled="!t.available">
              <span class="gov-resubmit-ticket-row__id">{{ t.ticketId }}</span>
              <span class="gov-resubmit-ticket-row__title">{{ t.ticketTitle }}</span>
              <Tag v-if="t.ticketType === 'PROD_DML'" size="small" color="warning">{{ $t('gov-v2-type-prod-dml') }}</Tag>
              <Tag v-else-if="t.ticketType === 'PRE_DDL'" size="small" color="primary">{{ $t('gov-v2-type-pre-ddl') }}</Tag>
            </Checkbox>
            <div class="gov-resubmit-ticket-row__status">
              <Tag v-if="t.available" color="success" size="small">{{ $t('gov-release-source-ticket-available') }}</Tag>
              <template v-else>
                <Tag color="error" size="small">{{ $t('gov-release-source-ticket-unavailable') }}</Tag>
                <span v-if="t.unavailableReason" class="gov-resubmit-ticket-row__reason">{{ t.unavailableReason }}</span>
              </template>
            </div>
          </div>
        </div>
        <template v-if="resubmitCandidates.length">
          <div class="gov-resubmit-form__label">{{ $t('gov-release-resubmit-candidates-title') }}</div>
          <div class="gov-resubmit-tickets">
            <div v-for="t in resubmitCandidates" :key="t.ticketId" class="gov-resubmit-ticket-row">
              <Checkbox v-model="t.checked">
                <span class="gov-resubmit-ticket-row__id">{{ t.ticketId }}</span>
                <span class="gov-resubmit-ticket-row__title">{{ t.ticketTitle }}</span>
                <Tag v-if="t.ticketType === 'PROD_DML'" size="small" color="warning">{{ $t('gov-v2-type-prod-dml') }}</Tag>
                <Tag v-else-if="t.ticketType === 'PRE_DDL'" size="small" color="primary">{{ $t('gov-v2-type-pre-ddl') }}</Tag>
              </Checkbox>
            </div>
          </div>
        </template>
      </div>
      <template #footer>
        <Button @click="showResubmitModal = false">{{ $t('qu-xiao') }}</Button>
        <Button type="primary" :disabled="releaseWithdrawn" :loading="resubmitting" @click="handleResubmitSubmit">{{ $t('que-ren') }}</Button>
      </template>
    </CCModal>

    <!-- ADR-011 门禁 Override 授予弹窗：理由必填 + 有效期 ≤7 天 + 门禁类型/范围 -->
    <CCModal v-model="showOverrideModal" :title="$t('gov-release-override-title')" :footer-hide="true" width="560">
      <div class="gov-override-form">
        <div class="gov-override-form__label">{{ $t('gov-release-override-gate-type') }}</div>
        <RadioGroup v-model="overrideForm.gateType">
          <Radio v-for="opt in gateTypeOptions" :key="opt.value" :label="opt.value">{{ opt.text }}</Radio>
        </RadioGroup>
        <div class="gov-override-form__label">{{ $t('gov-release-override-scope') }}</div>
        <RadioGroup v-model="overrideForm.scope">
          <Radio v-for="opt in scopeOptions" :key="opt.value" :label="opt.value" :disabled="opt.disabled">{{ opt.text }}</Radio>
        </RadioGroup>
        <div class="gov-override-form__label">{{ $t('gov-release-override-reason-label') }}</div>
        <Input
          v-model="overrideForm.reason"
          type="textarea"
          :rows="3"
          :maxlength="1024"
          show-word-limit
          :placeholder="$t('gov-release-override-reason-placeholder')"
        />
        <div class="gov-override-form__label">{{ $t('gov-release-override-expire-label') }}</div>
        <DatePicker v-model="overrideForm.expireAt" type="datetime" :options="overrideExpireOptions" />
        <div class="gov-override-form__hint">{{ $t('gov-release-override-expire-hint') }}</div>
      </div>
      <template #footer>
        <Button @click="showOverrideModal = false">{{ $t('qu-xiao') }}</Button>
        <Button type="primary" :disabled="releaseWithdrawn" :loading="grantingOverride" @click="handleOverrideGrantSubmit">
          {{ $t('que-ren') }}
        </Button>
      </template>
    </CCModal>

    <!-- ADR-013 M3 路由 Override 授予弹窗：理由必填 + 有效期 ≤7 天（粒度固定 (releaseId, stmtId)，无门禁类型/范围选择；风险提示前置） -->
    <CCModal v-model="showRouteOverrideModal" :title="$t('gov-release-route-override-title')" :footer-hide="true" width="560">
      <div class="gov-override-form">
        <Alert type="warning" show-icon class="gov-route-override-risk">{{ $t('gov-release-route-override-risk-hint') }}</Alert>
        <div class="gov-override-form__label">{{ $t('gov-release-route-override-reason-label') }}</div>
        <Input
          v-model="routeOverrideForm.reason"
          type="textarea"
          :rows="3"
          :maxlength="1024"
          show-word-limit
          :placeholder="$t('gov-release-route-override-reason-placeholder')"
        />
        <div class="gov-override-form__label">{{ $t('gov-release-route-override-expire-label') }}</div>
        <DatePicker v-model="routeOverrideForm.expireAt" type="datetime" :options="overrideExpireOptions" />
        <div class="gov-override-form__hint">{{ $t('gov-release-route-override-expire-hint') }}</div>
      </div>
      <template #footer>
        <Button @click="showRouteOverrideModal = false">{{ $t('qu-xiao') }}</Button>
        <Button type="primary" :disabled="releaseWithdrawn" :loading="grantingRouteOverride" @click="handleRouteOverrideGrantSubmit">
          {{ $t('que-ren') }}
        </Button>
      </template>
    </CCModal>

    <!-- 右下角悬浮刷新：SQL/执行单元可能非常长，刷新入口不随内容滚动 -->
    <div class="page-shell__fab">
      <Button class="page-shell__fab-btn" :loading="refreshing" @click="handleRefreshDetail">
        <Icon v-if="!refreshing" type="md-refresh" />
        {{ $t('shua-xin') }}
      </Button>
    </div>
  </div>
</template>

<script>
import { mapState } from 'vuex';
import ReadOnlyEditor from '@/components/editor/ReadOnlyEditor';
import DingBridgeOutboundPanel from '@/components/function/DingBridgeOutboundPanel.vue';
import SqlExecutionUnits from '@/components/function/SqlExecutionUnits.vue';
import TicketProgress from '@/components/function/TicketProgress.vue';
import formatError from '@/services/formatError';
import { GOV_EVENT_TYPE_I18N_KEYS, GOV_EVENT_ICONS, RELEASE_STATUS_I18N_KEYS } from './govEventConstants';

const ADMIN_REPAIRABLE_STATUSES = ['APPROVED', 'EXECUTING', 'PAUSING', 'PAUSED', 'PARTIAL_FAILED', 'REVISING'];
// 发布单内可修改/删除的单位结果；UNKNOWN 须在执行停稳后由申请人核实数据库再处理
const REVISABLE_UNIT_STATUSES = ['FAILED', 'ROLLED_BACK', 'USER_ROLLED_BACK', 'UNKNOWN'];

// 自动刷新分档：执行中 10s；审批/等人操作 30s；终态与整单退回（等人重新提交）停止。
const RELEASE_ACTIVE_REFRESH_MS = 10000;
const RELEASE_SLOW_REFRESH_MS = 30000;
const RELEASE_ACTIVE_STATUSES = new Set(['EXECUTING', 'PAUSING']);
const RELEASE_STOP_REFRESH_STATUSES = new Set(['DONE', 'REJECTED', 'CANCELLED', 'RETURNED']);
// 超长 SQL 才启用轮询裁剪 + 前端合并，普通单据保持原来的全量轮询路径。
const SLIM_POLL_SQL_THRESHOLD = 64 * 1024;

function releaseRefreshDelay(status) {
  if (RELEASE_STOP_REFRESH_STATUSES.has(status)) return null;
  if (RELEASE_ACTIVE_STATUSES.has(status)) return RELEASE_ACTIVE_REFRESH_MS;
  return RELEASE_SLOW_REFRESH_MS;
}

export default {
  name: 'DbChangeReleaseDetail',
  components: { ReadOnlyEditor, DingBridgeOutboundPanel, SqlExecutionUnits, TicketProgress },
  data() {
    return {
      releaseId: null,
      detail: null,
      loading: false,
      refreshTimer: null,
      detailRequestRunning: false,
      refreshing: false,
      detailUnmounted: false,
      retrying: false,
      showStmtRevision: false,
      revisionStmt: null,
      revisionRows: [],
      revisionReason: '',
      revisingStmt: false,
      returning: false,
      returningRelease: false,
      showReturnModal: false,
      returnReason: '',
      cancellingRelease: false,
      showCancelModal: false,
      cancelReason: '',
      collapsedGroups: {},
      // 超长 SQL 单据才启用轮询裁剪 + 合并；普通单据保持全量轮询
      slimPolling: false,
      loadingStmtUnits: false,
      showReturnStmtModal: false,
      returnStmtReason: '',
      returnStmtId: null,
      showResubmitModal: false,
      resubmitTitle: '',
      resubmitChangeDesc: '',
      resubmitSourceTickets: [],
      resubmitCandidates: [],
      resubmitCandidatesLoading: false,
      resubmitting: false,
      executingRelease: false,
      recoveringRelease: false,
      showAdminRepair: false,
      adminRepairing: false,
      adminRepairAction: '',
      adminRepairStmt: null,
      adminRepairReason: '',
      // 钉钉审批桥接(task 10-09):发布单审批工单的 base info(含 outbound 字段)+ 重发 in-flight
      approvalBaseInfo: null,
      bridgeReissuing: false,
      // ADR-011 门禁 Override：记录列表 + 授予弹窗状态（一次性消费、理由必填、有效期 ≤7 天）
      overrides: [],
      showOverrideModal: false,
      grantingOverride: false,
      overrideForm: {
        gateType: 'PRECHECK',
        scope: 'STMT',
        stmtId: null,
        reason: '',
        expireAt: null
      },
      // ADR-013 M3 路由 Override：与门禁 Override 完全隔离（两标签两端点两列表），粒度固定单语句
      routeOverrides: [],
      showRouteOverrideModal: false,
      grantingRouteOverride: false,
      routeOverrideForm: {
        stmtId: null,
        reason: '',
        expireAt: null
      },
      overrideExpireOptions: {
        disabledDate(date) {
          if (!date) return false;
          const now = Date.now();
          return date.getTime() < now - 86400000 || date.getTime() > now + 7 * 86400000;
        }
      }
    };
  },
  computed: {
    ...mapState(['userInfo']),
    releaseWithdrawn() {
      return (
        this.detail?.status === 'CANCELLED' ||
        (['APPROVING', 'APPROVED'].includes(this.detail?.status) && this.approvalBaseInfo?.ticketStatus === 'CANCELED')
      );
    },
    releaseModifiedWaitExec() {
      if (this.detail?.status !== 'APPROVED') return false;
      const events = this.detail?.events || [];
      const last = events.length ? events[events.length - 1] : null;
      return last?.eventType === 'RELEASE_REVISION_SUBMITTED' && last?.toStatus === 'APPROVED';
    },
    canExecuteModifiedRelease() {
      return this.releaseModifiedWaitExec && (this.detail?.creatorUid === this.userInfo?.uid || this.isPrimaryOrMaintainer);
    },
    canForceRecoverRelease() {
      return this.isPrimaryOrMaintainer && this.detail?.status === 'EXECUTING';
    },
    // 镜像后端 ADMIN_REPAIRABLE：已审批且未终结的发布单，仅主账号/维护者可强制处理。
    canAdminRepairRelease() {
      return this.isPrimaryOrMaintainer && ADMIN_REPAIRABLE_STATUSES.includes(this.detail?.status);
    },
    adminRepairKey() {
      if (this.adminRepairStmt) return `STMT_${this.adminRepairAction}`;
      return `RELEASE_${this.adminRepairAction}`;
    },
    adminRepairTitle() {
      if (!this.adminRepairAction) return '';
      return this.$t(`publicRelease.adminRepair.action.${this.adminRepairKey}`);
    },
    adminRepairEffect() {
      if (!this.adminRepairAction) return '';
      return this.$t(`publicRelease.adminRepair.effect.${this.adminRepairKey}`);
    },
    productionGroups() {
      const groups = [];
      const tickets = new Map((this.detail?.includedTickets || []).map((ticket) => [ticket.ticketId, ticket]));
      for (const database of this.detail?.stmtGroups || []) {
        const byTicket = new Map();
        for (const stmt of database.stmts) {
          if (!byTicket.has(stmt.sourceTicketId)) byTicket.set(stmt.sourceTicketId, []);
          byTicket.get(stmt.sourceTicketId).push(stmt);
        }
        for (const [ticketId, stmts] of byTicket) {
          const ticket = tickets.get(ticketId);
          groups.push({
            ...database,
            stmts,
            sourceTicketId: ticketId,
            ticketTitle: `#${ticketId} ${ticket?.ticketTitle || ''}`,
            key: `${ticketId}|${database.prodDsId}|${database.prodDbName}`
          });
        }
      }
      const order = this.detail?.executionTicketOrder || [];
      if (order.length) groups.sort((a, b) => order.indexOf(a.sourceTicketId) - order.indexOf(b.sourceTicketId));
      return groups;
    },
    releaseStopped() {
      return (
        ['PARTIAL_FAILED', 'REVISING'].includes(this.detail?.status) &&
        !(this.detail?.stmtGroups || []).some((group) =>
          group.stmts.some((stmt) => stmt.execStatus === 'EXECUTING' || stmt.execution?.activeAttemptId)
        )
      );
    },
    myAuth() {
      return this.$store.state.myAuth || [];
    },
    canRetry() {
      // Mirrors /govrelease/retryStmt (RefPrimaryOrMaintainer): the EXECUTE label is not part of the gate.
      return this.isPrimaryOrMaintainer;
    },
    // ADR-011 门禁 Override 权限门控（镜像后端 @RequestAuth(GOV_SCHEMA_GATE_OVERRIDE) 三端点）
    canOverride() {
      return this.myAuth.includes('GOV_SCHEMA_GATE_OVERRIDE');
    },
    // ADR-013 M3 路由 Override 权限门控（镜像后端 @RequestAuth(GOV_ROUTE_OVERRIDE) 两端点；与门禁 Override 标签互不代换）
    canRouteOverride() {
      return this.myAuth.includes('GOV_ROUTE_OVERRIDE');
    },
    gateTypeOptions() {
      return [
        { value: 'PRECHECK', text: this.$t('gov-release-override-gate-PRECHECK') },
        { value: 'DIFF', text: this.$t('gov-release-override-gate-DIFF') }
      ];
    },
    scopeOptions() {
      return [
        { value: 'STMT', text: this.$t('gov-release-override-scope-stmt'), disabled: !this.overrideForm.stmtId },
        { value: 'RELEASE', text: this.$t('gov-release-override-scope-release'), disabled: false }
      ];
    },
    // ---- 钉钉审批桥接出站面板(task 10-09,design §3.1/§4) ----
    // 适用性判定:审批工单为 External 通道才呈现(其余通道 outbound 列恒 NULL)
    showBridgeOutbound() {
      return this.approvalBaseInfo?.approType === 'External';
    },
    // 权限镜像 reissueFlow 端点注解(HIGH + REQUEST/APPROVE 任一);状态守卫由面板内部置灰呈现
    canReissueFlow() {
      return this.myAuth.includes('RDP_WORKER_ORDER_REQUEST') || this.myAuth.includes('RDP_WORKER_ORDER_APPROVE');
    },
    isPrimaryOrMaintainer() {
      const info = this.userInfo || {};
      return info.accountType === 'PRIMARY_ACCOUNT' || info.isMaintainer === true;
    },
    canReturnRelease() {
      // Mirrors /govrelease/return: only the primary account or a maintainer may withdraw a release.
      return this.isPrimaryOrMaintainer && ['APPROVING', 'APPROVED'].includes(this.detail?.status);
    },
    // Mirrors the cancel guard: creator / primary / maintainer, before execution starts.
    canCancelRelease() {
      if (!['APPROVING', 'APPROVED'].includes(this.detail?.status)) return false;
      if (this.releaseWithdrawn) return false;
      return this.detail?.creatorUid === this.userInfo?.uid || this.isPrimaryOrMaintainer;
    },
    canManageReturnedRelease() {
      if (!this.detail || this.detail.status !== 'RETURNED') return false;
      if (this.isPrimaryOrMaintainer) return true;
      return this.detail.creatorUid && this.userInfo?.uid === this.detail.creatorUid;
    },
    showGateResult() {
      if (!this.detail || !this.detail.gateResult) {
        return false;
      }
      return ['REJECTED', 'CANCELLED', 'RETURNED'].includes(this.detail.status);
    },
    // B6 M3/B7 N3 存量披露 + ADR-013 M3 收窄：黄旗只覆盖「曾路由但无冻结计划」的语句（存量
    // release 仍整段直发重放）；带 manifest 的语句由逐语句冻结计划区块按真实行为披露
    // （GHOST 段 gh-ost 重放 / DML_BATCH 段阻断），不再显示「重放为直接执行」的旧文案。
    // 判定：gate_result.stmts 快照（sourceStmtId + ghostRouted/dmlBatchRouted 标记）× 详情
    // 语句的 segments 有无（sourceStmtId 对齐）；旧发布单无提示键 → 不显示（容错解析）
    legacyRoutedHints() {
      const hints = { ghost: false, dmlBatch: false };
      if (!this.detail || !this.detail.gateResult) {
        return hints;
      }
      let gr;
      try {
        gr = JSON.parse(this.detail.gateResult);
      } catch (e) {
        return hints;
      }
      const snapshots = (gr && gr.stmts) || [];
      const hasPlan = {};
      for (const group of this.detail.stmtGroups || []) {
        for (const stmt of group.stmts || []) {
          hasPlan[stmt.sourceStmtId] = !!(stmt.segments && stmt.segments.length);
        }
      }
      for (const snap of snapshots) {
        if (!snap || hasPlan[snap.sourceStmtId]) {
          continue; // 带冻结计划的语句按计划区块披露，不适用存量黄旗
        }
        if (snap.ghostRouted) hints.ghost = true;
        if (snap.dmlBatchRouted) hints.dmlBatch = true;
      }
      return hints;
    },
    ghostReplayHint() {
      return this.legacyRoutedHints.ghost;
    },
    dmlBatchReplayHint() {
      return this.legacyRoutedHints.dmlBatch;
    }
  },
  watch: {
    releaseWithdrawn(withdrawn) {
      if (!withdrawn) return;
      this.showStmtRevision = false;
      this.showReturnStmtModal = false;
      this.showReturnModal = false;
      this.showResubmitModal = false;
      this.showOverrideModal = false;
      this.showRouteOverrideModal = false;
    }
  },
  mounted() {
    this.releaseId = this.$route.params.releaseId;
    document.addEventListener('visibilitychange', this.handleVisibilityChange);
    if (this.releaseId) {
      this.loadDetail();
    }
  },
  beforeUnmount() {
    this.detailUnmounted = true;
    document.removeEventListener('visibilitychange', this.handleVisibilityChange);
    clearTimeout(this.refreshTimer);
  },
  methods: {
    handleBack() {
      this.$router.push('/dbChange/release');
    },
    async handleRefreshDetail() {
      if (this.refreshing || this.detailRequestRunning) return;
      this.refreshing = true;
      try {
        await this.loadDetail(false, true);
      } finally {
        this.refreshing = false;
      }
    },
    // keepContent=true 用于右下角手动刷新：仅按钮转圈，页面内容不切换为整页 Spin
    async loadDetail(automatic = false, keepContent = false) {
      if (this.detailRequestRunning) return;
      if (automatic && document.hidden) {
        this.scheduleAutoRefresh();
        return;
      }
      this.detailRequestRunning = true;
      clearTimeout(this.refreshTimer);
      this.loading = !automatic && !keepContent;
      const slimPoll = automatic && this.slimPolling;
      try {
        const res = await this.$services.govReleaseDetail({
          data: {
            releaseId: Number(this.releaseId),
            includeSql: !slimPoll,
            // 首屏/手动刷新不算预览（页面渲染后按语句懒加载）；普通单据的轮询保持原有预览行为
            includePreview: automatic && !this.slimPolling
          },
          modal: !automatic
        });
        if (res.success && !this.detailUnmounted) {
          if (slimPoll) {
            this.detail = this.mergeReleaseDetail(this.detail, res.data);
          } else {
            this.detail = res.data;
          }
          if (!automatic) {
            this.slimPolling = this.detailSqlChars(this.detail) >= SLIM_POLL_SQL_THRESHOLD;
            // 不阻塞详情请求生命周期：预览解析在页面渲染后异步补齐
            this.loadStmtUnits();
          }
          await this.loadApprovalOutbound();
          if (!automatic) {
            this.loadOverrides();
            this.loadRouteOverrides();
          }
        }
      } finally {
        this.loading = false;
        this.detailRequestRunning = false;
        this.scheduleAutoRefresh();
      }
    },
    scheduleAutoRefresh() {
      if (this.refreshTimer) {
        clearTimeout(this.refreshTimer);
        this.refreshTimer = null;
      }
      if (this.detailUnmounted || document.hidden) return;
      const delay = releaseRefreshDelay(this.detail?.status);
      if (delay == null) return;
      this.refreshTimer = setTimeout(() => {
        this.loadDetail(true).catch(() => {});
      }, delay);
    },
    handleVisibilityChange() {
      if (document.hidden || this.detailUnmounted || this.detailRequestRunning) return;
      if (releaseRefreshDelay(this.detail?.status) == null) return;
      this.loadDetail(true).catch(() => {});
    },
    detailSqlChars(detail) {
      let total = 0;
      (detail?.stmtGroups || []).forEach((group) => {
        (group.stmts || []).forEach((stmt) => {
          total += stmt.sqlContent ? stmt.sqlContent.length : 0;
        });
      });
      return total;
    },
    // 轮询裁剪响应只覆盖状态/进度，SQL 与懒加载的预览保留本地已有值
    mergeReleaseDetail(current, incoming) {
      if (!current || !incoming) return incoming || current;
      const previous = new Map();
      (current.stmtGroups || []).forEach((group) => {
        (group.stmts || []).forEach((stmt) => previous.set(stmt.id, stmt));
      });
      (incoming.stmtGroups || []).forEach((group) => {
        (group.stmts || []).forEach((stmt) => {
          const old = previous.get(stmt.id);
          if (!old) return;
          if (stmt.sqlContent == null) stmt.sqlContent = old.sqlContent;
          if (!stmt.execution) {
            stmt.execution = old.execution;
            return;
          }
          if (old.execution) {
            ['fullSql', 'lockedSql', 'editableSql'].forEach((key) => {
              if (stmt.execution[key] == null) stmt.execution[key] = old.execution[key];
            });
          }
        });
      });
      return incoming;
    },
    // 首屏不解析预览；渲染后逐条懒加载（服务端有缓存），避免超长 SQL 阻塞首屏
    async loadStmtUnits() {
      if (this.loadingStmtUnits) return;
      this.loadingStmtUnits = true;
      const targets = [];
      (this.detail?.stmtGroups || []).forEach((group) => {
        (group.stmts || []).forEach((stmt) => {
          if (!stmt.execution) targets.push(stmt);
        });
      });
      try {
        for (const stmt of targets) {
          if (this.detailUnmounted) return;
          try {
            const res = await this.$services.govReleaseStmtUnits({
              data: { releaseId: Number(this.releaseId), stmtId: stmt.id },
              modal: false
            });
            if (res.success && res.data && !this.detailUnmounted) {
              stmt.execution = res.data;
            }
          } catch {
            // 预览是可选信息，失败时保持 SQL 文本视图
            continue;
          }
        }
      } finally {
        this.loadingStmtUnits = false;
      }
    },
    // ADR-011 门禁 Override 记录——静默加载:无标签/请求失败均置空列表,不影响详情主体呈现
    async loadOverrides() {
      if (!this.canOverride) {
        this.overrides = [];
        return;
      }
      try {
        const res = await this.$services.govReleaseOverrideList({
          data: { releaseId: Number(this.releaseId) },
          modal: false
        });
        this.overrides = res.success && res.data ? res.data : [];
      } catch {
        this.overrides = [];
      }
    },
    openOverrideModal(stmt) {
      if (this.releaseWithdrawn) return;
      this.overrideForm = {
        gateType: 'PRECHECK',
        scope: 'STMT',
        stmtId: stmt ? stmt.id : null,
        reason: '',
        expireAt: new Date(Date.now() + 24 * 3600 * 1000)
      };
      this.showOverrideModal = true;
    },
    async handleOverrideGrantSubmit() {
      if (this.releaseWithdrawn || this.grantingOverride) {
        return;
      }
      const reason = (this.overrideForm.reason || '').trim();
      if (!reason) {
        this.$Message.warning(this.$t('gov-release-override-reason-required'));
        return;
      }
      const expireMs = this.overrideForm.expireAt ? new Date(this.overrideForm.expireAt).getTime() : NaN;
      const now = Date.now();
      if (isNaN(expireMs) || expireMs <= now || expireMs - now > 7 * 86400000) {
        this.$Message.warning(this.$t('gov-release-override-expire-invalid'));
        return;
      }
      this.grantingOverride = true;
      try {
        const data = {
          releaseId: Number(this.releaseId),
          gateType: this.overrideForm.gateType,
          reason,
          expireAt: expireMs
        };
        if (this.overrideForm.scope === 'STMT' && this.overrideForm.stmtId) {
          data.stmtId = this.overrideForm.stmtId;
        }
        const res = await this.$services.govReleaseOverrideGrant({ data });
        if (res.success) {
          this.$Message.success(this.$t('gov-release-override-grant-success'));
          this.showOverrideModal = false;
          await this.loadOverrides();
        } else {
          this.$Message.error(formatError(res.msg));
        }
      } finally {
        this.grantingOverride = false;
      }
    },
    handleRevokeOverride(row) {
      if (this.releaseWithdrawn) return;
      this.$Modal.confirm({
        title: this.$t('gov-release-override-revoke-button'),
        content: this.$t('gov-release-override-revoke-confirm'),
        onOk: async () => {
          if (this.releaseWithdrawn) return;
          const res = await this.$services.govReleaseOverrideRevoke({ data: { id: row.id } });
          if (res.success) {
            this.$Message.success(this.$t('gov-release-override-revoke-success'));
            await this.loadOverrides();
          } else {
            this.$Message.error(formatError(res.msg));
          }
        }
      });
    },
    overrideScopeText(row) {
      if (!row.stmtId) {
        return this.$t('gov-release-override-scope-release');
      }
      // row.stmtId 是数据库主键,语句卡片区展示的是 seq——映射为同口径;
      // 查不到(如语句已被 returnStmt 删除)回退显示主键
      for (const group of this.detail.stmtGroups) {
        for (const stmt of group.stmts) {
          if (stmt.id === row.stmtId) {
            return `${this.$t('gov-release-seq-label')}${stmt.seq}`;
          }
        }
      }
      return `${this.$t('gov-release-seq-label')}${row.stmtId}`;
    },
    overrideStatusColor(status) {
      if (status === 'ACTIVE') return 'primary';
      if (status === 'EXPIRED') return 'warning';
      return 'default';
    },
    // ---- ADR-013 M3 路由 Override（与门禁 Override 完全隔离：独立端点/列表/弹窗状态） ----
    // 静默加载:无标签/请求失败均置空列表,不影响详情主体呈现（loadOverrides 同款）
    async loadRouteOverrides() {
      if (!this.canRouteOverride) {
        this.routeOverrides = [];
        return;
      }
      try {
        const res = await this.$services.govReleaseRouteOverrideList({
          data: { releaseId: Number(this.releaseId) },
          modal: false
        });
        this.routeOverrides = res.success && res.data ? res.data : [];
      } catch {
        this.routeOverrides = [];
      }
    },
    openRouteOverrideModal(stmt) {
      if (this.releaseWithdrawn) return;
      this.routeOverrideForm = {
        stmtId: stmt ? stmt.id : null,
        reason: '',
        expireAt: new Date(Date.now() + 24 * 3600 * 1000)
      };
      this.showRouteOverrideModal = true;
    },
    async handleRouteOverrideGrantSubmit() {
      if (this.releaseWithdrawn || this.grantingRouteOverride) {
        return;
      }
      const reason = (this.routeOverrideForm.reason || '').trim();
      if (!reason) {
        this.$Message.warning(this.$t('gov-release-route-override-reason-required'));
        return;
      }
      const expireMs = this.routeOverrideForm.expireAt ? new Date(this.routeOverrideForm.expireAt).getTime() : NaN;
      const now = Date.now();
      if (isNaN(expireMs) || expireMs <= now || expireMs - now > 7 * 86400000) {
        this.$Message.warning(this.$t('gov-release-route-override-expire-invalid'));
        return;
      }
      this.grantingRouteOverride = true;
      try {
        const res = await this.$services.govReleaseRouteOverrideGrant({
          data: {
            releaseId: Number(this.releaseId),
            stmtId: this.routeOverrideForm.stmtId,
            reason,
            expireAt: expireMs
          }
        });
        if (res.success) {
          this.$Message.success(this.$t('gov-release-route-override-grant-success'));
          this.showRouteOverrideModal = false;
          await this.loadRouteOverrides();
        } else {
          this.$Message.error(formatError(res.msg));
        }
      } finally {
        this.grantingRouteOverride = false;
      }
    },
    routeOverrideStatusColor(status) {
      if (status === 'PENDING') return 'primary';
      if (status === 'EXPIRED') return 'warning';
      return 'default';
    },
    routeOverrideConsumedText(row) {
      if (row.status !== 'CONSUMED') {
        return '-';
      }
      return `#${row.coveredSegIdxs || '-'} · ${this.formatDateTime(row.consumedAt)}`;
    },
    // ---- ADR-013 M3 冻结计划区块渲染（读 manifest,plan+runtime 双面） ----
    hasDmlBatchSegment(stmt) {
      return (stmt.segments || []).some((s) => s.type === 'DML_BATCH');
    },
    segmentTypeColor(type) {
      if (type === 'GHOST') return 'primary';
      if (type === 'DML_BATCH') return 'warning';
      return 'default';
    },
    segmentStatusColor(status) {
      if (status === 'SUCCESS') return 'success';
      if (status === 'FAILED') return 'error';
      if (status === 'EXECUTING') return 'primary';
      return 'default';
    },
    segmentStmtsText(s) {
      if (s.stmtRangeFrom != null && s.stmtRangeTo != null) {
        return `${s.stmtRangeFrom}-${s.stmtRangeTo}`;
      }
      if (s.stmtIndex != null) {
        return `#${s.stmtIndex}`;
      }
      return '-';
    },
    batchKeyText(s) {
      if (!s.batchKeyColumn) {
        return '-';
      }
      return `${s.batchKeyColumn}(${s.batchKeyType || '?'})`;
    },
    // 审批工单 base info(含 outbound 状态)——静默加载:无 approvalId / 无权限 / 请求失败
    // 均置 null,面板隐藏,不影响发布单详情主体呈现
    async loadApprovalOutbound() {
      this.approvalBaseInfo = this.detail?.approvalProgress || null;
    },
    // 手动重发钉钉桥接出站发起(task 10-09,design §4):后端同步语义——成功即 STARTED;
    // 五类拒绝由后端 i18n 错误经标准错误弹窗直达操作者,前端不重复映射文案
    async handleReissueFlow() {
      const approvalId = this.detail?.approvalId;
      if (this.releaseWithdrawn || this.bridgeReissuing || !approvalId) {
        return;
      }
      this.bridgeReissuing = true;
      try {
        const res = await this.$services.dmTicketReissueFlow({ data: { ticketId: approvalId } });
        if (res.success) {
          this.$Message.success(this.$t('ding-qiao-chong-xin-fa-qi-cheng-gong'));
          await this.loadDetail();
        }
      } finally {
        this.bridgeReissuing = false;
      }
    },
    goToTicket(ticketId) {
      if (ticketId) {
        this.$router.push({ path: `/ticket/${ticketId}`, query: { from: 'release', releaseId: String(this.releaseId) } });
      }
    },
    isGroupCollapsed(group) {
      return !!this.collapsedGroups[group.key];
    },
    toggleGroup(group) {
      const key = group.key;
      this.collapsedGroups = { ...this.collapsedGroups, [key]: !this.collapsedGroups[key] };
    },
    stmtStatusText(status) {
      const labels = { PENDING: 'APPROVED', EXECUTING: 'EXECUTING', SUCCESS: 'DONE', FAILED: 'PARTIAL_FAILED', REVISION: 'REVISING' };
      return this.$t(`publicRelease.status.${labels[status] || status}`);
    },
    // 分组状态按组分内语句的最高严重度归并：任一执行中即执行中，任一失败即失败，全部成功才算成功。
    groupExecStatus(group) {
      const statuses = (group.stmts || []).map((stmt) => stmt.execStatus);
      if (statuses.includes('EXECUTING')) return 'EXECUTING';
      if (statuses.includes('REVISION')) return 'REVISION';
      if (statuses.includes('FAILED')) return 'FAILED';
      if (statuses.length && statuses.every((status) => status === 'SUCCESS')) return 'SUCCESS';
      return 'PENDING';
    },
    groupExecStatusText(group) {
      const keyMap = {
        PENDING: 'ticket-execution-waiting',
        EXECUTING: 'ticket-execution-running',
        SUCCESS: 'cheng-gong',
        FAILED: 'shi-bai',
        REVISION: 'publicRelease.status.REVISING'
      };
      return this.$t(keyMap[this.groupExecStatus(group)]);
    },
    isStmtApplicant(stmt) {
      return stmt.sourceOwnerUid === this.userInfo?.uid || this.detail?.creatorUid === this.userInfo?.uid;
    },
    isStmtAdministrator() {
      return this.isPrimaryOrMaintainer;
    },
    // 退回修改：镜像后端 returnStmt 允许方(工单 owner 或主账号/维护者)，且仅 FAILED 语句（非 FAILED 后端必拒，不展示假入口）。
    // 仅有执行单元记录的语句可在发布单内退回修改：须执行停稳且存在失败单元。无执行单元的语句不再退回源工单
    // （已执行完毕的预发工单状态锁定），由管理员强制处理。
    // 结果未知(UNKNOWN)的单位在执行停稳后同样可退回：申请人自行核实数据库后修改或删除该单位。
    canReturnStmt(stmt) {
      if (stmt.execStatus !== 'FAILED' || !this.executionStmtRevisable(stmt)) return false;
      const canAct = this.isStmtApplicant(stmt) || this.isStmtAdministrator();
      if (!canAct || !stmt.execution?.planId) return false;
      return this.releaseStopped && stmt.execution.units.some((row) => REVISABLE_UNIT_STATUSES.includes(row.status));
    },
    canReviseStmt(stmt) {
      // Mirrors reviseReleaseStmt: only the release creator (the merger) may rewrite a failed
      // production statement, regardless of who created the source ticket.
      return (
        stmt.execStatus === 'REVISION' &&
        this.detail?.creatorUid === this.userInfo?.uid &&
        stmt.execution?.planId &&
        this.releaseStopped &&
        this.executionStmtRevisable(stmt)
      );
    },
    executionStmtRevisable(stmt) {
      return !stmt.execution?.activeAttemptId && !stmt.execution?.units.some((row) => row.status === 'RUNNING');
    },
    openStmtRevision(stmt) {
      if (this.releaseWithdrawn) return;
      this.revisionStmt = stmt;
      this.revisionRows = stmt.execution.units
        .filter((row) => REVISABLE_UNIT_STATUSES.includes(row.status))
        .map((row) => ({
          key: row.unit.unitId,
          unitId: row.unit.unitId,
          sql: row.unit.statements.map((statement) => statement.sql.trim().replace(/;?$/, ';')).join('\n')
        }));
      this.revisionReason = '';
      this.showStmtRevision = true;
    },
    async submitStmtRevision() {
      if (this.releaseWithdrawn) return;
      if (this.revisingStmt || !this.revisionReason.trim() || this.revisionRows.some((row) => !row.sql.trim())) return;
      this.revisingStmt = true;
      try {
        const unitChanges = this.revisionStmt.execution.units
          .filter((row) => REVISABLE_UNIT_STATUSES.includes(row.status))
          .map((row) => {
            const draft = this.revisionRows.find((item) => item.unitId === row.unit.unitId);
            return draft ? { unitId: row.unit.unitId, sql: draft.sql.trim(), delete: false } : { unitId: row.unit.unitId, delete: true };
          });
        const result = await this.$services.govReleaseReviseStmt({
          data: {
            stmtId: this.revisionStmt.id,
            expectedRevision: this.revisionStmt.execution.revision,
            unitChanges,
            reason: this.revisionReason
          }
        });
        if (result.success) {
          this.showStmtRevision = false;
          this.$Message.success(this.$t('publicRelease.submitted'));
          await this.loadDetail();
        }
      } finally {
        this.revisingStmt = false;
      }
    },
    executionStmtAvailable(stmt) {
      if (!stmt.execution) return true;
      return (
        !['UNKNOWN', 'RUNNING', 'WAIT_EXEC', 'ROUTED'].includes(stmt.execution.status) &&
        !stmt.execution.units.some((row) => ['UNKNOWN', 'RUNNING'].includes(row.status))
      );
    },
    canRetryStmt(stmt) {
      return (
        this.canRetry &&
        this.isStmtAdministrator() &&
        ['PARTIAL_FAILED', 'EXECUTING'].includes(this.detail?.status) &&
        ['FAILED', 'EXECUTING'].includes(stmt.execStatus) &&
        (this.releaseStopped || this.detail?.status === 'EXECUTING') &&
        this.executionStmtAvailable(stmt)
      );
    },
    async handleRetryStmt(stmtId) {
      if (this.releaseWithdrawn || this.retrying) {
        return;
      }
      this.retrying = true;
      try {
        const stmt = (this.detail?.stmtGroups || []).flatMap((group) => group.stmts || []).find((row) => row.id === stmtId);
        // PER_TICKET_CONFIRM 发布单的单语句重试端点被后端一律拒绝(retryReleaseStmt 的 perTicket guard),
        // 按工单确认模式或已有执行单元时恒走发布单执行接口:重报异常 SQL、成功即续跑后续
        const viaReleaseExecute = !!stmt?.execution || this.detail?.executionMode === 'PER_TICKET_CONFIRM';
        const res = viaReleaseExecute
          ? await this.$services.govReleaseExecute({ data: { releaseId: Number(this.releaseId) } })
          : await this.$services.govReleaseRetryStmt({ data: { stmtId } });
        if (res.success) {
          this.$Message.success(this.$t('gov-v2-retry-success'));
          await this.loadDetail();
        }
      } finally {
        this.retrying = false;
      }
    },
    async handleExecuteModifiedRelease() {
      if (!this.canExecuteModifiedRelease || this.releaseWithdrawn || this.executingRelease) return;
      this.executingRelease = true;
      try {
        const res = await this.$services.govReleaseExecute({ data: { releaseId: Number(this.releaseId) } });
        if (res.success) {
          this.$Message.success(this.$t('publicRelease.executionResubmitted'));
          await this.loadDetail();
        } else {
          this.$Message.error(formatError(res.msg));
        }
      } finally {
        this.executingRelease = false;
      }
    },
    canAdminRepairStmt(stmt) {
      return this.canAdminRepairRelease && stmt.execStatus !== 'SUCCESS';
    },
    openAdminRepair(action, stmt = null) {
      if (this.releaseWithdrawn) return;
      this.adminRepairAction = action;
      this.adminRepairStmt = stmt;
      this.adminRepairReason = '';
      this.showAdminRepair = true;
    },
    async submitAdminRepair() {
      const reason = this.adminRepairReason.trim();
      if (this.adminRepairing || !reason || this.releaseWithdrawn) return;
      this.adminRepairing = true;
      const data = { action: this.adminRepairAction, reason };
      if (this.adminRepairStmt) {
        data.stmtId = this.adminRepairStmt.id;
      } else {
        data.releaseId = Number(this.releaseId);
      }
      try {
        const res = await this.$services.govReleaseAdminRepair({ data });
        if (res.success) {
          this.showAdminRepair = false;
          this.$Message.success(this.$t('publicRelease.adminRepair.done'));
          await this.loadDetail();
        } else {
          this.$Message.error(formatError(res.msg));
        }
      } finally {
        this.adminRepairing = false;
      }
    },
    async handleForceRecoverRelease() {
      if (!this.canForceRecoverRelease || this.recoveringRelease) return;
      this.recoveringRelease = true;
      try {
        const res = await this.$services.govReleaseForceRecover({ data: { releaseId: Number(this.releaseId) } });
        if (res.success) {
          this.$Message.success(this.$t('publicRelease.forceRecovered'));
          await this.loadDetail();
        } else {
          this.$Message.error(formatError(res.msg));
        }
      } finally {
        this.recoveringRelease = false;
      }
    },
    openReturnStmtModal(stmtId) {
      if (this.releaseWithdrawn) return;
      this.returnStmtId = stmtId;
      this.returnStmtReason = '';
      this.showReturnStmtModal = true;
    },
    async handleReturnStmtSubmit() {
      const stmtId = this.returnStmtId;
      if (this.releaseWithdrawn || this.returning || !stmtId) {
        return;
      }
      this.returning = true;
      try {
        const res = await this.$services.govReleaseReturnStmt({
          data: { stmtId, reason: this.returnStmtReason || undefined }
        });
        if (res.success) {
          this.$Message.success(this.$t('gov-release-return-success'));
          this.showReturnStmtModal = false;
          this.returnStmtReason = '';
          this.returnStmtId = null;
          await this.loadDetail();
        } else {
          this.$Message.error(formatError(res.msg));
        }
      } finally {
        this.returning = false;
      }
    },
    openReturnModal() {
      if (this.releaseWithdrawn || !this.canReturnRelease) return;
      this.returnReason = '';
      this.showReturnModal = true;
    },
    async handleReturnSubmit() {
      if (this.releaseWithdrawn || this.returningRelease || !this.canReturnRelease) return;
      const reason = this.returnReason.trim();
      if (!reason) {
        this.$Message.warning(this.$t('gov-release-return-reason-required'));
        return;
      }
      this.returningRelease = true;
      try {
        const res = await this.$services.govReleaseReturn({
          data: { releaseId: Number(this.releaseId), reason }
        });
        if (res.success) {
          this.$Message.success(this.$t('gov-release-return-release-success'));
          this.showReturnModal = false;
          this.returnReason = '';
          await this.loadDetail();
        } else {
          this.$Message.error(formatError(res.msg));
        }
      } finally {
        this.returningRelease = false;
      }
    },
    openCancelModal() {
      if (this.releaseWithdrawn || !this.canCancelRelease) return;
      this.cancelReason = '';
      this.showCancelModal = true;
    },
    async handleCancelSubmit() {
      if (this.releaseWithdrawn || this.cancellingRelease || !this.canCancelRelease) return;
      this.cancellingRelease = true;
      try {
        const res = await this.$services.govReleaseCancel({
          data: { releaseId: Number(this.releaseId), reason: this.cancelReason.trim() || undefined }
        });
        if (res.success) {
          this.$Message.success(this.$t('gov-release-cancel-success'));
          this.showCancelModal = false;
          this.cancelReason = '';
          await this.loadDetail();
        } else {
          this.$Message.error(formatError(res.msg));
        }
      } finally {
        this.cancellingRelease = false;
      }
    },
    async openResubmitModal() {
      if (this.releaseWithdrawn) return;
      this.resubmitTitle = this.detail.title || '';
      this.resubmitChangeDesc = '';
      this.resubmitSourceTickets = (this.detail.sourceTickets || []).map((t) => ({
        ticketId: t.ticketId,
        ticketTitle: t.ticketTitle,
        ticketStatus: t.ticketStatus,
        ticketType: t.ticketType,
        available: t.available,
        unavailableReason: t.unavailableReason,
        checked: true
      }));
      this.resubmitCandidates = [];
      this.resubmitCandidatesLoading = true;
      this.showResubmitModal = true;
      // Fetch addable tickets from the ledger (NOT_PROMOTED, not already in original list).
      // Failure degrades silently — modal still usable for original-list removal only.
      const originalIds = new Set(this.resubmitSourceTickets.map((t) => t.ticketId));
      try {
        const res = await this.$services.govLedgerList({ data: {} });
        if (res.success && res.data) {
          this.resubmitCandidates = res.data
            .filter((t) => !t.promoted && !originalIds.has(t.ticketId))
            .map((t) => ({
              ticketId: t.ticketId,
              ticketTitle: t.ticketTitle,
              ticketType: t.ticketType,
              checked: false
            }));
        }
      } catch {
        // Degrade: no addable candidates, modal remains usable for original-list removal
      } finally {
        this.resubmitCandidatesLoading = false;
      }
    },
    async handleResubmitSubmit() {
      if (this.releaseWithdrawn) return;
      if (this.resubmitting) {
        return;
      }
      const originalChecked = this.resubmitSourceTickets.filter((t) => t.available && t.checked).map((t) => t.ticketId);
      const candidateChecked = this.resubmitCandidates.filter((t) => t.checked).map((t) => t.ticketId);
      const ticketIds = [...new Set([...originalChecked, ...candidateChecked])];
      if (ticketIds.length === 0) {
        this.$Message.warning(this.$t('gov-release-resubmit-keep-at-least-one'));
        return;
      }
      this.resubmitting = true;
      try {
        const res = await this.$services.govReleaseResubmit({
          data: {
            releaseId: Number(this.releaseId),
            ticketIds,
            title: this.resubmitTitle || undefined,
            changeDesc: this.resubmitChangeDesc.trim()
          }
        });
        if (res.success) {
          this.$Message.success(this.$t('gov-release-resubmit-success'));
          this.showResubmitModal = false;
          await this.loadDetail();
        } else {
          this.$Message.error(formatError(res.msg));
        }
      } finally {
        this.resubmitting = false;
      }
    },
    govEventTypeText(eventType) {
      const key = GOV_EVENT_TYPE_I18N_KEYS[eventType];
      return key ? this.$t(key) : eventType;
    },
    govEventIcon(eventType) {
      return GOV_EVENT_ICONS[eventType] || 'ios-information-circle-outline';
    },
    releaseStatusText(status) {
      if (status === 'APPROVED' && this.releaseModifiedWaitExec) {
        return this.$t('publicRelease.status.MODIFIED_WAIT_EXEC');
      }
      if (['APPROVING', 'APPROVED', 'EXECUTING', 'DONE', 'PARTIAL_FAILED', 'RETURNED', 'REVISING', 'PAUSING', 'PAUSED'].includes(status)) {
        return this.$t(`publicRelease.status.${status}`);
      }
      const key = RELEASE_STATUS_I18N_KEYS[status];
      return key ? this.$t(key) : status || '-';
    },
    statusColor(status) {
      if (status === 'DONE') return 'success';
      if (status === 'PARTIAL_FAILED') return 'warning';
      if (status === 'REJECTED' || status === 'CANCELLED') return 'error';
      if (status === 'RETURNED') return 'warning';
      return 'primary';
    },
    shortHash(hash) {
      if (!hash) return '-';
      return hash.substring(0, 8);
    },
    formatDateTime(dt) {
      if (!dt) return '-';
      const ts = typeof dt === 'number' ? dt : Date.parse(dt);
      if (isNaN(ts)) return '-';
      const d = new Date(ts);
      const pad = (n) => String(n).padStart(2, '0');
      return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
    },
    formatJson(str) {
      if (!str) return '-';
      if (typeof str !== 'string') return JSON.stringify(str, null, 2);
      try {
        return JSON.stringify(JSON.parse(str), null, 2);
      } catch {
        return str;
      }
    }
  }
};
</script>

<style lang="less">
.db-change-release-detail {
  .release-detail-back {
    margin-bottom: 8px;
  }

  .gov-ghost-replay-hint {
    margin-bottom: 24px;
  }

  .page-section {
    margin-bottom: 32px;
  }

  .page-section__title {
    font-size: 16px;
    font-weight: 500;
    margin-bottom: 16px;
    padding-left: 10px;
    position: relative;

    &::before {
      content: '';
      position: absolute;
      left: 0;
      top: 50%;
      transform: translateY(-50%);
      width: 3px;
      height: 16px;
      background: var(--primary, #181d26);
      border-radius: 2px;
    }
  }

  .gov-detail-loading {
    display: flex;
    justify-content: center;
    padding: 80px 0;
  }

  .gov-detail-empty {
    text-align: center;
    padding: 80px 0;
    color: var(--muted, #41454d);
  }

  .gov-overview-grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
    gap: 12px 24px;
    background: var(--surface-soft, #f8fafc);
    padding: 16px 24px;
    border-radius: 10px;
  }

  .gov-overview-item {
    display: flex;
    align-items: center;
    gap: 8px;
    font-size: 14px;
    min-height: 28px;
  }

  .gov-overview-label {
    color: var(--muted, #41454d);
    flex-shrink: 0;
    min-width: 80px;
  }

  .gov-overview-item--full {
    grid-column: 1 / -1;
    flex-direction: column;
    align-items: flex-start;
    gap: 4px;
  }

  .gov-release-return-reason-text {
    font-size: 14px;
    line-height: 1.5;
    word-break: break-all;
  }

  .gov-release-actions {
    display: flex;
    gap: 12px;
    flex-wrap: wrap;
  }

  .gov-admin-repair-hint {
    margin-bottom: 16px;
    color: var(--muted, #41454d);
    font-size: 13px;
    line-height: 1.5;
  }

  .gov-source-tickets,
  .gov-resubmit-tickets {
    display: flex;
    flex-direction: column;
    gap: 0;
  }

  .gov-source-ticket-row,
  .gov-resubmit-ticket-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 8px 0;
    border-bottom: 1px solid #f0f0f0;
    gap: 12px;

    &:last-child {
      border-bottom: none;
    }

    &__info {
      display: flex;
      align-items: center;
      gap: 8px;
      min-width: 0;
      flex: 1;
    }

    &__id {
      font-size: 13px;
      font-family: Menlo, Monaco, 'Courier New', monospace;
      color: var(--muted, #41454d);
      flex-shrink: 0;
    }

    &__title {
      font-size: 14px;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    &__service {
      font-size: 13px;
      color: var(--muted, #41454d);
      margin-left: 4px;
    }

    &__status {
      display: flex;
      align-items: center;
      gap: 8px;
      flex-shrink: 0;
    }

    &__reason {
      font-size: 13px;
      color: #ed4014;
    }

    &.is-disabled {
      opacity: 0.6;
    }
  }

  // ADR-011 门禁 Override:列表行沿用少线框扁平行样式(同 gov-source-ticket-row),零新色值
  .gov-override-empty {
    font-size: 13px;
    color: var(--muted, #41454d);
    background: var(--surface-soft, #f8fafc);
    padding: 12px 16px;
    border-radius: 6px;
  }

  .gov-override-list {
    display: flex;
    flex-direction: column;
  }

  .gov-override-row {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 8px 0;
    border-bottom: 1px solid #f0f0f0;
    font-size: 13px;

    &:last-child {
      border-bottom: none;
    }

    &--head {
      color: var(--muted, #41454d);
    }
  }

  .gov-override-col {
    min-width: 0;

    &--gate {
      flex: 0 0 100px;
    }
    &--scope {
      flex: 0 0 90px;
    }
    &--reason {
      flex: 1;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    &--operator {
      flex: 0 0 120px;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    &--expire {
      flex: 0 0 150px;
    }
    &--status {
      flex: 0 0 80px;
    }
    &--action {
      flex: 0 0 60px;
      text-align: right;
    }
    // ADR-013 M3 路由 Override 记录的「消费（段号）」列（比操作列宽,容纳 段号+时间）
    &--consumed {
      flex: 0 0 180px;
      text-align: right;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
  }

  .gov-override-form {
    display: flex;
    flex-direction: column;
    gap: 8px;

    &__label {
      font-size: 14px;
      color: var(--muted, #41454d);
    }

    &__hint {
      font-size: 12px;
      color: var(--muted, #41454d);
    }
  }

  .gov-resubmit-form {
    display: flex;
    flex-direction: column;
    gap: 16px;

    &__title-row {
      display: flex;
      align-items: center;
      gap: 12px;
    }

    &__label {
      font-size: 14px;
      color: var(--muted, #41454d);
      flex-shrink: 0;
    }
  }

  .gov-mono {
    font-family: Menlo, Monaco, 'Courier New', monospace;
    font-size: 13px;
    word-break: break-all;
  }

  .gov-gate-result-json {
    font-family: Menlo, Monaco, 'Courier New', monospace;
    font-size: 12px;
    white-space: pre-wrap;
    word-break: break-all;
    max-height: 300px;
    overflow-y: auto;
    margin: 0;
    background: var(--surface-soft, #f8fafc);
    padding: 12px 16px;
    border-radius: 10px;
  }

  .gov-stmt-groups {
    display: flex;
    flex-direction: column;
    gap: 24px;
  }

  .gov-stmt-group {
    &__header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 8px 16px;
      background: var(--surface-soft, #f8fafc);
      border-radius: 6px;
      margin-bottom: 12px;
      cursor: pointer;
    }

    &__db {
      display: flex;
      align-items: center;
      gap: 8px;
      font-size: 14px;
      font-weight: 500;
      color: #181d26;
      min-width: 0;
      overflow-wrap: anywhere;
    }

    // 与工单详情页保持一致：数据库名用描边文本框标出，避免与工单标题混成一段纯文本。
    &__db-label {
      font-weight: 700;
      white-space: nowrap;
    }

    &__db-name {
      display: inline-block;
      padding: 2px 8px;
      border: 1px solid var(--border-color, #d9d9d9);
      border-radius: 4px;
      background: var(--bg-primary, #fff);
      font-weight: 700;
      line-height: 1.4;
    }

    // 状态列占据数据库名与右侧工具之间的剩余宽度并居中，和工单详情页的位置一致。
    &__state {
      flex: 1 1 auto;
      display: flex;
      align-items: center;
      justify-content: center;
      gap: 6px;
    }

    &__state-label {
      font-size: 13px;
      font-weight: 400;
      color: var(--text-secondary, #808695);
      white-space: nowrap;
    }

    // 状态用带底色的 chip 呈现，颜色由语义状态决定。
    &__status {
      display: inline-block;
      padding: 1px 10px;
      border-radius: 4px;
      font-size: 13px;
      font-weight: 600;
      line-height: 20px;
      white-space: nowrap;

      &.is-SUCCESS {
        color: #389e0d;
        background: #f6ffed;
      }
      &.is-FAILED {
        color: #cf1322;
        background: #fff1f0;
      }
      &.is-REVISION {
        color: #cf1322;
        background: #fff1f0;
      }
      &.is-PENDING {
        color: #8c8c8c;
        background: #f5f5f5;
      }
      &.is-EXECUTING {
        color: #1677ff;
        background: #e6f4ff;
      }
    }

    &__meta {
      display: flex;
      align-items: center;
      gap: 12px;
    }

    &__ds-id {
      font-size: 13px;
      color: var(--muted, #41454d);
      font-family: Menlo, Monaco, 'Courier New', monospace;
    }

    &__count {
      font-size: 13px;
      color: var(--muted, #41454d);
    }

    &__arrow {
      font-size: 14px;
      color: var(--muted, #41454d);
    }

    &__body {
      display: flex;
      flex-direction: column;
      gap: 12px;
    }
  }

  .gov-stmt-card {
    border: 1px solid #eaeaea;
    border-radius: 6px;
    overflow: hidden;

    &__header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 6px 16px;
      background: #fafafa;
    }

    &__seq {
      font-size: 14px;
      font-weight: 600;
      color: #181d26;
    }

    &__type-status {
      display: flex;
      align-items: center;
      gap: 8px;
    }

    &__status {
      font-size: 13px;
      font-weight: 500;

      &.is-SUCCESS {
        color: #18b566;
      }
      &.is-FAILED {
        color: #ed4014;
      }
      &.is-PENDING {
        color: #707070;
      }
      &.is-EXECUTING {
        color: #2d8cf0;
      }
    }

    &__sql {
      padding: 12px 16px;
    }

    &__meta {
      display: flex;
      gap: 16px;
      font-size: 13px;
      padding: 0 16px 8px;
      flex-wrap: wrap;
    }

    &__detail {
      color: #ed4014;
    }

    &__actions {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
      padding: 0 16px 12px;
    }

    // ADR-013 M3 冻结计划区块:浅底分区(少线框,与 gov-overview-grid 同款),零新色值
    &__plan {
      margin: 0 16px 12px;
      background: var(--surface-soft, #f8fafc);
      border-radius: 6px;
      padding: 12px 16px;
    }
  }

  .gov-plan-title {
    font-size: 13px;
    font-weight: 500;
    color: #181d26;
    margin-bottom: 8px;
  }

  .gov-plan-banner {
    margin-bottom: 8px;
  }

  .gov-plan-row {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 6px 0;
    border-bottom: 1px solid #f0f0f0;
    font-size: 13px;

    &:last-child {
      border-bottom: none;
    }

    &--head {
      color: var(--muted, #41454d);
    }
  }

  .gov-plan-col {
    min-width: 0;

    &--seg {
      flex: 0 0 40px;
    }
    &--type {
      flex: 0 0 110px;
    }
    &--stmts {
      flex: 0 0 80px;
    }
    &--table {
      flex: 1;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    &--rows {
      flex: 0 0 100px;
      text-align: right;
    }
    &--key {
      flex: 0 0 120px;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    &--status {
      flex: 0 0 100px;
      text-align: right;
    }
  }

  .gov-route-override-risk {
    margin-bottom: 8px;
  }

  .gov-event-timeline-list {
    display: flex;
    flex-direction: column;
    gap: 0;
  }

  .gov-event-timeline-row {
    display: flex;
    gap: 12px;
    padding: 8px 0;
    border-bottom: 1px solid #f0f0f0;

    &:last-child {
      border-bottom: none;
    }

    &__icon {
      font-size: 18px;
      color: var(--primary, #181d26);
      flex-shrink: 0;
      padding-top: 2px;
    }

    &__body {
      flex: 1;
      min-width: 0;
    }

    &__header {
      display: flex;
      align-items: center;
      gap: 12px;
      flex-wrap: wrap;
      font-size: 14px;
    }

    &__transition {
      color: var(--muted, #41454d);
      font-size: 13px;
      background: var(--surface-soft, #f8fafc);
      padding: 2px 8px;
      border-radius: 4px;
    }

    &__time {
      margin-left: auto;
      color: var(--muted, #41454d);
      font-size: 12px;
    }

    &__operator {
      color: var(--muted, #41454d);
      font-size: 13px;
      margin-top: 4px;
    }
  }
}

// 钉钉审批桥接出站面板(task 10-09):浅底分区(少线框,与工单详情面板同款)
.bridge-outbound-section {
  .ding-bridge-outbound {
    background: var(--surface-soft, #f8fafc);
    padding: 16px 24px;
    border-radius: 10px;
  }
}
</style>
