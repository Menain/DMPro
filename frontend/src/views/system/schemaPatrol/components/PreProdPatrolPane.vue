<template>
  <div class="schema-patrol-page">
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
              <template #pairs="{ row }">{{ row.pairsDone }} / {{ row.pairsTotal }}</template>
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
      <div v-if="detailPairs.length > 1" class="detail-filter">
        <span class="detail-filter__label">{{ $t('xun-jian-ku-ying-she') }}</span>
        <Select
          :value="detailPairId"
          :placeholder="$t('xun-jian-quan-bu-ku-ying-she')"
          class="detail-filter__select"
          size="small"
          clearable
          @on-change="handleDetailPairChange"
        >
          <Option v-for="p in detailPairs" :key="p.pairId" :value="p.pairId">{{ pairOptionLabel(p) }}</Option>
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
          <Tooltip :content="'Pair ' + row.pairId" transfer>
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
      <div v-if="alignResult" class="align-header">
        <span>{{ $t('xun-jian-dui-qi-fan-wei') }}: {{ alignScopeLabel }}</span>
        <span>{{ $t('xun-jian-dui-qi-biao-shu') }}: {{ alignResult.tableCount }}</span>
        <div class="align-header__actions">
          <Button size="small" :disabled="!alignResult.sql" @click="handleCopyAlignSql">
            {{ $t('xun-jian-dui-qi-fu-zhi') }}
          </Button>
          <Button size="small" :disabled="!alignResult.sql" @click="handleDownloadAlignSql">
            {{ $t('xun-jian-dui-qi-xia-zai') }}
          </Button>
        </div>
      </div>
      <Alert v-if="alignResult && alignResult.unsupportedCount" type="warning" class="align-unsupported">
        {{ $t('xun-jian-dui-qi-bu-zhi-chi', [alignResult.unsupportedCount]) }}
        <span class="align-unsupported__list">{{ alignResult.unsupportedTables.join(', ') }}</span>
      </Alert>
      <pre v-if="alignResult && alignResult.sql" class="align-sql">{{ alignResult.sql }}</pre>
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

