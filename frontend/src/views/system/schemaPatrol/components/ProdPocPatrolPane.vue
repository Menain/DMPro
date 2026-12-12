<template>
  <div class="schema-patrol-page prod-poc-patrol">
    <div class="table-list-layout">
      <div class="table-list">
        <div class="content">
          <div class="option border-radius-card">
            <div class="left">
              <Button v-if="isAdmin" :loading="runLoading" type="primary" @click="handleRunNow">
                {{ $t('xun-jian-qi-dong') }}
              </Button>
            </div>
            <div class="right">
              <Button :loading="loading" @click="loadRuns(true)">
                {{ $t('shua-xin') }}
              </Button>
            </div>
          </div>

          <div class="table-container">
            <Table :columns="runColumns" :data="runs" size="small" :loading="loading" border stripe>
              <template #triggerType="{ row }">
                <Tag :color="row.triggerType === 'AUTO' ? 'blue' : 'green'" size="small">
                  {{ row.triggerType === 'AUTO' ? $t('xun-jian-chu-fa-auto') : $t('xun-jian-chu-fa-manual') }}
                </Tag>
              </template>
              <template #status="{ row }">
                <Tag :color="statusColor(row.status)" size="small">
                  {{ statusLabel(row.status) }}
                </Tag>
              </template>
              <template #bindings="{ row }">{{ row.bindingsDone }} / {{ row.bindingsTotal }}</template>
              <template #action="{ row }">
                <Button type="primary" size="small" ghost @click="handleViewDetail(row)">
                  {{ $t('xun-jian-xiang-qing') }}
                </Button>
                <Button
                  v-if="isAdmin && row.status === 'RUNNING'"
                  type="error"
                  size="small"
                  ghost
                  :loading="stopLoadingId === row.id"
                  class="stop-btn"
                  @click="handleStop(row)"
                >
                  {{ $t('xun-jian-ting-zhi') }}
                </Button>
              </template>
            </Table>
            <div v-if="!runs.length && !loading" class="empty-tip">
              {{ $t('xun-jian-kong-lie-biao') }}
            </div>
            <div v-if="total > pageSize" class="page-bar">
              <Page :total="total" :page-size="pageSize" :current="currentPage" @on-change="handlePageChange" size="small" />
            </div>
          </div>
        </div>
      </div>
    </div>

    <Modal v-model="detailVisible" :title="$t('xun-jian-xiang-qing')" :width="1100" footer-hide>
      <div v-if="detailRun" class="detail-header">
        <span>{{ $t('xun-jian-shi-jian') }}: {{ formatTime(detailRun.gmtCreate) }}</span>
        <span>{{ $t('xun-jian-chu-fa') }}: {{ detailRun.triggerType === 'AUTO' ? $t('xun-jian-chu-fa-auto') : $t('xun-jian-chu-fa-manual') }}</span>
        <span>{{ $t('xun-jian-zhuang-tai') }}: {{ statusLabel(detailRun.status) }}</span>
        <span>{{ $t('xun-jian-wei-jie-shi') }}: {{ detailRun.unexplainedCount }}</span>
        <div class="detail-header__actions">
          <Button size="small" :loading="alignLoading" :disabled="!detailTotal" @click="handleBuildAlignSql">
            {{ $t('xun-jian-sheng-cheng-dui-qi') }}
          </Button>
          <Button size="small" :loading="exportLoading" :disabled="!detailTotal" @click="handleExportDetail">
            {{ $t('xun-jian-dao-chu') }}
          </Button>
        </div>
      </div>
      <Alert v-if="detailRun && detailRun.error" type="warning" class="detail-incomplete">
        <span class="detail-incomplete-title">{{ $t('xun-jian-wei-wan-cheng-yuan-yin') }}</span>
        <pre class="detail-incomplete-text">{{ detailRun.error }}</pre>
      </Alert>
      <div v-if="detailBindings.length > 1" class="detail-filter">
        <span class="detail-filter__label">{{ $t('xun-jian-ku-ying-she') }}</span>
        <Select
          :value="detailBindingId"
          :placeholder="$t('xun-jian-quan-bu-ku-ying-she')"
          class="detail-filter__select"
          size="small"
          clearable
          @on-change="handleDetailBindingChange"
        >
          <Option v-for="b in detailBindings" :key="b.id" :value="b.id">{{ bindingOptionLabel(b) }}</Option>
        </Select>
      </div>
      <Table
        v-if="detailItems.length"
        :columns="itemColumns"
        :data="detailItems"
        size="small"
        border
        stripe
        :max-height="480"
        :loading="detailLoading"
      >
        <template #dbPair="{ row }">
          <Tooltip :content="'Binding ' + row.bindingId" transfer>
            <span>{{ pairLabel(row) }}</span>
          </Tooltip>
        </template>
        <template #diffClass="{ row }">
          <Tooltip :content="diffTip(row.diffClass)" max-width="320" transfer>
            <Tag :color="diffColor(row.diffClass)" size="small">
              {{ diffLabel(row.diffClass) }}
            </Tag>
          </Tooltip>
        </template>
        <template #explainClass="{ row }">
          <Tooltip :content="explainTip(row.explainClass)" max-width="320" transfer>
            <Tag :color="explainColor(row.explainClass)" size="small">
              {{ explainLabel(row.explainClass) }}
            </Tag>
          </Tooltip>
        </template>
        <template #itemAction="{ row }">
          <Button type="text" size="small" @click="handleViewDiff(row)">{{ $t('poc-patrol-detail') }}</Button>
        </template>
      </Table>
      <div v-else class="empty-tip">
        {{ detailLoading ? $t('zheng-zai-jia-zai') : $t('xun-jian-kong-lie-biao') }}
      </div>
      <div v-if="detailTotal > detailPageSize" class="detail-page-bar">
        <Page
          :total="detailTotal"
          :page-size="detailPageSize"
          :current="detailPage"
          @on-change="handleDetailPageChange"
          @on-page-size-change="handleDetailPageSizeChange"
          show-sizer
          :page-size-opts="[50, 100, 200]"
          show-total
          size="small"
        />
      </div>
    </Modal>

    <Modal v-model="alignVisible" :title="$t('xun-jian-dui-qi-sql')" :width="960" footer-hide>
      <div class="align-header">
        <span>{{ $t('xun-jian-dui-qi-fan-wei') }}: {{ alignScopeLabel }}</span>
        <span>{{ $t('xun-jian-dui-qi-tiao-shu') }}: {{ detailTotal }}</span>
        <div class="align-header__actions">
          <Button size="small" :disabled="!alignSql" @click="handleCopyAlignSql">
            {{ $t('xun-jian-dui-qi-fu-zhi') }}
          </Button>
          <Button size="small" :disabled="!alignSql" @click="handleDownloadAlignSql">
            {{ $t('xun-jian-dui-qi-xia-zai') }}
          </Button>
        </div>
      </div>
      <pre v-if="alignSql" class="align-sql">{{ alignSql }}</pre>
      <div v-else class="empty-tip">{{ $t('xun-jian-dui-qi-kong') }}</div>
    </Modal>

    <Modal v-model="diffVisible" :title="$t('poc-patrol-detail')" :width="960" footer-hide>
      <div v-if="diffItem" class="diff-body">
        <div class="diff-section">
          <div class="diff-title">{{ $t('poc-patrol-detail') }}</div>
          <pre class="diff-json">{{ formatJson(diffItem.detailJson) }}</pre>
        </div>
        <div class="diff-section">
          <div class="diff-title">{{ $t('poc-patrol-align') }}</div>
          <pre v-if="diffItem.alignSql" class="diff-sql">{{ diffItem.alignSql }}</pre>
          <div v-else class="empty-tip">{{ $t('poc-empty') }}</div>
        </div>
      </div>
    </Modal>
  </div>
