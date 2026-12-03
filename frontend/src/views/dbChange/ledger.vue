<template>
  <div class="page-shell db-change-ledger">
    <TableListLayout :show-footer="false">
      <template #left>
        <ProjectOwnershipSelect
          :project-id="ownershipFilter.projectId"
          :model-value="ownershipFilter.projectGroupId"
          :active-only="false"
          @change="changeOwnershipFilter"
        />
        <Checkbox v-model="unassignedOnly" @on-change="changeUnassigned">{{ $t('ownership-unassigned') }}</Checkbox>
        <Select v-model="dbFilter" clearable :placeholder="$t('gov-ledger-filter-db')" style="width: 240px">
          <Option value="" :label="$t('gov-ledger-filter-all')">{{ $t('gov-ledger-filter-all') }}</Option>
          <Option v-for="db in dbOptions" :key="db.value" :value="db.value" :label="db.label">
            {{ db.label }}
          </Option>
        </Select>
        <Select v-model="ticketTypeFilter" clearable :placeholder="$t('gov-ledger-filter-type')" style="width: 160px">
          <Option value="" :label="$t('gov-ledger-filter-all')">{{ $t('gov-ledger-filter-all') }}</Option>
          <Option value="PRE_DDL" :label="$t('gov-v2-type-pre-ddl')">{{ $t('gov-v2-type-pre-ddl') }}</Option>
          <Option value="PROD_DML" :label="$t('gov-v2-type-prod-dml')">{{ $t('gov-v2-type-prod-dml') }}</Option>
        </Select>
      </template>
      <template #right>
        <Button v-if="isAdministrator" class="ledger-excluded-btn" @click="openExclusions">{{ $t('gov-ledger-excluded-open') }}</Button>
        <Button type="primary" :disabled="!canCreateRelease" :loading="creating" @click="handleShowCreateModal">
          {{ $t('gov-ledger-create-release') }}
        </Button>
      </template>

      <template #table>
        <Table
          size="small"
          border
          :height="tableHeight"
          :loading="listLoading"
          :columns="ledgerColumns"
          :data="filteredTickets"
          :row-selection="rowSelection"
          row-key="ticketId"
        >
          <template #ownership="{ row }">
            <div>{{ row.projectName || $t('ownership-unassigned') }}</div>
            <div>{{ row.projectGroupName || '-' }}</div>
            <Button v-if="canCorrect(row)" type="text" size="small" @click="openCorrection(row)">{{ $t('ownership-correct') }}</Button>
          </template>
          <template #ticketType="{ row }">
            <Tag v-if="row.ticketType === 'PROD_DML'" color="warning">{{ $t('gov-v2-type-prod-dml') }}</Tag>
            <Tag v-else-if="row.ticketType === 'PRE_DDL'" color="primary">{{ $t('gov-v2-type-pre-ddl') }}</Tag>
            <span v-else>-</span>
          </template>
          <template #action="{ row }">
            <Button v-if="isAdministrator" type="text" size="small" @click="openExclude(row)">{{ $t('gov-ledger-exclude') }}</Button>
          </template>
        </Table>
      </template>
    </TableListLayout>

    <Modal :model-value="!!correction" :title="$t('ownership-correct')" :mask-closable="!correcting" @on-cancel="correction = null">
      <p class="ownership-correction-hint">{{ $t('ownership-correct-hint') }}</p>
      <ProjectOwnershipSelect v-if="correction" :key="correction.ticketId" v-model="correctionGroupId" v-model:project-id="correctionProjectId" />
      <template #footer>
        <Button :disabled="correcting" @click="correction = null">{{ $t('qu-xiao') }}</Button>
        <Button type="primary" :loading="correcting" :disabled="!correctionGroupId" @click="saveCorrection">{{ $t('bao-cun') }}</Button>
      </template>
    </Modal>
    <Modal
      v-model="createModalVisible"
      class-name="ledger-create-modal"
      :title="$t('gov-ledger-create-release-title')"
      :ok-text="$t('gov-ledger-confirm-create')"
      :cancel-text="$t('gov-ledger-cancel')"
      :loading="creating"
      @on-ok="handleCreateRelease"
    >
      <div class="ledger-create-form">
        <div class="ledger-create-row">
          <span class="ledger-create-label">{{ $t('gov-ledger-selected-count') }}</span>
          <span class="ledger-create-box ledger-create-box--count">{{ selectedTickets.length }}</span>
        </div>
        <div class="ledger-create-row">
          <span class="ledger-create-label">{{ $t('gov-ledger-target-dbs') }}</span>
          <div class="ledger-create-db-list">
            <span v-for="db in targetProdDbs" :key="db" class="ledger-create-box">{{ db }}</span>
          </div>
        </div>
        <div class="ledger-create-row">
          <span class="ledger-create-label">{{ $t('release-execution-mode') }}</span>
          <RadioGroup v-model="createExecutionMode" class="ledger-create-modes">
            <div v-for="opt in executionModeOptions" :key="opt.value" class="ledger-create-mode">
              <Radio :label="opt.value">{{ opt.text }}</Radio>
              <p v-if="createExecutionMode === opt.value" class="ledger-create-mode__hint">{{ opt.hint }}</p>
            </div>
          </RadioGroup>
        </div>
        <div class="ledger-create-row ledger-create-row--top">
          <span class="ledger-create-label">{{ $t('gov-ledger-release-title-label') }}</span>
          <div class="ledger-create-field">
            <Input v-model="createTitle" :placeholder="$t('gov-ledger-title-optional')" maxlength="255" />
            <p class="ledger-create-hint">{{ $t('gov-ledger-title-hint') }}</p>
          </div>
        </div>
        <div class="ledger-create-row ledger-create-row--top">
          <span class="ledger-create-label">{{ $t('gov-release-change-desc-label') }}</span>
          <Input
            v-model="createChangeDesc"
            type="textarea"
            :rows="3"
            :maxlength="2048"
            show-word-limit
            :placeholder="$t('gov-ledger-change-desc-placeholder')"
          />
        </div>
        <Alert v-if="selectedHasGhostRouted" type="warning" show-icon>
          {{ $t('gov-ledger-ghost-replay-hint') }}
        </Alert>
        <!-- B7 N3 发布链披露 (the B6 M3 twin): 分批源工单的 PROD 重放为直接执行(单条大 DML) -->
        <Alert v-if="selectedHasDmlBatchRouted" type="warning" show-icon>
          {{ $t('gov-ledger-dml-batch-replay-hint') }}
        </Alert>
      </div>
    </Modal>

    <Modal :model-value="!!excludeTarget" :title="$t('gov-ledger-exclude-title')" :mask-closable="!excluding" @on-cancel="excludeTarget = null">
      <p class="ledger-exclude-hint">{{ $t('gov-ledger-exclude-hint') }}</p>
      <p v-if="excludeTarget" class="ledger-exclude-ticket">{{ excludeTarget.ticketId }} {{ excludeTarget.ticketTitle }}</p>
      <Input
        v-model="excludeReason"
        type="textarea"
        :rows="3"
        :maxlength="1024"
        show-word-limit
        :placeholder="$t('gov-ledger-exclude-reason-placeholder')"
      />
      <template #footer>
        <Button :disabled="excluding" @click="excludeTarget = null">{{ $t('qu-xiao') }}</Button>
        <Button type="error" :loading="excluding" :disabled="!excludeReason.trim()" @click="submitExclude">
          {{ $t('gov-ledger-exclude-confirm') }}
        </Button>
      </template>
    </Modal>

    <Modal v-model="exclusionsVisible" :title="$t('gov-ledger-excluded-title')" width="900" footer-hide>
      <div class="ledger-exclusion-toolbar">
        <p class="ledger-exclude-hint">{{ $t('gov-ledger-excluded-hint') }}</p>
        <Select v-model="exclusionsRange" style="width: 150px" @on-change="loadExclusions">
          <Option v-for="option in exclusionRangeOptions" :key="option.value" :value="option.value" :label="option.label" />
        </Select>
      </div>
      <Table size="small" border :loading="exclusionsLoading" :columns="exclusionColumns" :data="exclusions">
        <template #action="{ row }">
          <Button type="text" size="small" :loading="restoringId === row.ticketId" @click="submitRestore(row)">
            {{ $t('gov-ledger-restore') }}
          </Button>
        </template>
      </Table>
      <div v-if="!exclusions.length && !exclusionsLoading" class="ledger-exclude-empty">{{ $t('gov-ledger-excluded-empty') }}</div>
    </Modal>
  </div>
