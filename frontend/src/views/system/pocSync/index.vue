<template>
  <div class="page-shell poc-sync-page">
    <div class="poc-tab-bar">
      <AppPageTabs :model-value="releaseScope" :tabs="scopeTabs" @change="handleScopeChange" />
    </div>

    <TableListLayout :show-footer="false">
      <template #left>
        <Button type="primary" ghost :loading="loading" @click="reload">
          {{ $t('shua-xin') }}
        </Button>
      </template>

      <template #table>
        <Table size="small" border :loading="loading" :columns="releaseColumns" :data="releases">
          <template #project="{ row }">
            <span v-if="row.projectName || row.projectId">{{ row.projectName || row.projectId }}</span>
            <span v-else class="text-muted">-</span>
          </template>
          <template #status="{ row }">
            <Tag :color="statusColor(row.status)" size="small">{{ statusLabel(row.status) }}</Tag>
          </template>
          <template #action="{ row }">
            <Button type="text" size="small" @click="handleViewRelease(row)">{{ $t('poc-detail') }}</Button>
            <Button
              v-if="isAdmin && row.status !== 'DONE' && row.status !== 'EXECUTING' && row.status !== 'CANCELLED'"
              type="text"
              size="small"
              @click="handleExecuteRelease(row)"
            >
              {{ $t('poc-execute') }}
            </Button>
            <Button v-if="isAdmin && row.status === 'EXECUTING'" type="text" size="small" @click="handlePauseRelease(row)">
              {{ $t('poc-pause') }}
            </Button>
          </template>
        </Table>
      </template>
    </TableListLayout>

    <Modal v-model="stmtVisible" :title="$t('poc-stmt-list')" :width="1240" footer-hide>
      <div v-if="currentRelease" class="modal-meta">
        <span>{{ $t('poc-release-no') }}: {{ currentRelease.releaseNo }}</span>
        <span>{{ $t('poc-project') }}: {{ currentRelease.projectName || currentRelease.projectId || '-' }}</span>
        <span>{{ $t('poc-project-group') }}: {{ currentRelease.projectGroupName || currentRelease.projectGroupId }}</span>
        <span>{{ $t('poc-status') }}: {{ statusLabel(currentRelease.status) }}</span>
        <span>{{ $t('poc-stmt-added-at') }}: {{ lastStmtAdded }}</span>
      </div>
      <Table size="small" border :loading="stmtLoading" :columns="stmtColumns" :data="stmts" :max-height="520">
        <template #stmtStatus="{ row }">
          <Tag :color="statusColor(row.status)" size="small">{{ statusLabel(row.status) }}</Tag>
        </template>
        <template #stmtAction="{ row }">
          <Button type="text" size="small" @click="handleViewUnits(row)">{{ $t('poc-view-units') }}</Button>
          <template v-if="isAdmin && row.status !== 'SUCCESS'">
            <Button type="text" size="small" @click="handleRetryStmt(row)">{{ $t('poc-stmt-retry') }}</Button>
            <Button type="text" size="small" @click="handleMarkApplied(row)">{{ $t('poc-stmt-mark-applied') }}</Button>
            <Button type="text" size="small" @click="handleIgnoreStmt(row)">{{ $t('poc-stmt-ignore') }}</Button>
          </template>
        </template>
      </Table>
      <div v-if="!stmts.length && !stmtLoading" class="empty-tip">{{ $t('poc-empty') }}</div>
    </Modal>

    <Modal v-model="unitVisible" :title="$t('poc-unit-list')" :width="1100" footer-hide>
      <Table size="small" border :loading="unitLoading" :columns="unitColumns" :data="units" :max-height="520">
        <template #unitStatus="{ row }">
          <Tag :color="statusColor(row.status)" size="small">{{ statusLabel(row.status) }}</Tag>
        </template>
        <template #unitAction="{ row }">
          <Button type="text" size="small" @click="handleViewTargets(row)">{{ $t('poc-view-targets') }}</Button>
          <template v-if="canOperateUnit(row)">
            <Button type="text" size="small" @click="handleEditUnit(row)">{{ $t('poc-unit-edit') }}</Button>
            <Button type="text" size="small" @click="handleDeleteUnit(row)">{{ $t('poc-unit-delete') }}</Button>
          </template>
        </template>
      </Table>
      <div v-if="!units.length && !unitLoading" class="empty-tip">{{ $t('poc-empty') }}</div>
    </Modal>

    <Modal v-model="unitEditVisible" :title="$t('poc-unit-edit-title')" :width="860">
      <p class="modal-hint">{{ $t('poc-unit-edit-hint') }}</p>
      <read-only-editor v-if="unitEditVisible" :text="unitEditSql" :read-only="false" :max-height="260" @update:text="unitEditSql = $event" />
      <template #footer>
        <Button @click="unitEditVisible = false">{{ $t('qu-xiao') }}</Button>
        <Button type="primary" :loading="unitEditSubmitting" @click="submitUnitEdit">{{ $t('bao-cun') }}</Button>
      </template>
    </Modal>

    <Modal v-model="targetVisible" :title="$t('poc-target-list')" :width="1000" footer-hide>
      <Table size="small" border :loading="targetLoading" :columns="targetColumns" :data="targets" :max-height="480">
        <template #targetStatus="{ row }">
          <Tag :color="statusColor(row.status)" size="small">{{ statusLabel(row.status) }}</Tag>
        </template>
      </Table>
      <div v-if="!targets.length && !targetLoading" class="empty-tip">{{ $t('poc-empty') }}</div>
    </Modal>
  </div>