</template>

<script>
import { handleCopy } from '@/utils/clipboard';

const DIFF_LABELS = {
  ONLY_PROD: 'xun-jian-diff-only-prod',
  ONLY_POC: 'poc-diff-only-poc',
  MISMATCH: 'xun-jian-diff-mismatch'
};

const DIFF_TIPS = {
  ONLY_PROD: 'xun-jian-diff-only-prod-tip',
  ONLY_POC: 'poc-diff-only-poc-tip',
  MISMATCH: 'xun-jian-diff-mismatch-tip'
};

const EXPLAIN_LABELS = {
  PENDING_SYNC: 'xun-jian-jie-shi-pending',
  UNEXPLAINED: 'xun-jian-jie-shi-unexplained'
};

const EXPLAIN_TIPS = {
  PENDING_SYNC: 'xun-jian-jie-shi-pending-tip',
  UNEXPLAINED: 'xun-jian-jie-shi-unexplained-tip'
};

export default {
  name: 'ProdPocPatrolPane',
  data() {
    return {
      runs: [],
      loading: false,
      runLoading: false,
      stopLoadingId: null,
      currentPage: 1,
      pageSize: 20,
      total: 0,
      detailVisible: false,
      detailRun: null,
      detailItems: [],
      detailLoading: false,
      detailPage: 1,
      detailPageSize: 50,
      detailTotal: 0,
      detailBindings: [],
      detailBindingId: null,
      exportLoading: false,
      alignVisible: false,
      alignLoading: false,
      alignSql: '',
      diffVisible: false,
      diffItem: null
    };
  },
  computed: {
    isAdmin() {
      const user = this.$store.state.userInfo || {};
      return user.accountType === 'PRIMARY_ACCOUNT' || user.isMaintainer === true;
    },
    alignScopeLabel() {
      if (!this.detailBindingId) {
        return this.$t('xun-jian-dui-qi-quan-bu');
      }
      const binding = this.detailBindings.find((b) => b.id === this.detailBindingId);
      return binding ? this.bindingOptionLabel(binding) : '';
    },
    runColumns() {
      return [
        { title: this.$t('xun-jian-shi-jian'), key: 'gmtCreate', minWidth: 160, render: (h, p) => h('span', this.formatTime(p.row.gmtCreate)) },
        { title: this.$t('xun-jian-chu-fa'), slot: 'triggerType', width: 100 },
        { title: this.$t('xun-jian-zhuang-tai'), slot: 'status', width: 100 },
        { title: this.$t('xun-jian-dui-shu'), slot: 'bindings', width: 100 },
        { title: this.$t('xun-jian-wei-jie-shi'), key: 'unexplainedCount', width: 100 },
        { title: this.$t('xun-jian-xiang-qing'), slot: 'action', width: 170 }
      ];
    },
    itemColumns() {
      return [
        { title: this.$t('xun-jian-ku-ying-she'), slot: 'dbPair', minWidth: 200 },
        { title: this.$t('xun-jian-biao-ming'), key: 'tableName', minWidth: 160 },
        { title: this.$t('xun-jian-diff-lei-xing'), slot: 'diffClass', width: 150 },
        { title: this.$t('xun-jian-jie-shi-lei-xing'), slot: 'explainClass', width: 150 },
        { title: this.$t('xun-jian-jie-shi-yin-yong'), key: 'explainRef', width: 140 },
        { title: this.$t('poc-action'), slot: 'itemAction', width: 90, align: 'center' }
      ];
    }
  },
  mounted() {
    this.loadRuns();
  },
  methods: {
    async loadRuns(notify) {
      this.loading = true;
      try {
        const [runsRes, countRes] = await Promise.all([
          this.$services.pocSyncPatrolRuns({ data: { page: this.currentPage, limit: this.pageSize } }),
          this.$services.pocSyncPatrolRunsCount({ data: {} })
        ]);
        this.runs = runsRes.data || [];
        this.total = countRes.data || this.runs.length;
        if (notify === true) {
          this.$Message.success(this.$t('xun-jian-shua-xin-cheng-gong'));
        }
      } catch (e) {
        this.$Message.error(e.message || this.$t('poc-load-failed'));
      } finally {
        this.loading = false;
      }
    },
    handlePageChange(page) {
      this.currentPage = page;
      this.loadRuns();
    },
    async handleRunNow() {
      this.runLoading = true;
      try {
        const res = await this.$services.pocSyncPatrolRunNow({ data: {} });
        if (res.data === -1) {
          this.$Message.info(this.$t('poc-patrol-running-hint'));
        } else {
          this.$Message.success(this.$t('poc-patrol-started'));
        }
        setTimeout(() => this.loadRuns(), 1200);
      } catch (e) {
        this.$Message.error(e.message || this.$t('poc-load-failed'));
      } finally {
        this.runLoading = false;
      }
    },
    async handleStop(row) {
      this.stopLoadingId = row.id;
      try {
        const res = await this.$services.pocSyncPatrolStop({ data: { runId: row.id } });
        if (res.data === 'STOPPING') {
          this.$Message.info(this.$t('xun-jian-ting-zhi-zhi-ling'));
        } else if (res.data === 'STOPPED') {
          this.$Message.success(this.$t('xun-jian-ting-zhi-cheng-gong'));
        } else {
          this.$Message.warning(this.$t('xun-jian-ren-wu-wei-yun-xing'));
        }
        this.loadRuns();
      } catch (e) {
        this.$Message.error(e.message || this.$t('poc-load-failed'));
      } finally {
        this.stopLoadingId = null;
      }
    },
    async handleViewDetail(row) {
      this.detailVisible = true;
      this.detailRun = row;
      this.detailPage = 1;
      this.detailBindingId = null;
      this.detailBindings = [];
      await this.loadDetailBindings();
      await this.loadDetailItems();
    },
    async loadDetailBindings() {
      const runId = this.detailRun ? this.detailRun.id : null;
      if (!runId) {
        return;
      }
      try {
        const res = await this.$services.pocSyncPatrolBindings({ data: { runId } });
        if (this.detailRun && this.detailRun.id === runId) {
          this.detailBindings = res.data || [];
        }
      } catch (e) {
        // binding filter is optional; the unfiltered list still works
      }
    },
    async loadDetailItems() {
      const runId = this.detailRun ? this.detailRun.id : null;
      if (!runId) {
        return;
      }
      this.detailLoading = true;
      try {
        const [itemsRes, countRes] = await Promise.all([
          this.$services.pocSyncPatrolItems({
            data: { runId, page: this.detailPage, limit: this.detailPageSize, bindingId: this.detailBindingId }
          }),
          this.$services.pocSyncPatrolItemsCount({ data: { runId, bindingId: this.detailBindingId } })
        ]);
        if (this.detailRun && this.detailRun.id === runId) {
          this.detailItems = itemsRes.data || [];
          this.detailTotal = countRes.data || 0;
        }
      } catch (e) {
        this.$Message.error(e.message || this.$t('poc-load-failed'));
      } finally {
        this.detailLoading = false;
      }
    },
    handleDetailBindingChange(bindingId) {
      // clearable 清空时组件回传 ''，后端 Long 会绑定失败，这里统一归一成 null（= 全部库映射）。
      this.detailBindingId = bindingId === '' || bindingId === undefined ? null : bindingId;
      this.detailPage = 1;
      this.loadDetailItems();
    },
    handleDetailPageChange(page) {
      this.detailPage = page;
      this.loadDetailItems();
    },
    handleDetailPageSizeChange(size) {
      this.detailPageSize = size;
      this.detailPage = 1;
      this.loadDetailItems();
    },
    handleViewDiff(row) {
      this.diffItem = row;
      this.diffVisible = true;
    },
    async fetchAllDetailItems() {
      const runId = this.detailRun ? this.detailRun.id : null;
      if (!runId) {
        return [];
      }
      // 详情已分页，导出仍要覆盖整轮巡检结果：按页拉取直到取满 total。
      const pageSize = 200;
      const all = [];
      let page = 1;
      let total = Infinity;
      while (all.length < total) {
        // 导出跟随当前库映射筛选，避免"看到的是一对库、导出的却是全部"。
        const res = await this.$services.pocSyncPatrolItems({
          data: { runId, page, limit: pageSize, bindingId: this.detailBindingId }
        });
        const items = res.data || [];
        total = this.detailTotal || 0;
        if (!items.length) {
          break;
        }
        all.push(...items);
        page += 1;
      }
      return all;
    },
    async handleExportDetail() {
      let items;
      try {
        this.exportLoading = true;
        items = await this.fetchAllDetailItems();
      } catch (e) {
        this.$Message.error(e.message || this.$t('poc-load-failed'));
        return;
      } finally {
        this.exportLoading = false;
      }
      const header = [
        this.$t('xun-jian-ku-ying-she'),
        this.$t('xun-jian-biao-ming'),
        this.$t('xun-jian-diff-lei-xing'),
        this.$t('xun-jian-jie-shi-lei-xing'),
        this.$t('xun-jian-jie-shi-yin-yong'),
        this.$t('xun-jian-ming-xi')
      ];
      const rows = items.map((it) => [
        this.pairLabel(it),
        it.tableName || '',
        this.diffLabel(it.diffClass),
        this.explainLabel(it.explainClass),
        it.explainRef || '',
        it.detailJson || ''
      ]);
      const escapeCell = (v) => '"' + String(v).replace(/"/g, '""') + '"';
      const csv = [header, ...rows].map((r) => r.map(escapeCell).join(',')).join('\r\n');
      // BOM so Excel detects UTF-8 (Chinese labels)
      const blob = new Blob(['﻿' + csv], { type: 'text/csv;charset=utf-8' });
      const runId = this.detailRun ? this.detailRun.id : 'unknown';
      const ts = new Date().toISOString().slice(0, 19).replace(/[-:T]/g, '');
      const link = document.createElement('a');
      link.href = window.URL.createObjectURL(blob);
      link.download = `poc-patrol-run-${runId}-${ts}.csv`;
      document.body.appendChild(link);
      link.click();
      document.body.removeChild(link);
      window.URL.revokeObjectURL(link.href);
    },
    async handleBuildAlignSql() {
      const runId = this.detailRun ? this.detailRun.id : null;
      if (!runId) {
        return;
      }
      this.alignLoading = true;
      try {
        const res = await this.$services.pocSyncPatrolAlignSql({
          data: { runId, bindingId: this.detailBindingId }
        });
        this.alignSql = res.data || '';
        this.alignVisible = true;
      } catch (e) {
        this.$Message.error(e.message || this.$t('poc-load-failed'));
      } finally {
        this.alignLoading = false;
      }
    },
    handleCopyAlignSql() {
      handleCopy(this.alignSql);
      this.$Message.success(this.$t('xun-jian-dui-qi-fu-zhi-cheng-gong'));
    },
    handleDownloadAlignSql() {
      const blob = new Blob([this.alignSql], { type: 'text/plain;charset=utf-8' });
      const runId = this.detailRun ? this.detailRun.id : 'unknown';
      const ts = new Date().toISOString().slice(0, 19).replace(/[-:T]/g, '');
      const link = document.createElement('a');
      link.href = window.URL.createObjectURL(blob);
      link.download = `poc-align-run-${runId}-${ts}.sql`;
      document.body.appendChild(link);
      link.click();
      document.body.removeChild(link);
      window.URL.revokeObjectURL(link.href);
    },
    pairLabel(row) {
      return `${row.prodDbName} ↔ ${row.targetDbName}`;
    },
    bindingOptionLabel(binding) {
      return `${binding.sourceDbName} ↔ ${binding.targetDbName}`;
    },
    statusColor(status) {
      const map = { RUNNING: 'processing', DONE: 'success', PARTIAL: 'warning', FAILED: 'error', CANCELLED: 'default' };
      return map[status] || 'default';
    },
    statusLabel(status) {
      const map = {
        RUNNING: 'xun-jian-zhuang-tai-running',
        DONE: 'xun-jian-zhuang-tai-done',
        PARTIAL: 'xun-jian-zhuang-tai-partial',
        FAILED: 'xun-jian-zhuang-tai-failed',
        CANCELLED: 'xun-jian-zhuang-tai-cancelled'
      };
      return this.$t(map[status] || 'xun-jian-zhuang-tai-running');
    },
    diffColor(diffClass) {
      const map = { ONLY_PROD: 'red', ONLY_POC: 'blue', MISMATCH: 'orange' };
      return map[diffClass] || 'default';
    },
    diffLabel(diffClass) {
      return this.$t(DIFF_LABELS[diffClass] || diffClass);
    },
    diffTip(diffClass) {
      return DIFF_TIPS[diffClass] ? this.$t(DIFF_TIPS[diffClass]) : '';
    },
    explainColor(explainClass) {
      const map = { PENDING_SYNC: 'blue', UNEXPLAINED: 'error' };
      return map[explainClass] || 'default';
    },
    explainLabel(explainClass) {
      return this.$t(EXPLAIN_LABELS[explainClass] || explainClass);
    },
    explainTip(explainClass) {
      return EXPLAIN_TIPS[explainClass] ? this.$t(EXPLAIN_TIPS[explainClass]) : '';
    },
    formatTime(t) {
      return t ? new Date(t).toLocaleString() : '';
    },
    formatJson(json) {
      if (!json) {
        return '';
      }
      try {
        return JSON.stringify(JSON.parse(json), null, 2);
      } catch (e) {
        return json;
      }
    }
  }
};
</script>

<style lang="less" scoped>
.schema-patrol-page {
  .table-list-layout {
    .table-list {
      .content {
        .option {
          display: flex;
          justify-content: space-between;
          align-items: center;
          padding: 12px 16px;
          margin-bottom: 8px;
          background: #fff;
          border: 1px solid #eee;
          border-radius: 8px;
        }
        .table-container {
          background: #fff;
          border: 1px solid #eee;
          border-radius: 8px;
          padding: 8px;
        }
      }
    }
  }
  .page-bar {
    text-align: right;
    padding: 8px 0;
  }
}

// Modal content is teleported to <body> — keep these rules TOP-LEVEL.
.empty-tip {
  text-align: center;
  padding: 24px;
  color: #999;
}

.detail-page-bar {
  display: flex;
  justify-content: flex-end;
  padding: 12px 0 0;
}

.detail-header {
  display: flex;
  align-items: center;
  gap: 24px;
  margin-bottom: 12px;
  padding: 8px 0;
  border-bottom: 1px solid #eee;
  span {
    font-size: 13px;
    color: #555;
  }
  .detail-header__actions {
    margin-left: auto;
    display: flex;
    gap: 8px;
  }
}

.detail-filter {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
  .detail-filter__label {
    font-size: 13px;
    color: #555;
  }
  .detail-filter__select {
    width: 320px;
  }
}

.diff-body {
  display: flex;
  flex-direction: column;
  gap: 24px;
}

.diff-title {
  margin-bottom: 8px;
  font-size: 14px;
  font-weight: 500;
}

.diff-json,
.diff-sql {
  max-height: 360px;
  margin: 0;
  padding: 12px 16px;
  overflow: auto;
  background: var(--bg-secondary);
  border-radius: 6px;
  font-family: Menlo, Monaco, 'Courier New', monospace;
  font-size: 13px;
  line-height: 20px;
  white-space: pre-wrap;
  word-break: break-all;
}

.detail-incomplete {
  margin-bottom: 12px;
  .detail-incomplete-title {
    font-weight: 500;
  }
  .detail-incomplete-text {
    margin: 4px 0 0;
    font-size: 12px;
    white-space: pre-wrap;
    word-break: break-all;
    max-height: 140px;
    overflow: auto;
  }
}

.align-header {
  display: flex;
  align-items: center;
  gap: 24px;
  margin-bottom: 12px;
  span {
    font-size: 13px;
    color: #555;
  }
  .align-header__actions {
    margin-left: auto;
    display: flex;
    gap: 8px;
  }
}

.align-sql {
  background: #f5f5f5;
  padding: 12px;
  border-radius: 4px;
  font-family: Menlo, Monaco, 'Courier New', monospace;
  font-size: 12px;
  line-height: 1.6;
  max-height: 520px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-all;
  margin: 0;
}

:deep(.ivu-table-overflowY) {
  overflow-y: scroll !important;
  &::-webkit-scrollbar {
    width: 12px;
  }
  &::-webkit-scrollbar-track {
    background: #f3f5f7;
    border-radius: 6px;
  }
  &::-webkit-scrollbar-thumb {
    background: #c2c7d0;
    border-radius: 6px;
    border: 2px solid #f3f5f7;
    &:hover {
      background: #a8aeb8;
    }
  }
}

.stop-btn {
  margin-left: 8px;
}
</style>
