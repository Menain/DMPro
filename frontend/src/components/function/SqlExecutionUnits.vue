<template>
  <section v-if="execution" class="sql-execution-units">
    <div class="sql-execution-units__heading">
      <span>{{ $t('sqlExecution.progress', { value: execution.executionUnitProgress }) }}</span>
    </div>
    <p v-if="hasWarning" class="sql-execution-units__warning" role="status">{{ $t('sqlExecution.warning') }}</p>
    <p v-if="hasUnknown" class="sql-execution-units__warning" role="status">{{ $t('sqlExecution.unknownEditHint') }}</p>
    <section v-for="section in executionSections" :key="section.key" class="sql-execution-units__section" :data-execution-section="section.key">
      <div class="sql-execution-units__heading">
        <button
          type="button"
          class="sql-execution-units__toggle"
          :aria-expanded="expanded[section.key]"
          @click="expanded[section.key] = !expanded[section.key]"
        >
          <Icon :type="expanded[section.key] ? 'ios-arrow-down' : 'ios-arrow-forward'" />
          {{ $t(section.title) }} ({{ displayRows(section).length }})
        </button>
        <span v-if="section.key === 'applied'" class="sql-execution-units__muted">{{ $t('sqlExecution.locked') }}</span>
      </div>
      <div v-show="expanded[section.key]" class="sql-execution-units__table-scroll">
        <table class="sql-execution-units__table">
          <thead>
            <tr>
              <th>{{ $t('sqlExecution.unitColumn') }}</th>
              <th>{{ $t('sqlExecution.resultColumn') }}</th>
              <th>{{ $t('sqlExecution.startedColumn') }}</th>
              <th>{{ $t('sqlExecution.finishedColumn') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(row, index) in displayRows(section)" :key="row.key" :data-unit-id="row.source?.unit.unitId || row.key">
              <td>
                <div class="sql-execution-units__heading sql-execution-units__unit-label">
                  <span>
                    {{ $t('sqlExecution.unitHeading', { order: index + 1, kind: $t(`sqlExecution.kind.${row.source?.unit.kind || 'STATEMENT'}`) }) }}
                  </span>
                  <template v-if="isEditableSection(section)">
                    <Button v-if="!production" type="text" size="small" @click="addDraft(index)">{{ $t('sqlExecution.addUnit') }}</Button>
                    <Button type="text" size="small" @click="removeDraft(index)">
                      {{ $t('sqlExecution.removeUnit') }}
                    </Button>
                  </template>
                </div>
                <read-only-editor
                  v-if="isEditableSection(section)"
                  :text="row.sql"
                  :read-only="false"
                  :ds-type="dsType"
                  :max-height="240"
                  @update:text="updateDraft(index, $event)"
                />
                <pre v-else class="sql-execution-units__sql" :style="sqlStyle">{{ row.sql }}</pre>
              </td>
              <td>
                <span :class="statusClass(row.source?.status)">{{ statusText(row.source?.status) }}</span>
                <span v-if="routeText(row.source?.result?.route)" class="sql-execution-units__route">{{ routeText(row.source.result.route) }}</span>
                <!-- 执行结果异常（FAILED/UNKNOWN）时只有申请人能确认这条语句到底有没有生效 -->
                <Button v-if="canVerify(row)" type="text" size="small" @click="$emit('verify', row.source)">
                  {{ $t('sqlExecution.verify') }}
                </Button>
                <div v-if="routePercent(row) != null" class="sql-execution-units__route-progress">
                  <Progress :percent="routePercent(row)" :status="routeBarStatus(row)" :stroke-width="6" />
                </div>
                <p v-if="row.source?.result?.message" class="sql-execution-units__error">{{ row.source.result.message }}</p>
                <p v-if="row.source?.result?.rollbackConfirmed" class="sql-execution-units__muted">{{ $t('sqlExecution.rollbackConfirmed') }}</p>
                <div
                  v-for="result in row.source?.result?.statements || []"
                  :key="result.statementOrder"
                  class="sql-execution-units__statement-result"
                >
                  <span>
                    {{ $t('sqlExecution.statement', { order: result.statementOrder }) }} {{ statusText(result.status) }}
                    <Button v-if="result.columns" type="text" size="small" class="sql-execution-units__result-link" @click="openResult(result)">
                      {{ $t('sqlExecution.viewResult', { count: result.rows?.length || 0 }) }}
                    </Button>
                  </span>
                  <span v-if="result.affectedRows != null">{{ $t('sqlExecution.affectedRows', { count: result.affectedRows }) }}</span>
                  <p v-if="result.message" class="sql-execution-units__error">{{ result.message }}</p>
                </div>
              </td>
              <td class="sql-execution-units__time-cell">{{ rowTime(row, 'startedAt') }}</td>
              <td class="sql-execution-units__time-cell">{{ rowTime(row, 'finishedAt') }}</td>
            </tr>
            <tr v-if="!displayRows(section).length">
              <td colspan="4" class="sql-execution-units__muted">{{ $t(section.empty) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <!-- 父页面把修订入口挂在“执行异常”表正下方；slot 内容在父作用域编译，样式仍归父页面 -->
      <p v-if="isEditableSection(section) && !draftRows.length" class="sql-execution-units__warning" role="status">
        {{ $t('sqlExecution.removeAllHint') }}
      </p>
      <slot v-if="section.key === 'failed'" name="failedActions" />
    </section>
    <CCModal v-model="resultModalVisible" :title="$t('sqlExecution.resultTitle')" :footer-hide="true" :width="900">
      <p v-if="activeResult?.rowsTruncated" class="sql-execution-units__warning" role="status">
        {{ $t('sqlExecution.resultTruncated', { count: activeResult.rows?.length || 0 }) }}
      </p>
      <p v-if="!activeResult?.rows?.length" class="sql-execution-units__muted">{{ $t('sqlExecution.resultEmpty') }}</p>
      <div v-else class="sql-execution-units__table-scroll sql-execution-units__result-scroll">
        <table class="sql-execution-units__table sql-execution-units__result-table">
          <thead>
            <tr>
              <th v-for="(column, columnIndex) in activeResult.columns" :key="columnIndex">{{ column }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(row, rowIndex) in activeResult.rows" :key="rowIndex">
              <td v-for="(cell, cellIndex) in row" :key="cellIndex">{{ cell }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <template #footer>
        <Button type="primary" @click="resultModalVisible = false">{{ $t('que-ren') }}</Button>
      </template>
    </CCModal>
  </section>
</template>

<script>
import ReadOnlyEditor from '@/components/editor/ReadOnlyEditor.vue';
import CCModal from '@/components/ui/CCModal.vue';
import { SQL_EDITOR_TYPOGRAPHY } from '@/components/editor/sqlEditorTypography';

const LOCKED_STATUSES = ['SUCCESS', 'SKIPPED_VERIFIED'];
const WARNING_STATUSES = ['FAILED', 'UNKNOWN', 'ROLLED_BACK', 'USER_ROLLED_BACK'];
const KNOWN_STATUSES = [
  'PENDING',
  'RUNNING',
  'WAIT_COMMIT',
  'SUCCESS',
  'FAILED',
  'UNKNOWN',
  'ROLLED_BACK',
  'USER_ROLLED_BACK',
  'SKIPPED_VERIFIED',
  'READY',
  'WAIT_EXEC',
  'FINISHED'
];

export default {
  name: 'SqlExecutionUnits',
  components: { ReadOnlyEditor, CCModal },
  props: {
    execution: { type: Object, default: null },
    production: { type: Boolean, default: false },
    editable: { type: Boolean, default: false },
    // 核实入口与修订入口互相独立：核实可能发生在执行异常（EXEC_FAIL）而修订只在 REVISION
    verifyEnabled: { type: Boolean, default: false },
    draftRows: { type: Array, default: () => [] },
    dsType: { type: String, default: 'MySQL' },
    // 修订弹窗只展示可改的分区：只读内容在同一弹窗里重复出现没有意义
    revisableOnly: { type: Boolean, default: false },
    // 只读工单视图把失败/未知单位单独成区（与发布单一致）；可编辑的修订视图不分，
    // 失败单位必须留在待编辑区才能被退回修改
    separateFailed: { type: Boolean, default: false }
  },
  emits: ['update:draftRows', 'verify'],
  data() {
    return {
      expanded: { applied: true, failed: true, pending: true },
      nextDraftKey: 0,
      resultModalVisible: false,
      activeResult: null
    };
  },
  computed: {
    unitRows() {
      return this.execution?.units || [];
    },
    executionSections() {
      if (this.production) {
        const sections = [
          {
            key: 'applied',
            title: 'publicRelease.appliedTitle',
            empty: 'sqlExecution.appliedEmpty',
            rows: this.unitRows.filter((row) => this.isLocked(row.status))
          },
          {
            key: 'failed',
            title: 'publicRelease.failedTitle',
            empty: 'publicRelease.failedEmpty',
            rows: this.unitRows.filter((row) => WARNING_STATUSES.includes(row.status))
          },
          {
            key: 'pending',
            title: 'publicRelease.pendingTitle',
            empty: 'sqlExecution.pendingEmpty',
            rows: this.unitRows.filter((row) => !this.isLocked(row.status) && !WARNING_STATUSES.includes(row.status))
          }
        ];
        if (this.revisableOnly) {
          return sections.filter((section) => section.key === 'failed');
        }
        return sections;
      }
      const applied = {
        key: 'applied',
        title: 'sqlExecution.appliedTitle',
        empty: 'sqlExecution.appliedEmpty',
        rows: this.unitRows.filter((row) => this.isLocked(row.status))
      };
      const warningRows = this.unitRows.filter((row) => WARNING_STATUSES.includes(row.status));
      if (this.separateFailed && !this.editable && warningRows.length) {
        return [
          applied,
          {
            key: 'failed',
            title: 'sqlExecution.failedTitle',
            empty: 'sqlExecution.failedEmpty',
            rows: warningRows
          },
          {
            key: 'pending',
            title: 'sqlExecution.pendingTitle',
            empty: 'sqlExecution.pendingEmpty',
            rows: this.unitRows.filter((row) => !this.isLocked(row.status) && !WARNING_STATUSES.includes(row.status))
          }
        ];
      }
      return [
        applied,
        {
          key: 'pending',
          title: 'sqlExecution.pendingTitle',
          empty: 'sqlExecution.pendingEmpty',
          rows: this.unitRows.filter((row) => !this.isLocked(row.status))
        }
      ];
    },
    hasWarning() {
      return this.unitRows.some((row) => WARNING_STATUSES.includes(row.status));
    },
    hasUnknown() {
      return this.unitRows.some((row) => row.status === 'UNKNOWN');
    },
    sqlStyle() {
      const { fontFamily, fontSize, fontWeight, lineHeight, letterSpacing } = SQL_EDITOR_TYPOGRAPHY;
      return { fontFamily, fontSize: `${fontSize}px`, fontWeight, lineHeight: `${lineHeight}px`, letterSpacing };
    }
  },
  methods: {
    unitSql(row) {
      return row.unit.statements
        .map((statement) => (statement.sql.trim().endsWith(';') ? statement.sql.trim() : statement.sql.trim() + '\n;'))
        .join('\n');
    },
    isEditableSection(section) {
      return this.editable && section.key === (this.production ? 'failed' : 'pending');
    },
    canVerify(row) {
      const status = row?.source?.status;
      if (status !== 'FAILED' && status !== 'UNKNOWN') return false;
      return this.verifyEnabled && this.execution?.verificationAllowed === true;
    },
    displayRows(section) {
      if (this.isEditableSection(section)) {
        return this.draftRows.map((draft) => ({ ...draft, source: this.unitRows.find((row) => row.unit.unitId === draft.unitId) }));
      }
      return section.rows.map((row) => ({ key: row.unit.unitId, sql: this.unitSql(row), source: row }));
    },
    updateDraft(index, sql) {
      const rows = this.draftRows.map((row) => ({ ...row }));
      rows[index].sql = sql;
      this.$emit('update:draftRows', rows);
    },
    addDraft(index) {
      if (this.production) return;
      const rows = this.draftRows.map((row) => ({ ...row }));
      rows.splice(index + 1, 0, { key: `added-${++this.nextDraftKey}`, sql: '' });
      this.$emit('update:draftRows', rows);
    },
    removeDraft(index) {
      const rows = this.draftRows.map((row) => ({ ...row }));
      rows.splice(index, 1);
      this.$emit('update:draftRows', rows);
    },
    rowTime(row, field) {
      const result = row.source?.result;
      return this.formatTime(result?.[`${field}Micros`] || result?.[field]);
    },
    isLocked(status) {
      return LOCKED_STATUSES.includes(status);
    },
    formatTime(value) {
      if (!value) return '—';
      if (typeof value !== 'number') return value;
      const micros = value > 100000000000000;
      const milliseconds = micros ? Math.floor(value / 1000) : value;
      const date = new Date(milliseconds);
      const pad = (part, length = 2) => String(part).padStart(length, '0');
      const fraction = micros ? pad(value % 1000000, 6) : pad(date.getMilliseconds(), 3);
      return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}.${fraction}`;
    },
    statusText(status = 'PENDING') {
      if (KNOWN_STATUSES.includes(status)) return this.$t(`sqlExecution.status.${status}`);
      return status;
    },
    routeText(route) {
      if (route?.type === 'GHOST') return this.$t('sqlExecution.routeGhost', { rows: route.rows ?? '-' });
      if (route?.type === 'DML_BATCH') return this.$t('sqlExecution.routeDmlBatch', { rows: route.rows ?? '-' });
      return '';
    },
    routePercent(row) {
      const progress = row.source?.routeProgress;
      if (!progress || progress.percent == null) return null;
      return Math.max(0, Math.min(100, progress.percent));
    },
    routeBarStatus(row) {
      const status = row.source?.routeProgress?.status;
      if (status === 'FAILURE' || status === 'CANCEL' || status === 'CANCELING') return 'wrong';
      if (status === 'COMPLETE') return 'success';
      if (status === 'RUNNING' || status === 'PAUSE' || status === 'PAUSING') return 'active';
      return 'normal';
    },
    statusClass(status) {
      if (WARNING_STATUSES.includes(status)) return 'sql-execution-units__error';
      if (LOCKED_STATUSES.includes(status)) return 'sql-execution-units__success';
      return '';
    },
    statementResult(row, statement) {
      return row.result?.statements?.find((result) => result.statementOrder === statement.statementOrder) || { status: 'PENDING' };
    },
    openResult(statementResult) {
      this.activeResult = statementResult;
      this.resultModalVisible = true;
    }
  }
};
</script>

<style lang="less" scoped>
.sql-execution-units {
  display: flex;
  flex-direction: column;
  gap: 24px;
  min-width: 0;
  color: var(--text-primary);
  font-size: 14px;
  p {
    margin: 0;
  }
  &__heading {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px 16px;
  }
  &__section {
    display: flex;
    flex-direction: column;
    gap: 16px;
    min-width: 0;
  }
  &__toggle {
    display: inline-flex;
    align-items: center;
    gap: 8px;
    padding: 0;
    border: 0;
    background: transparent;
    color: inherit;
    font: inherit;
    font-weight: 500;
    cursor: pointer;
  }
  &__table-scroll {
    overflow-x: auto;
  }
  &__table {
    width: 100%;
    min-width: 1000px;
    border-collapse: collapse;
    table-layout: fixed;
    th,
    td {
      padding: 16px;
      border: 1px solid var(--border-color, #ddd);
      text-align: left;
      vertical-align: top;
      overflow-wrap: anywhere;
    }
    th {
      font-weight: 500;
      background: var(--bg-secondary);
    }
    th:first-child {
      width: 46%;
    }
    th:nth-child(2) {
      width: 22%;
    }
    th:nth-child(3),
    th:nth-child(4) {
      width: 16%;
    }
  }
  &__unit-label {
    margin-bottom: 8px;
    font-weight: 500;
  }
  &__muted {
    color: var(--text-secondary);
    font-size: 13px;
  }
  &__warning {
    padding: 16px;
    background: var(--bg-secondary);
    line-height: 1.6;
  }
  &__sql {
    margin: 0;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
    word-break: break-word;
  }
  &__statement-result {
    display: flex;
    flex-direction: column;
    gap: 4px;
    margin-top: 8px;
  }
  &__error {
    color: var(--error-color);
    white-space: pre-wrap;
    overflow-wrap: anywhere;
  }
  &__success {
    color: var(--success-color);
  }
  &__route {
    margin-left: 8px;
    padding: 0 6px;
    border: 1px solid var(--primary-color);
    border-radius: 2px;
    color: var(--primary-color);
    font-size: 12px;
  }
  &__route-progress {
    margin-top: 8px;
    max-width: 100%;
  }
  &__time-cell {
    font-variant-numeric: tabular-nums;
  }
  &__result-link {
    margin-left: 8px;
    padding: 0;
  }
  &__result-scroll {
    max-height: 60vh;
    overflow: auto;
  }
  &__result-table {
    min-width: 0;
    table-layout: auto;
    th,
    td {
      padding: 8px 16px;
      white-space: nowrap;
      font-variant-numeric: tabular-nums;
    }
    th:first-child,
    th:nth-child(2),
    th:nth-child(3),
    th:nth-child(4) {
      width: auto;
    }
  }
}
</style>