</template>

<script>
import TableListLayout from '@/layout/TableListLayout';
import { mapState } from 'vuex';
import ProjectOwnershipSelect from '@/components/function/ProjectOwnershipSelect';
import formatError from '@/services/formatError';

export default {
  name: 'DbChangeLedger',
  components: { ProjectOwnershipSelect, TableListLayout },
  data() {
    return {
      ledgerTickets: [],
      ownershipFilter: { projectId: null, projectGroupId: null },
      unassignedOnly: false,
      correction: null,
      correctionProjectId: null,
      correctionGroupId: null,
      correcting: false,
      listGeneration: 0,
      listLoading: false,
      selectedTickets: [],
      selectedRowKeys: [],
      dbFilter: null,
      ticketTypeFilter: null,
      createModalVisible: false,
      createTitle: '',
      createChangeDesc: '',
      createExecutionMode: 'AUTO',
      creating: false,
      excludeTarget: null,
      excludeReason: '',
      excluding: false,
      exclusionsVisible: false,
      exclusions: [],
      exclusionsLoading: false,
      exclusionsRange: 'WEEK',
      restoringId: null,
      tableHeight: 0
    };
  },
  computed: {
    ...mapState(['userInfo']),
    isAdministrator() {
      return Boolean(this.userInfo?.isMaintainer === true || this.userInfo?.maintainer === true || this.userInfo?.accountType === 'PRIMARY_ACCOUNT');
    },
    exclusionColumns() {
      return [
        { title: this.$t('gov-ledger-ticket-id'), key: 'ticketId', width: 90 },
        { title: this.$t('gov-ledger-ticket-title'), key: 'ticketTitle', minWidth: 160, ellipsis: true, tooltip: true },
        { title: this.$t('gov-ledger-exclude-reason'), key: 'reason', minWidth: 180, ellipsis: true, tooltip: true },
        { title: this.$t('gov-ledger-exclude-operator'), key: 'operatorUid', width: 120 },
        { title: this.$t('gov-ledger-exclude-time'), key: 'gmtCreate', width: 160 },
        { title: '', slot: 'action', width: 90, fixed: 'right' }
      ];
    },
    exclusionRangeOptions() {
      return [
        { value: 'WEEK', label: this.$t('gov-ledger-exclude-range-week') },
        { value: 'MONTH', label: this.$t('gov-ledger-exclude-range-month') },
        { value: 'HALF_YEAR', label: this.$t('gov-ledger-exclude-range-half-year') },
        { value: 'ALL', label: this.$t('gov-ledger-exclude-range-all') }
      ];
    },
    canCreateRelease() {
      return this.selectedTickets.length > 0 && !this.creating;
    },
    rowSelection() {
      return {
        // 筛选切换后已选行不在当前数据源,antd 默认会丢弃其 key;保留以支持跨筛选累积勾选
        preserveSelectedRowKeys: true,
        selectedRowKeys: this.selectedRowKeys,
        onChange: (selectedRowKeys, selectedRows) => {
          this.selectedRowKeys = selectedRowKeys;
          this.selectedTickets = selectedRows;
        },
        getCheckboxProps: (record) => ({ disabled: record.promoted })
      };
    },
    dbOptions() {
      const seen = new Map();
      for (const t of this.ledgerTickets) {
        for (const db of t.preDbs || []) {
          const value = `${db.dsId}|${db.dbName}`;
          if (!seen.has(value)) {
            seen.set(value, `${db.dsName}/${db.dbName}`);
          }
        }
      }
      const result = [];
      for (const [value, label] of seen) {
        result.push({ value, label });
      }
      return result;
    },
    filteredTickets() {
      return this.ledgerTickets.filter((t) => {
        if (this.dbFilter) {
          const matched = (t.preDbs || []).some((db) => `${db.dsId}|${db.dbName}` === this.dbFilter);
          if (!matched) return false;
        }
        if (this.ticketTypeFilter && t.ticketType !== this.ticketTypeFilter) return false;
        return true;
      });
    },
    ledgerColumns() {
      return [
        {
          title: this.$t('gov-ledger-ticket-id'),
          key: 'ticketId',
          width: 90,
          render: (h, params) =>
            h(
              'a',
              {
                onClick: () => this.goTicketDetail(params.row),
                style: { cursor: 'pointer' }
              },
              params.row.ticketId
            )
        },
        { title: this.$t('gov-ledger-ticket-title'), key: 'ticketTitle', minWidth: 160, ellipsis: true, tooltip: true },
        { title: this.$t('ownership-title'), slot: 'ownership', minWidth: 200 },
        { title: this.$t('gov-ledger-ticket-type'), slot: 'ticketType', width: 110, align: 'center' },
        {
          title: this.$t('gov-ledger-pre-db'),
          key: 'preDbs',
          minWidth: 160,
          ellipsis: true,
          render: (h, params) => {
            if (params.row.ticketType === 'PROD_DML') {
              return h('span', this.$t('zhan-wei-fu'));
            }
            const dbs = params.row.preDbs || [];
            const text = dbs.map((db) => `${db.dsName}/${db.dbName}`).join(', ');
            return h('span', text || '-');
          }
        },
        {
          title: this.$t('gov-ledger-prod-db'),
          key: 'prodDbs',
          minWidth: 160,
          ellipsis: true,
          render: (h, params) => {
            const dbs = params.row.prodDbs || [];
            const text = Array.isArray(dbs) ? dbs.join(', ') : String(dbs || '');
            return h('span', text || '-');
          }
        },
        { title: this.$t('gov-ledger-executor'), key: 'ownerUid', width: 130 },
        { title: this.$t('gov-ledger-exec-time'), key: 'gmtCreate', width: 170, render: (h, params) => this.formatDateTime(params.row.gmtCreate) },
        { title: this.$t('gov-ledger-sql-summary'), key: 'sqlSummary', minWidth: 200, ellipsis: true, tooltip: true },
        { title: this.$t('gov-ledger-action'), slot: 'action', width: 120, align: 'center', fixed: 'right' }
      ];
    },
    executionModeOptions() {
      return [
        { value: 'AUTO', text: this.$t('release-execution-auto'), hint: this.$t('release-execution-auto-hint') },
        {
          value: 'PER_TICKET_CONFIRM',
          text: this.$t('release-execution-per-ticket'),
          hint: this.$t('release-execution-per-ticket-hint')
        }
      ];
    },
    targetProdDbs() {
      const seen = new Set();
      const result = [];
      for (const t of this.selectedTickets) {
        for (const db of t.prodDbs || []) {
          if (!seen.has(db)) {
            seen.add(db);
            result.push(db);
          }
        }
      }
      return result;
    },
    // B6 M3 发布链过渡明示：选中工单含无锁(gh-ost)路由语句时，合并确认处提示生产重放为直接执行
    selectedHasGhostRouted() {
      return this.selectedTickets.some((t) => t.ghostRouted);
    },
    // B7 N3 发布链披露：选中工单含无锁数据变更(分批)路由语句时，同款合并确认提示
    selectedHasDmlBatchRouted() {
      return this.selectedTickets.some((t) => t.dmlBatchRouted);
    }
  },
  mounted() {
    this.loadList();
    this.$nextTick(this.updateTableHeight);
    window.addEventListener('resize', this.updateTableHeight);
  },
  beforeUnmount() {
    window.removeEventListener('resize', this.updateTableHeight);
  },
  methods: {
    updateTableHeight() {
      const box = this.$el.querySelector('.table-container');
      if (!box) return;
      this.tableHeight = Math.max(box.clientHeight, 320);
    },
    changeOwnershipFilter(value) {
      this.ownershipFilter = value;
      this.unassignedOnly = false;
      this.loadList();
    },
    changeUnassigned() {
      if (this.unassignedOnly) this.ownershipFilter = { projectId: null, projectGroupId: null };
      this.loadList();
    },
    canCorrect(row) {
      return (
        !row.promoted &&
        (row.ownerUid === this.userInfo?.uid || this.userInfo?.accountType === 'PRIMARY_ACCOUNT' || this.userInfo?.isMaintainer === true)
      );
    },
    openCorrection(row) {
      this.correction = row;
      this.correctionProjectId = row.projectId;
      this.correctionGroupId = null;
    },
    async saveCorrection() {
      if (this.correcting || !this.correctionGroupId) return;
      this.correcting = true;
      try {
        const res = await this.$services.govLedgerOwnership({
          data: {
            ticketId: this.correction.ticketId,
            currentProjectGroupId: this.correction.projectGroupId,
            projectGroupId: this.correctionGroupId
          }
        });
        if (res.success) {
          this.correction = null;
          await this.loadList();
        }
      } finally {
        this.correcting = false;
      }
    },
    async loadList() {
      const generation = ++this.listGeneration;
      this.selectedTickets = [];
      this.selectedRowKeys = [];
      this.listLoading = true;
      try {
        const res = await this.$services.govLedgerList({ data: { ...this.ownershipFilter, unassignedOnly: this.unassignedOnly } });
        if (res.success && generation === this.listGeneration) {
          this.ledgerTickets = res.data || [];
          this.selectedRowKeys = [];
          this.selectedTickets = [];
        }
      } finally {
        if (generation === this.listGeneration) this.listLoading = false;
      }
    },
    goTicketDetail(row) {
      if (!row || !row.ticketId) {
        return;
      }
      this.$router.push({
        path: `/ticket/${row.ticketId}`,
        query: { from: 'ledger' }
      });
    },
    handleShowCreateModal() {
      if (this.selectedTickets.length === 0) {
        return;
      }
      const groupIds = new Set(this.selectedTickets.map((t) => t.projectGroupId));
      if (groupIds.has(null) || groupIds.has(undefined) || groupIds.size !== 1) {
        this.$Message.error(this.$t('ownership-merge-hint'));
        return;
      }
      this.createTitle = '';
      this.createChangeDesc = '';
      this.createExecutionMode = 'AUTO';
      this.createModalVisible = true;
    },
    async handleCreateRelease() {
      if (this.creating || this.selectedTickets.length === 0) {
        return;
      }
      this.creating = true;
      try {
        const ticketIds = this.selectedTickets.map((t) => t.ticketId);
        const res = await this.$services.govReleaseCreate({
          data: { ticketIds, title: this.createTitle || undefined, changeDesc: this.createChangeDesc.trim(), executionMode: this.createExecutionMode }
        });
        if (res.success) {
          const releaseId = res.data;
          this.$Message.success(this.$t('gov-ledger-create-success'));
          this.createModalVisible = false;
          this.selectedTickets = [];
          this.selectedRowKeys = [];
          await this.loadList();
          this.$router.push(`/dbChange/release/${releaseId}`);
        } else {
          this.$Message.error(formatError(res.msg));
        }
      } finally {
        this.creating = false;
      }
    },
    openExclude(row) {
      this.excludeTarget = row;
      this.excludeReason = '';
    },
    async submitExclude() {
      if (this.excluding || !this.excludeTarget || !this.excludeReason.trim()) return;
      this.excluding = true;
      try {
        const res = await this.$services.govLedgerExclude({
          data: { ticketId: this.excludeTarget.ticketId, reason: this.excludeReason.trim() }
        });
        if (res.success) {
          this.$Message.success(this.$t('gov-ledger-exclude-success'));
          this.excludeTarget = null;
          await this.loadList();
        }
      } finally {
        this.excluding = false;
      }
    },
    async openExclusions() {
      this.exclusionsVisible = true;
      await this.loadExclusions();
    },
    async loadExclusions() {
      this.exclusionsLoading = true;
      try {
        const res = await this.$services.govLedgerExclusions({ data: { range: this.exclusionsRange } });
        if (res.success) {
          this.exclusions = res.data || [];
        }
      } finally {
        this.exclusionsLoading = false;
      }
    },
    async submitRestore(row) {
      this.restoringId = row.ticketId;
      try {
        const res = await this.$services.govLedgerRestore({ data: { ticketId: row.ticketId } });
        if (res.success) {
          this.$Message.success(this.$t('gov-ledger-restore-success'));
          await this.loadExclusions();
          await this.loadList();
        }
      } finally {
        this.restoringId = null;
      }
    },
    formatDateTime(dt) {
      if (!dt) return '-';
      const ts = typeof dt === 'number' ? dt : Date.parse(dt);
      if (isNaN(ts)) return '-';
      const d = new Date(ts);
      const pad = (n) => String(n).padStart(2, '0');
      return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
    }
  }
};
</script>