export default {
  name: 'PreProdPatrolPane',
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
      detailPairs: [],
      detailPairId: null,
      exportLoading: false,
      alignVisible: false,
      alignLoading: false,
      alignResult: null,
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
      if (!this.detailPairId) {
        return this.$t('xun-jian-dui-qi-quan-bu');
      }
      const pair = this.detailPairs.find((p) => p.pairId === this.detailPairId);
      if (!pair) {
        return '';
      }
      return this.pairOptionLabel(pair);
    },
    runColumns() {
      return [
        {
          title: this.$t('xun-jian-shi-jian'),
          key: 'gmtCreate',
          minWidth: 160,
          render: (h, params) => h('span', this.formatTime(params.row.gmtCreate))
        },
        { title: this.$t('xun-jian-chu-fa'), slot: 'triggerType', width: 100 },
        { title: this.$t('xun-jian-zhuang-tai'), slot: 'status', width: 100 },
        { title: this.$t('xun-jian-dui-shu'), slot: 'pairs', width: 100 },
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
        const res = await this.$services.schemaPatrolRuns({ data: { page: this.currentPage, size: this.pageSize } });
        this.runs = res.data || [];
        this.total = res.total || this.runs.length;
        if (notify === true) {
          this.$Message.success(this.$t('xun-jian-shua-xin-cheng-gong'));
        }
      } catch (e) {
        this.$Message.error(e.message || 'Failed to load runs');
      } finally {
        this.loading = false;
      }
    },
    async handleStop(row) {
      this.stopLoadingId = row.id;
      try {
        const res = await this.$services.schemaPatrolStop({ data: { runId: row.id } });
        const result = res.data && res.data.result;
        if (result === 'STOPPING') {
          this.$Message.info(this.$t('xun-jian-ting-zhi-zhi-ling'));
        } else if (result === 'STOPPED') {
          this.$Message.success(this.$t('xun-jian-ting-zhi-cheng-gong'));
        } else {
          this.$Message.warning(this.$t('xun-jian-ren-wu-wei-yun-xing'));
        }
        this.loadRuns();
      } catch (e) {
        this.$Message.error(e.message || 'Failed to stop patrol');
      } finally {
        this.stopLoadingId = null;
      }
    },
    handlePageChange(page) {
      this.currentPage = page;
      this.loadRuns();
    },
    async handleRunNow() {
      this.runLoading = true;
      try {
        const res = await this.$services.schemaPatrolRunNow({ data: {} });
        if (res.data && res.data.runId < 0) {
          this.$Message.warning(this.$t('xun-jian-zheng-zai-yun-xing'));
        } else if (res.data && res.data.runId > 0) {
          this.$Message.success(this.$t('xun-jian-qing-qiu-cheng-gong', [res.data.runId]));
          setTimeout(() => this.loadRuns(), 2000);
        }
      } catch (e) {
        this.$Message.error(e.message || 'Failed to start patrol');
      } finally {
        this.runLoading = false;
      }
    },
    async handleViewDetail(row) {
      this.detailVisible = true;
      this.detailRun = row;
      this.detailPage = 1;
      this.detailPairId = null;
      this.detailPairs = [];
      await this.loadDetailItems();
    },
    async loadDetailItems() {
      const runId = this.detailRun ? this.detailRun.id : null;
      if (!runId) {
        return;
      }
      this.detailLoading = true;
      this.detailItems = [];
      try {
        const res = await this.$services.schemaPatrolRunDetail({
          data: { runId, page: this.detailPage, size: this.detailPageSize, pairId: this.detailPairId }
        });
        // 分页请求期间用户可能已经关掉弹窗或切到另一条记录，旧响应不能再覆盖当前状态。
        if (res.data && this.detailRun && this.detailRun.id === runId) {
          this.detailRun = res.data.run;
          this.detailPairs = res.data.pairs || [];
          this.detailItems = res.data.items || [];
          this.detailTotal = res.data.total || 0;
        }
      } catch (e) {
        this.$Message.error(e.message || 'Failed to load detail');
      } finally {
        this.detailLoading = false;
      }
    },
    handleDetailPairChange(pairId) {
      // clearable 清空时组件回传 ''，后端 Long 会绑定失败，这里统一归一成 null（= 全部库映射）。
      this.detailPairId = pairId === '' || pairId === undefined ? null : pairId;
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
    formatTime(t) {
      if (!t) return '';
      return new Date(t).toLocaleString();
    },
    pairLabel(row) {
      return `${row.preDbName} ↔ ${row.prodDbName}`;
    },
    pairOptionLabel(pair) {
      return `${pair.preDbName} ↔ ${pair.prodDbName}`;
    },
    formatJson(json) {
      try {
        return JSON.stringify(JSON.parse(json), null, 2);
      } catch (e) {
        return json;
      }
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
      const map = { ONLY_PRE: 'blue', ONLY_PROD: 'red', MISMATCH: 'orange' };
      return map[diffClass] || 'default';
    },
    diffTip(diffClass) {
      const map = {
        ONLY_PRE: 'xun-jian-diff-only-pre-tip',
        ONLY_PROD: 'xun-jian-diff-only-prod-tip',
        MISMATCH: 'xun-jian-diff-mismatch-tip'
      };
      return map[diffClass] ? this.$t(map[diffClass]) : '';
    },
    explainTip(explainClass) {
      const map = {
        EXEMPT_ACTIVE: 'xun-jian-jie-shi-exempt-tip',
        PENDING_RELEASE: 'xun-jian-jie-shi-pending-tip',
        UNEXPLAINED: 'xun-jian-jie-shi-unexplained-tip'
      };
      return map[explainClass] ? this.$t(map[explainClass]) : '';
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
        const res = await this.$services.schemaPatrolRunDetail({
          data: { runId, page, size: pageSize, pairId: this.detailPairId }
        });
        if (!res.data) {
          break;
        }
        const items = res.data.items || [];
        total = res.data.total || 0;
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
        this.$Message.error(e.message || 'Failed to export detail');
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
      const blob = new Blob(['\uFEFF' + csv], { type: 'text/csv;charset=utf-8' });
      const runId = this.detailRun ? this.detailRun.id : 'unknown';
      const ts = new Date().toISOString().slice(0, 19).replace(/[-:T]/g, '');
      const link = document.createElement('a');
      link.href = window.URL.createObjectURL(blob);
      link.download = `schema-patrol-run-${runId}-${ts}.csv`;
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
        const res = await this.$services.schemaPatrolAlignSql({
          data: { runId, pairId: this.detailPairId }
        });
        this.alignResult = res.data;
        this.alignVisible = true;
      } catch (e) {
        this.$Message.error(e.message || 'Failed to build alignment SQL');
      } finally {
        this.alignLoading = false;
      }
    },
    handleCopyAlignSql() {
      handleCopy(this.alignResult.sql);
      this.$Message.success(this.$t('xun-jian-dui-qi-fu-zhi-cheng-gong'));
    },
    handleDownloadAlignSql() {
      const blob = new Blob([this.alignResult.sql], { type: 'text/plain;charset=utf-8' });
      const runId = this.detailRun ? this.detailRun.id : 'unknown';
      const ts = new Date().toISOString().slice(0, 19).replace(/[-:T]/g, '');
      const link = document.createElement('a');
      link.href = window.URL.createObjectURL(blob);
      link.download = `schema-align-run-${runId}-${ts}.sql`;
      document.body.appendChild(link);
      link.click();
      document.body.removeChild(link);
      window.URL.revokeObjectURL(link.href);
    },
    diffLabel(diffClass) {
      const map = { ONLY_PRE: 'xun-jian-diff-only-pre', ONLY_PROD: 'xun-jian-diff-only-prod', MISMATCH: 'xun-jian-diff-mismatch' };
      return this.$t(map[diffClass] || diffClass);
    },
    explainColor(explainClass) {
      const map = { EXEMPT_ACTIVE: 'success', PENDING_RELEASE: 'blue', UNEXPLAINED: 'error' };
      return map[explainClass] || 'default';
    },
    explainLabel(explainClass) {
      const map = {
        EXEMPT_ACTIVE: 'xun-jian-jie-shi-exempt',
        PENDING_RELEASE: 'xun-jian-jie-shi-pending',
        UNEXPLAINED: 'xun-jian-jie-shi-unexplained'
      };
      return this.$t(map[explainClass] || explainClass);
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
  .stop-btn {
    margin-left: 8px;
  }
}

// Modal content is teleported to <body> — these rules must stay TOP-LEVEL
// (not nested under .schema-patrol-page) so the scoped attribute still matches.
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
.align-unsupported {
  margin-bottom: 12px;
  .align-unsupported__list {
    display: block;
    margin-top: 4px;
    font-size: 12px;
    color: #555;
    word-break: break-all;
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
// Classic always-visible scrollbars in the detail table's scroll region —
// overlay scrollbars auto-hide and are hard to grab with the mouse.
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
</style>
