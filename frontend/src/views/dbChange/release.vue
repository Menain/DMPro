<template>
  <div class="page-shell db-change-release">
    <div class="release-tab-bar">
      <AppPageTabs :model-value="finishedTab" :tabs="finishedTabs" @change="handleFinishedTabChange" />
    </div>
    <TableListLayout>
      <template #left>
        <Select v-model="statusFilter" clearable :placeholder="$t('gov-release-filter-status')" style="width: 200px" @on-change="handleStatusChange">
          <Option v-for="status in statusOptions" :key="status" :value="status" :label="releaseStatusText(status)">
            {{ releaseStatusText(status) }}
          </Option>
        </Select>
        <Select v-model="timeFilter" :placeholder="$t('gov-release-filter-time')" style="width: 160px" @on-change="handleTimeChange">
          <Option :value="1" :label="$t('yi-tian')">{{ $t('yi-tian') }}</Option>
          <Option :value="3" :label="$t('gov-release-time-3d')">{{ $t('gov-release-time-3d') }}</Option>
          <Option :value="7" :label="$t('yi-zhou')">{{ $t('yi-zhou') }}</Option>
          <Option :value="30" :label="$t('yi-ge-yue')">{{ $t('yi-ge-yue') }}</Option>
          <Option :value="null" :label="$t('quan-bu')">{{ $t('quan-bu') }}</Option>
        </Select>
      </template>
      <template #right>
        <Button type="primary" ghost :loading="listLoading" @click="loadReleases">
          {{ $t('shua-xin') }}
        </Button>
      </template>

      <template #table>
        <Table size="small" border :loading="listLoading" :columns="releaseColumns" :data="releaseList">
          <template #status="{ row }">
            <Tag :color="statusColor(row.status)">{{ releaseStatusText(row.status) }}</Tag>
          </template>
          <template #action="{ row }">
            <Button type="text" size="small" @click="handleViewRelease(row)">
              {{ $t('cha-kan') }}
            </Button>
          </template>
        </Table>
      </template>
      <template #page>
        <Page
          :total="totalCount"
          :page-size="pageSize"
          :model-value="currentPage"
          show-total
          show-sizer
          show-elevator
          :page-size-opts="[20, 50, 100]"
          @on-change="handlePageChange"
          @on-page-size-change="handlePageSizeChange"
        />
      </template>
    </TableListLayout>
  </div>
</template>

<script>
import TableListLayout from '@/layout/TableListLayout';
import AppPageTabs from '@/components/layout/AppPageTabs';
import { RELEASE_STATUS_I18N_KEYS } from './govEventConstants';

// 已完结 = 不再需要跟进：DONE / REJECTED / CANCELLED，以及整单退回的 RETURNED（等申请人重提，
// 不在运维待办里）。PARTIAL_FAILED 可重试、其余状态在途，都留在未完结。
const FINISHED_TAB = 'FINISHED';
const UNFINISHED_TAB = 'UNFINISHED';
const FINISHED_STATUSES = ['DONE', 'REJECTED', 'CANCELLED', 'RETURNED'];
const UNFINISHED_STATUSES = ['APPROVING', 'APPROVED', 'EXECUTING', 'PAUSING', 'PAUSED', 'REVISING', 'PARTIAL_FAILED'];

export default {
  name: 'DbChangeRelease',
  components: { TableListLayout, AppPageTabs },
  data() {
    return {
      releaseList: [],
      listLoading: false,
      currentPage: 1,
      pageSize: 20,
      totalCount: 0,
      statusFilter: null,
      timeFilter: 7,
      finishedTab: UNFINISHED_TAB,
      finishedTabs: [
        { name: UNFINISHED_TAB, label: this.$t('gov-release-tab-unfinished') },
        { name: FINISHED_TAB, label: this.$t('gov-release-tab-finished') }
      ]
    };
  },
  computed: {
    // 状态下拉只列当前页所属的那一组，否则选中另一页的状态必然查不到数据。
    statusOptions() {
      const group = this.finishedTab === FINISHED_TAB ? FINISHED_STATUSES : UNFINISHED_STATUSES;
      return Object.keys(RELEASE_STATUS_I18N_KEYS).filter((status) => group.includes(status));
    },
    releaseColumns() {
      return [
        { title: this.$t('gov-release-no'), key: 'releaseNo', minWidth: 160 },
        { title: this.$t('gov-release-title'), key: 'title', minWidth: 160, ellipsis: true, tooltip: true },
        { title: this.$t('gov-release-status-label'), slot: 'status', width: 120, align: 'center' },
        { title: this.$t('gov-release-approval-id'), key: 'approvalId', width: 120 },
        { title: this.$t('chuang-jian-shi-jian'), key: 'gmtCreate', width: 170, render: (h, params) => this.formatDateTime(params.row.gmtCreate) },
        { title: this.$t('cao-zuo'), slot: 'action', width: 80, align: 'center' }
      ];
    }
  },
  mounted() {
    this.loadReleases();
  },
  methods: {
    async loadReleases() {
      this.listLoading = true;
      try {
        const res = await this.$services.govReleaseList({
          data: {
            status: this.statusFilter || undefined,
            days: this.timeFilter === null ? undefined : this.timeFilter,
            finished: this.finishedTab === FINISHED_TAB,
            page: this.currentPage,
            size: this.pageSize
          }
        });
        if (res.success) {
          this.releaseList = res.data?.records || [];
          this.totalCount = res.data?.total || 0;
        }
      } finally {
        this.listLoading = false;
      }
    },
    handleStatusChange() {
      this.currentPage = 1;
      this.loadReleases();
    },
    handlePageChange(page) {
      this.currentPage = page;
      this.loadReleases();
    },
    handlePageSizeChange(size) {
      this.pageSize = size;
      this.currentPage = 1;
      this.loadReleases();
    },
    handleFinishedTabChange(name) {
      if (this.finishedTab === name) {
        return;
      }
      this.finishedTab = name;
      // 跨页切换后原来的状态筛选可能不再属于该页，直接清空。
      if (this.statusFilter && !this.statusOptions.includes(this.statusFilter)) {
        this.statusFilter = null;
      }
      this.currentPage = 1;
      this.loadReleases();
    },
    handleTimeChange() {
      this.currentPage = 1;
      this.loadReleases();
    },
    handleViewRelease(row) {
      this.$router.push(`/dbChange/release/${row.id}`);
    },
    releaseStatusText(status) {
      const key = RELEASE_STATUS_I18N_KEYS[status];
      return key ? this.$t(key) : status || '-';
    },
    statusColor(status) {
      if (status === 'DONE') return 'success';
      if (status === 'PARTIAL_FAILED' || status === 'RETURNED') return 'warning';
      if (status === 'REJECTED' || status === 'CANCELLED') return 'error';
      return 'primary';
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

<style lang="less" scoped>
.db-change-release {
  .release-tab-bar {
    padding: 0 20px;

    @media (max-width: 1199px) {
      padding: 0 16px;
    }

    @media (max-width: 899px) {
      padding: 0 12px;
    }
  }
}
</style>
