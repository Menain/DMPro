<template>
  <div class="schema-patrol-page">
    <div class="table-list-layout">
      <div class="table-list">
        <div class="content">
          <div class="option border-radius-card">
            <div class="left"></div>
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
                <Button type="primary" size="small" ghost @click="handleViewTables(row)">
                  {{ $t('gov-archive-view-tables') }}
                </Button>
              </template>
            </Table>
            <div v-if="!runs.length && !loading" class="empty-tip">
              {{ $t('gov-archive-empty') }}
            </div>
            <div v-if="total > pageSize" class="page-bar">
              <Page :total="total" :page-size="pageSize" :current="currentPage" @on-change="handlePageChange" size="small" />
            </div>
          </div>
        </div>
      </div>
    </div>

    <Modal v-model="detailVisible" :title="$t('gov-archive-detail-title')" :width="1100" footer-hide>
      <div v-if="detailRun" class="detail-header">
        <span>{{ $t('gov-archive-date') }}: {{ formatTime(detailRun.snapshotDate) }}</span>
        <span>{{ $t('xun-jian-zhuang-tai') }}: {{ statusLabel(detailRun.status) }}</span>
        <span>{{ $t('gov-archive-tables') }}: {{ detailRun.tablesArchived }}</span>
        <span>{{ $t('gov-archive-patrol-run') }}: {{ detailRun.patrolRunId }}</span>
      </div>
      <Alert v-if="detailRun && detailRun.error" type="warning" class="detail-incomplete">
        <span class="detail-incomplete-title">{{ $t('xun-jian-wei-wan-cheng-yuan-yin') }}</span>
        <pre class="detail-incomplete-text">{{ detailRun.error }}</pre>
      </Alert>
      <div v-if="detailPairs.length > 1" class="detail-filter">
        <span class="detail-filter__label">{{ $t('xun-jian-ku-ying-she') }}</span>
        <Select
          :value="detailPairId"
          :placeholder="$t('gov-archive-all-pairs')"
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
            <span>{{ row.prodDbName }}</span>
          </Tooltip>
        </template>
        <template #captureStatus="{ row }">
          <Tag :color="row.captureStatus === 'CAPTURED' ? 'success' : 'error'" size="small">
            {{ captureLabel(row.captureStatus) }}
          </Tag>
        </template>
        <template #itemAction="{ row }">
          <Button type="text" size="small" @click="handleViewTable(row)">{{ $t('xun-jian-xiang-qing') }}</Button>
        </template>
      </Table>
      <div v-else class="empty-tip">
        {{ detailLoading ? $t('zheng-zai-jia-zai') : $t('gov-archive-empty-table') }}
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

    <Modal v-model="tableVisible" :title="$t('gov-archive-table-detail')" :width="960" footer-hide>
      <div v-if="tableDetail" class="diff-body">
        <div>
          <div class="diff-title">{{ $t('gov-archive-ddl') }}</div>
          <pre v-if="tableDetail.ddlSql" class="diff-sql">{{ tableDetail.ddlSql }}</pre>
          <div v-else class="empty-tip">{{ $t('gov-archive-ddl-empty') }}</div>
        </div>
        <div>
          <div class="diff-title">{{ $t('gov-archive-structure') }}</div>
          <pre v-if="tableDetail.structureJson" class="diff-json">{{ formatJson(tableDetail.structureJson) }}</pre>
          <div v-else class="empty-tip">{{ tableDetail.captureError || $t('poc-empty') }}</div>
        </div>
      </div>
    </Modal>
  </div>
</template>

<script>
export default {
  name: 'ProdSchemaArchivePane',
  data() {
    return {
      runs: [],
      loading: false,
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
      tableVisible: false,
      tableDetail: null
    };
  },
  computed: {
    runColumns() {
      return [
        {
          title: this.$t('gov-archive-date'),
          key: 'snapshotDate',
          minWidth: 160,
          render: (h, params) => h('span', this.formatTime(params.row.snapshotDate))
        },
        { title: this.$t('xun-jian-chu-fa'), slot: 'triggerType', width: 100 },
        { title: this.$t('xun-jian-zhuang-tai'), slot: 'status', width: 100 },
        { title: this.$t('gov-archive-pairs'), slot: 'pairs', width: 100 },
        { title: this.$t('gov-archive-tables'), key: 'tablesArchived', width: 110 },
        { title: this.$t('xun-jian-xiang-qing'), slot: 'action', width: 140 }
      ];
    },
    itemColumns() {
      return [
        { title: this.$t('gov-archive-pair'), slot: 'dbPair', minWidth: 200 },
        { title: this.$t('xun-jian-biao-ming'), key: 'tableName', minWidth: 200 },
        { title: this.$t('gov-archive-capture'), slot: 'captureStatus', width: 110 },
        { title: this.$t('gov-archive-fingerprint'), key: 'fingerprint', width: 120 },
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
        const res = await this.$services.govSchemaArchiveRuns({ data: { page: this.currentPage, size: this.pageSize } });
        this.runs = res.data || [];
        this.total = res.total || this.runs.length;
        if (notify === true) {
          this.$Message.success(this.$t('xun-jian-shua-xin-cheng-gong'));
        }
      } catch (e) {
        this.$Message.error(e.message || this.$t('gov-archive-load-error'));
      } finally {
        this.loading = false;
      }
    },
    handlePageChange(page) {
      this.currentPage = page;
      this.loadRuns();
    },
    async handleViewTables(row) {
      this.detailVisible = true;
      this.detailRun = row;
      this.detailPage = 1;
      this.detailPairId = null;
      this.detailPairs = [];
      await this.loadDetailItems();
    },
    async loadDetailItems() {
      const archiveRunId = this.detailRun ? this.detailRun.id : null;
      if (!archiveRunId) {
        return;
      }
      this.detailLoading = true;
      this.detailItems = [];
      try {
        const res = await this.$services.govSchemaArchiveTables({
          data: { archiveRunId, page: this.detailPage, size: this.detailPageSize, pairId: this.detailPairId }
        });
        // 分页请求期间用户可能已经关掉弹窗或切到另一条记录，旧响应不能再覆盖当前状态。
        if (res.data && this.detailRun && this.detailRun.id === archiveRunId) {
          this.detailRun = res.data.run;
          this.detailPairs = res.data.pairs || [];
          this.detailItems = res.data.items || [];
          this.detailTotal = res.data.total || 0;
        }
      } catch (e) {
        this.$Message.error(e.message || this.$t('gov-archive-load-error'));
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
    async handleViewTable(row) {
      try {
        const res = await this.$services.govSchemaArchiveDetail({ data: { id: row.id } });
        this.tableDetail = res.data;
        this.tableVisible = true;
      } catch (e) {
        this.$Message.error(e.message || this.$t('gov-archive-load-error'));
      }
    },
    formatTime(t) {
      if (!t) return '';
      return new Date(t).toLocaleString();
    },
    formatJson(json) {
      try {
        return JSON.stringify(JSON.parse(json), null, 2);
      } catch (e) {
        return json;
      }
    },
    pairOptionLabel(pair) {
      return `Pair ${pair.pairId} · ${pair.prodDbName}`;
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
    captureLabel(status) {
      return status === 'CAPTURED' ? this.$t('gov-archive-captured') : this.$t('gov-archive-capture-failed');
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

// Modal content is teleported to <body> — keep these rules TOP-LEVEL so the
// scoped attribute still matches.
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