</template>

<script>
import AppPageTabs from '@/components/layout/AppPageTabs';
import ReadOnlyEditor from '@/components/editor/ReadOnlyEditor';
import TableListLayout from '@/layout/TableListLayout';

const SCOPE_OPEN = 'OPEN';
const SCOPE_CLOSED = 'CLOSED';
const UNIT_EDITABLE_STATUSES = ['PENDING', 'FAILED'];

export default {
  name: 'Management_PocSync',
  components: { AppPageTabs, ReadOnlyEditor, TableListLayout },
  data() {
    return {
      loading: false,
      releaseScope: SCOPE_OPEN,
      releases: [],
      stmtVisible: false,
      stmtLoading: false,
      currentRelease: null,
      stmts: [],
      unitVisible: false,
      unitLoading: false,
      currentUnitStmt: null,
      units: [],
      targetVisible: false,
      targetLoading: false,
      targets: [],
      unitEditVisible: false,
      unitEditSubmitting: false,
      unitEditUnit: null,
      unitEditSql: ''
    };
  },
  computed: {
    isAdmin() {
      const user = this.$store.state.userInfo || {};
      return user.accountType === 'PRIMARY_ACCOUNT' || user.isMaintainer === true;
    },
    canOperateRelease() {
      const status = this.currentRelease?.status;
      return !!status && !['EXECUTING', 'DONE', 'CANCELLED'].includes(status);
    },
    scopeTabs() {
      return [
        { name: SCOPE_OPEN, label: this.$t('poc-tab-inflight') },
        { name: SCOPE_CLOSED, label: this.$t('poc-tab-finished') }
      ];
    },
    lastStmtAdded() {
      let latest = null;
      for (const stmt of this.stmts) {
        if (!stmt.gmtCreate) {
          continue;
        }
        if (!latest || new Date(stmt.gmtCreate) > new Date(latest)) {
          latest = stmt.gmtCreate;
        }
      }
      return latest ? this.formatTime(latest) : '-';
    },
    releaseColumns() {
      return [
        { title: this.$t('poc-release-no'), key: 'releaseNo', minWidth: 210 },
        { title: this.$t('poc-project'), slot: 'project', minWidth: 160 },
        {
          title: this.$t('poc-project-group'),
          key: 'projectGroupName',
          minWidth: 180,
          render: (h, p) => h('span', p.row.projectGroupName || p.row.projectGroupId)
        },
        { title: this.$t('poc-status'), slot: 'status', width: 110, align: 'center' },
        { title: this.$t('poc-created'), key: 'gmtCreate', width: 170, render: (h, p) => h('span', this.formatTime(p.row.gmtCreate)) },
        { title: this.$t('poc-action'), slot: 'action', width: 180, align: 'center' }
      ];
    },
    stmtColumns() {
      return [
        { title: this.$t('poc-stmt-seq'), key: 'id', width: 80 },
        { title: this.$t('poc-release-no'), key: 'releaseId', width: 110 },
        { title: this.$t('poc-source-db'), key: 'prodDbName', minWidth: 140 },
        { title: this.$t('poc-stmt-sql'), key: 'sqlContent', minWidth: 240, ellipsis: true, tooltip: true },
        { title: this.$t('poc-stmt-revision'), key: 'revision', width: 80, align: 'center' },
        {
          title: this.$t('poc-stmt-added-at'),
          key: 'gmtCreate',
          width: 170,
          render: (h, p) => h('span', this.formatTime(p.row.gmtCreate))
        },
        { title: this.$t('poc-stmt-remark'), key: 'remark', minWidth: 160, ellipsis: true, tooltip: true },
        { title: this.$t('poc-status'), slot: 'stmtStatus', width: 110 },
        { title: this.$t('poc-action'), slot: 'stmtAction', width: 250, align: 'center' }
      ];
    },
    unitColumns() {
      return [
        { title: this.$t('poc-unit-index'), key: 'stmtIndex', width: 70 },
        { title: this.$t('poc-unit-sql'), key: 'sqlText', minWidth: 280, ellipsis: true, tooltip: true },
        {
          title: this.$t('poc-unit-skip'),
          key: 'skipReason',
          width: 140,
          render: (h, p) => h('span', p.row.status === 'SKIPPED' ? this.skipReasonLabel(p.row.skipReason) : '-')
        },
        { title: this.$t('poc-status'), slot: 'unitStatus', width: 90 },
        { title: this.$t('poc-unit-error'), key: 'error', minWidth: 200, ellipsis: true, tooltip: true },
        {
          title: this.$t('poc-executed-at'),
          key: 'executedAt',
          width: 170,
          render: (h, p) => h('span', this.formatTime(p.row.executedAt))
        },
        { title: this.$t('poc-action'), slot: 'unitAction', width: 180, align: 'center' }
      ];
    },
    targetColumns() {
      return [
        { title: this.$t('poc-target-ds'), key: 'targetDsId', width: 120 },
        { title: this.$t('poc-target-db'), key: 'targetDbName', minWidth: 180 },
        { title: this.$t('poc-status'), slot: 'targetStatus', width: 100 },
        { title: this.$t('poc-target-error'), key: 'error', minWidth: 260, ellipsis: true, tooltip: true },
        { title: this.$t('poc-executed-at'), key: 'executedAt', width: 170, render: (h, p) => h('span', this.formatTime(p.row.executedAt)) }
      ];
    }
  },
  mounted() {
    this.reload();
  },
  methods: {
    reload() {
      this.loadReleases();
    },
    handleScopeChange(scope) {
      if (scope === this.releaseScope) {
        return;
      }
      this.releaseScope = scope;
      this.releases = [];
      this.loadReleases();
    },
    async loadReleases() {
      this.loading = true;
      try {
        const res = await this.$services.pocSyncReleases({ data: { limit: 100, statusScope: this.releaseScope } });
        this.releases = res.data || [];
        const refreshed = this.releases.find((item) => item.id === this.currentRelease?.id);
        if (refreshed) {
          this.currentRelease = refreshed;
        }
      } catch (e) {
        this.$Message.error(e.message || this.$t('poc-load-failed'));
      } finally {
        this.loading = false;
      }
    },
    handleExecuteRelease(row) {
      this.$Modal.confirm({
        title: this.$t('poc-execute-confirm-title'),
        content: this.$t('poc-execute-confirm-content'),
        onOk: async () => {
          try {
            await this.$services.pocSyncReleaseExecute({ data: { releaseId: row.id } });
            this.$Message.success(this.$t('poc-execute-submitted'));
            setTimeout(this.loadReleases, 1200);
          } catch (e) {
            this.$Message.error(e.message || this.$t('poc-load-failed'));
          }
        }
      });
    },
    handlePauseRelease(row) {
      this.$Modal.confirm({
        title: this.$t('poc-pause-confirm-title'),
        content: this.$t('poc-pause-confirm-content'),
        onOk: async () => {
          try {
            await this.$services.pocSyncReleasePause({ data: { releaseId: row.id } });
            this.$Message.success(this.$t('poc-pause-submitted'));
            setTimeout(this.loadReleases, 1200);
          } catch (e) {
            this.$Message.error(e.message || this.$t('poc-load-failed'));
          }
        }
      });
    },
    async handleViewRelease(row) {
      this.currentRelease = row;
      this.stmtVisible = true;
      await this.loadStmts(row);
    },
    async loadStmts(row) {
      this.stmtLoading = true;
      try {
        const res = await this.$services.pocSyncReleaseStmts({ data: { releaseId: row.id, limit: 500 } });
        this.stmts = res.data || [];
      } finally {
        this.stmtLoading = false;
      }
    },
    handleRetryStmt(row) {
      this.$Modal.confirm({
        title: this.$t('poc-stmt-retry-title'),
        content: this.$t('poc-stmt-retry-content'),
        onOk: () => this.submitStmtAction('pocSyncReleaseStmtRetry', row.id)
      });
    },
    handleMarkApplied(row) {
      this.$Modal.confirm({
        title: this.$t('poc-stmt-mark-applied-title'),
        content: this.$t('poc-stmt-mark-applied-content'),
        onOk: () => this.submitStmtAction('pocSyncReleaseStmtMarkApplied', row.id, this.$t('poc-stmt-mark-applied-remark'))
      });
    },
    handleIgnoreStmt(row) {
      this.$Modal.confirm({
        title: this.$t('poc-stmt-ignore-title'),
        content: this.$t('poc-stmt-ignore-content'),
        onOk: () => this.submitStmtAction('pocSyncReleaseStmtIgnore', row.id, this.$t('poc-stmt-ignore-remark'))
      });
    },
    async submitStmtAction(api, releaseStmtId, remark) {
      try {
        await this.$services[api]({ data: { releaseStmtId, remark } });
        this.$Message.success(this.$t('poc-stmt-action-submitted'));
        if (this.currentRelease) {
          await this.loadStmts(this.currentRelease);
        }
        this.loadReleases();
      } catch (e) {
        this.$Message.error(e.message || this.$t('poc-load-failed'));
      }
    },
    async handleViewUnits(row) {
      this.currentUnitStmt = row;
      this.unitVisible = true;
      await this.loadUnits(row);
    },
    async loadUnits(stmt) {
      this.unitLoading = true;
      try {
        const res = await this.$services.pocSyncReleaseUnits({ data: { releaseStmtId: stmt.id, limit: 500 } });
        this.units = res.data || [];
      } finally {
        this.unitLoading = false;
      }
    },
    canOperateUnit(row) {
      return this.isAdmin && this.canOperateRelease && UNIT_EDITABLE_STATUSES.includes(row.status);
    },
    handleEditUnit(row) {
      this.unitEditUnit = row;
      this.unitEditSql = row.sqlText || '';
      this.unitEditVisible = true;
    },
    async submitUnitEdit() {
      if (!this.unitEditSql.trim()) {
        this.$Message.warning(this.$t('poc-unit-sql-required'));
        return;
      }
      this.unitEditSubmitting = true;
      try {
        await this.$services.pocSyncReleaseUnitUpdate({
          data: { unitId: this.unitEditUnit.id, sqlText: this.unitEditSql }
        });
        this.unitEditVisible = false;
        this.$Message.success(this.$t('poc-unit-action-submitted'));
        this.refreshAfterUnitChange();
      } catch (e) {
        this.$Message.error(e.message || this.$t('poc-load-failed'));
      } finally {
        this.unitEditSubmitting = false;
      }
    },
    handleDeleteUnit(row) {
      this.$Modal.confirm({
        title: this.$t('poc-unit-delete-title'),
        content: this.$t('poc-unit-delete-content'),
        onOk: async () => {
          try {
            await this.$services.pocSyncReleaseUnitDelete({ data: { unitId: row.id } });
            this.$Message.success(this.$t('poc-unit-action-submitted'));
            this.refreshAfterUnitChange();
          } catch (e) {
            this.$Message.error(e.message || this.$t('poc-load-failed'));
          }
        }
      });
    },
    refreshAfterUnitChange() {
      setTimeout(async () => {
        this.loadReleases();
        if (this.currentUnitStmt) {
          await this.loadUnits(this.currentUnitStmt);
        }
        if (this.currentRelease) {
          await this.loadStmts(this.currentRelease);
        }
      }, 1200);
    },
    skipReasonLabel(reason) {
      if (!reason) {
        return '-';
      }
      return this.$t(`poc-skip-${String(reason).toLowerCase().replace(/_/g, '-')}`);
    },
    async handleViewTargets(row) {
      this.targetVisible = true;
      this.targetLoading = true;
      try {
        const res = await this.$services.pocSyncReleaseTargets({ data: { unitId: row.id, limit: 500 } });
        this.targets = res.data || [];
      } finally {
        this.targetLoading = false;
      }
    },
    statusColor(status) {
      const map = {
        COLLECTING: 'blue',
        READY: 'cyan',
        EXECUTING: 'processing',
        PAUSED: 'warning',
        PARTIAL: 'warning',
        DONE: 'success',
        CANCELLED: 'default',
        PENDING: 'default',
        SUCCESS: 'success',
        FAILED: 'error',
        SKIPPED: 'default',
        APPLIED: 'cyan',
        IGNORED: 'default'
      };
      return map[status] || 'default';
    },
    statusLabel(status) {
      return this.$t(`poc-status-${String(status).toLowerCase()}`);
    },
    formatTime(t) {
      return t ? new Date(t).toLocaleString() : '';
    }
  }
};
</script>

<style lang="less" scoped>
.poc-tab-bar {
  padding: 0 20px;
}

.text-muted {
  color: var(--text-secondary);
}

.modal-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 24px;
  padding: 0 0 16px;
  color: var(--text-secondary);
  font-size: 13px;
}

.modal-hint {
  margin: 0 0 12px;
  color: var(--text-secondary);
  font-size: 13px;
}

.empty-tip {
  padding: 24px 0;
  text-align: center;
  color: var(--text-secondary);
  font-size: 13px;
}
</style>