<style lang="less">
.db-change-ledger {
  .gov-mono {
    font-family: Menlo, Monaco, 'Courier New', monospace;
    font-size: 13px;
    word-break: break-all;
  }
}

// Modal 默认传送到 body 下，样式不能挂在 .db-change-ledger 里，改用弹窗自己的类名。
.ledger-create-modal {
  .ledger-create-form {
    display: flex;
    flex-direction: column;
    gap: 16px;
  }

  .ledger-create-row {
    display: flex;
    align-items: center;
    gap: 12px;
    font-size: 14px;

    > .ivu-input-wrapper,
    > .ivu-input,
    > .ivu-radio-group {
      flex: 1;
      min-width: 0;
    }

    &--top {
      align-items: flex-start;
    }
  }

  .ledger-create-label {
    width: 96px;
    color: var(--text-secondary);
    flex-shrink: 0;
    line-height: 32px;
  }

  .ledger-create-field {
    flex: 1;
    min-width: 0;
  }

  .ledger-create-hint {
    margin: 6px 0 0;
    font-size: 13px;
    line-height: 20px;
    color: var(--text-tertiary);
  }

  /* 只框住取值本身，不加底色：层次靠留白和标题，不靠色块。 */
  .ledger-create-box {
    display: inline-flex;
    align-items: center;
    min-height: 32px;
    padding: 0 10px;
    border: 1px solid var(--border-light);
    border-radius: 6px;
    background: transparent;
    font-size: 14px;
    line-height: 20px;
    word-break: break-all;

    &--count {
      min-width: 64px;
    }
  }

  /* 目标生产库一行一个，按列排开。 */
  .ledger-create-db-list {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 8px;
    justify-items: start;
    min-width: 0;
  }

  .ledger-create-modes {
    display: flex;
    flex-direction: column;
    gap: 4px;
  }

  .ledger-create-mode {
    &__hint {
      margin: 2px 0 6px 24px;
      font-size: 13px;
      line-height: 20px;
      color: var(--text-tertiary);
    }
  }
}

// 与创建弹窗同理：弹窗渲染在 body 下，样式挂在页面根类之外。
.ledger-excluded-btn {
  margin-right: 8px;
}
.ledger-exclude-hint {
  margin: 0 0 12px;
  font-size: 13px;
  line-height: 20px;
  color: var(--text-tertiary);
}
.ledger-exclusion-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;

  .ledger-exclude-hint {
    margin: 0;
  }
}
.ledger-exclude-ticket {
  margin: 0 0 8px;
  font-size: 14px;
  color: var(--text-primary);
  word-break: break-all;
}
.ledger-exclude-empty {
  padding: 24px 0;
  text-align: center;
  color: var(--text-tertiary);
}
</style>
