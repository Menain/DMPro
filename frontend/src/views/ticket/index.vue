<template>
  <div class="ticket-container">
    <div class="table-list-layout">
      <AppPageTabs :model-value="ticketListType" :tabs="ticketTabs" @change="handleTabClick" />
      <div class="table-list">
        <div class="content">
          <div class="option">
            <div class="left">
              <ProjectOwnershipSelect
                :project-id="ownershipFilter.projectId"
                :model-value="ownershipFilter.projectGroupId"
                :active-only="false"
                @change="handleOwnershipChange"
              />
              <Select v-model="searchKey.timeRange" style="width: 160px" @on-change="handleTimeRangeChange">
                <Option :value="1" :label="$t('yi-tian')">{{ $t('yi-tian') }}</Option>
                <Option :value="3" :label="$t('gov-release-time-3d')">{{ $t('gov-release-time-3d') }}</Option>
                <Option :value="7" :label="$t('yi-zhou')">{{ $t('yi-zhou') }}</Option>
                <Option :value="30" :label="$t('yi-ge-yue')">{{ $t('yi-ge-yue') }}</Option>
                <Option :value="null" :label="$t('quan-bu')">{{ $t('quan-bu') }}</Option>
              </Select>
            </div>
            <div class="right">
              <Button
                @click="handleShowTicketCreateModal"
                style="margin-right: 10px"
                type="primary"
                icon="md-add"
                v-if="myAuth.includes('RDP_WORKER_ORDER_REQUEST')"
              >
                {{ $t('chuang-jian-gong-dan') }}
              </Button>
            </div>
          </div>
          <div class="table-container">
            <Table size="small" :columns="ticketColumns" :data="ticketData" :scroll="ticketTableScroll" border :loading="loading">
              <template #approBiz="{ row }">
                <div>{{ APPROV_BIZ_MAP[row.approBiz] }}</div>
                <Tag v-if="row.ticketType === 'PRE_DDL'" size="small" color="primary" style="margin-top: 2px">{{ $t('gov-v2-type-pre-ddl') }}</Tag>
                <Tag v-else-if="row.ticketType === 'PROD_DML'" size="small" color="warning" style="margin-top: 2px">
                  {{ $t('gov-v2-type-prod-dml') }}
                </Tag>
              </template>
              <template #ownership="{ row }">
                <span>{{ row.projectName || $t('ownership-unassigned') }} / {{ row.projectGroupName || '-' }}</span>
              </template>
              <template #ticketStatus="{ row }">
                <div :style="`display: flex;color:${TICKET_STATUS_COLOR[row.ticketStatus]}`">
                  <div style="margin-right: 3px">{{ TICKET_STATUS[row.ticketStatus] }}</div>
                </div>
              </template>
              <template #targetInfo="{ row }">
                <span v-if="row.approBiz === 'DATA_SOURCE_AUTH'">
                  <CustomIcon type="icon-v2-TicketAuth" />
                  {{ row.targetInfo }}
                </span>
                <div v-else-if="['DM_QUERY', 'DM_CHANGE'].includes(row.approBiz)" class="ticket-resource">
                  <DataSourceIcon
                    class="ticket-resource__icon"
                    size="24px"
                    :type="row.resourceType || 'DataBase'"
                    :instanceType="row.deployEnvType"
                    leftMargin="0"
                  />
                  <div class="ticket-resource__name" :title="row.resourceDesc || row.resourceName || '-'">
                    {{ row.resourceDesc || row.resourceName || '-' }}
                  </div>
                </div>
                <span v-else>
                  <CustomIcon :type="`icon-v2-${row.resourceType}`" :instanceType="row.deployEnvType"></CustomIcon>
                  {{ row.targetInfo }}
                </span>
              </template>
              <template #description="{ row }">
                <Poptip v-if="row.description" class="ticket-description-poptip" trigger="hover" transfer placement="top-start" :width="360">
                  <span class="ticket-description-trigger">{{ row.description }}</span>
                  <template #content>
                    <div class="ticket-description-popover">
                      <div class="ticket-description-popover__content">{{ row.description }}</div>
                      <div class="ticket-description-popover__actions">
                        <Button type="text" size="small" @click.stop="copyText(row.description)">
                          {{ $t('fu-zhi') }}
                        </Button>
                      </div>
                    </div>
                  </template>
                </Poptip>
                <span v-else>-</span>
              </template>
              <template #time="{ row }">
                {{ row.gmtCreate }}
              </template>
              <template #action="{ row }">
                <div class="ticket-actions">
                  <router-link :to="`/ticket/${row.id}`">{{ $t('cha-kan') }}</router-link>
                  <a v-if="canCopyTicket(row)" class="ticket-actions__copy" @click="handleCopyTicket(row)">{{ $t('fu-zhi') }}</a>
                </div>
              </template>
            </Table>
          </div>
        </div>
      </div>
      <div class="footer">
        <Page
          :total="total"
          show-total
          show-elevator
          @on-change="handlePageChange"
          show-sizer
          v-model="pageNum"
          :page-size="pageSize"
          @on-page-size-change="handlePageSizeChange"
        />
      </div>
    </div>
    <CCModal v-model="showTicketCreateModal" :title="$t('xuan-ze-gong-dan-lei-xing')" width="400px">
      <div class="flex mt-[20px]">
        <div class="flex-1 flex justify-center items-center">
          <Tooltip :content="rootAccountUnsupportedTip" :disabled="!isRootAccount" transfer placement="top">
            <div style="border: 1px solid #ccc" :class="authTicketClass" @click="handleChangeTicketType('auth')">
              <CustomIcon type="icon-v2-TicketAuth" size="48" />
              <div class="mt-[10px]">{{ $t('quan-xian-gong-dan-config') }}</div>
            </div>
          </Tooltip>
        </div>
        <div class="flex-1 flex justify-center items-center">
          <div
            style="border: 1px solid #ccc"
            :class="`flex flex-col items-center p-[10px] px-[20px] cursor-pointer rounded-[4px] ${ticketType === 'sql' ? 'bg-[#ddd]' : ''}`"
            @click="handleChangeTicketType('sql')"
          >
            <CustomIcon type="icon-v2-shenhe" size="48" />
            <div class="mt-[10px]">{{ $t('sql-gong-dan-config') }}</div>
          </div>
        </div>
      </div>
      <template #footer>
        <Button @click="handleCloseTicketCreateModal">{{ $t('qu-xiao') }}</Button>
        <Button type="primary" @click="handleCreateTicket" :disabled="!ticketType">
          {{ $t('ti-jiao-gong-dan') }}
        </Button>
      </template>
    </CCModal>
  </div>
</template>

<script>
import ProjectOwnershipSelect from '@/components/function/ProjectOwnershipSelect';
import { mapState } from 'vuex';
import { TICKET_STATUS, TICKET_STATUS_COLOR } from '@/const';
import { APPROV_BIZ_MAP, GOV_TICKET_PREFILL_KEY, GOV_TICKET_PREFILL_TTL_MS } from './constant';
import AppPageTabs from '@/components/layout/AppPageTabs';
import CustomIcon from '@/components/function/CustomIcon.vue';
import DataSourceIcon from '@/components/function/DataSourceIcon';
import copyMixin from '@/mixins/copyMixin';

export default {
  name: 'Ticket',
  components: { ProjectOwnershipSelect, AppPageTabs, CustomIcon, DataSourceIcon },
  mixins: [copyMixin],
  data() {
    return {
      ownershipFilter: { projectId: null, projectGroupId: null },
      showTicketCreateModal: false,
      ticketType: '',
      loading: false,
      copyingTicket: false,
      ticketData: [],
      ticketListType: 'SELF_CREATE',
      ticketTabs: [
        { name: 'SELF_CREATE', label: this.$t('wo-fa-qi-de') },
        { name: 'ALL', label: this.$t('quan-bu') }
      ],
      searchKey: {
        // 快捷时间范围（天）；null = 全部，不加时间条件。
        timeRange: null
      },
      ticketColumns: [
        {
          title: this.$t('gov-ledger-ticket-id'),
          key: 'id',
          width: 90
        },
        {
          title: this.$t('gong-dan-hao'),
          key: 'bizId',
          width: 160
        },
        {
          title: this.$t('gov-ledger-ticket-title'),
          key: 'ticketTitle',
          width: 240
        },
        { title: this.$t('ownership-title'), slot: 'ownership', width: 220 },
        {
          title: this.$t('gov-ledger-ticket-type'),
          slot: 'approBiz',
          width: 120,
          align: 'center'
        },
        {
          title: this.$t('zhuang-tai'),
          slot: 'ticketStatus',
          width: 100,
          align: 'center'
        },
        {
          title: this.$t('miao-shu'),
          slot: 'description',
          width: 280
        },
        {
          title: this.$t('zi-yuan'),
          slot: 'targetInfo',
          width: 280
        },
        {
          title: this.$t('shen-qing-ren'),
          key: 'userName',
          width: 100
        },
        {
          title: this.$t('chuang-jian-shi-jian'),
          slot: 'time',
          width: 182
        },
        {
          title: this.$t('cao-zuo-0'),
          width: 140,
          fixed: 'right',
          slot: 'action'
        }
      ],
      pageSize: 20,
      pageNum: 1,
      total: 0
    };
  },
  mounted() {
    this.listTickets();
  },
  computed: {
    ticketTableScroll() {
      return { x: 1812 };
    },
    APPROV_BIZ_MAP() {
      return APPROV_BIZ_MAP;
    },
    TICKET_STATUS() {
      return TICKET_STATUS;
    },
    TICKET_STATUS_COLOR() {
      return TICKET_STATUS_COLOR;
    },
    isRootAccount() {
      return this.userInfo.accountType === 'PRIMARY_ACCOUNT';
    },
    rootAccountUnsupportedTip() {
      return this.$t('guan-li-yuan-zhang-hao-bu-zhi-chi-ci-cao-zuo');
    },
    authTicketClass() {
      return [
        'flex flex-col items-center p-[10px] px-[20px] rounded-[4px]',
        this.ticketType === 'auth' ? 'bg-[#ddd]' : '',
        this.isRootAccount ? 'cursor-not-allowed opacity-50' : 'cursor-pointer'
      ].join(' ');
    },
    ...mapState(['userInfo', 'myCatLog', 'myAuth', 'dmGlobalSetting'])
  },
  methods: {
    // 只有治理工单 v2 具备可复制的起单要素（工单类型 / 项目归属 / 库映射）。权限工单与旧版
    // 标准工单没有对应结构，不提供该入口；起单本身还需要建单权限。
    canCopyTicket(row) {
      if (!this.myAuth.includes('RDP_WORKER_ORDER_REQUEST')) {
        return false;
      }
      return row.ticketType === 'PRE_DDL' || row.ticketType === 'PROD_DML';
    },
    // 复制工单：把原工单的工单类型、项目归属、SQL 变更映射库、变更说明带到起单页；
    // 工单标题与各分组 SQL 一律留空，由申请人补齐后提交成一张新工单。
    async handleCopyTicket(row) {
      if (this.copyingTicket) {
        return;
      }
      this.copyingTicket = true;
      try {
        const res = await this.$services.dbChangeV2GroupList({ data: { ticketId: row.id } });
        if (!res.success) {
          return;
        }
        const pairIds = [];
        (res.data || []).forEach((group) => {
          if (group.pairId && !pairIds.includes(group.pairId)) {
            pairIds.push(group.pairId);
          }
        });
        if (!pairIds.length) {
          this.$Message.warning(this.$t('fu-zhi-gong-dan-wu-shu-ju-ku-ying-she'));
          return;
        }
        // 标题不复制，由申请人按新工单填写；变更说明沿用原工单内容，可再编辑。
        localStorage.setItem(
          GOV_TICKET_PREFILL_KEY,
          JSON.stringify({
            ticketType: row.ticketType,
            projectId: row.projectId || null,
            projectGroupId: row.projectGroupId || null,
            pairIds,
            description: row.description || '',
            ts: Date.now()
          })
        );
        this.$router.push({ path: '/ticket_create', query: { govV2: '1', ticketType: row.ticketType } });
      } finally {
        this.copyingTicket = false;
      }
    },
    handleCloseTicketCreateModal() {
      this.showTicketCreateModal = false;
    },
    handleCreateTicket() {
      if (this.ticketType === 'sql') {
        this.$router.push('/ticket_create');
      } else if (this.ticketType === 'auth') {
        if (this.isRootAccount) {
          this.$Message.warning(this.rootAccountUnsupportedTip);
          return;
        }
        this.$router.push({ path: '/system/permission', query: { type: 'apply' } });
      }
      this.handleCloseTicketCreateModal();
    },
    handleChangeTicketType(ticketType) {
      if (ticketType === 'auth' && this.isRootAccount) {
        return;
      }
      this.ticketType = ticketType;
    },
    handlePageChange(pageNum) {
      this.pageNum = pageNum;
      this.listTickets();
    },
    handleTimeRangeChange() {
      this.pageNum = 1;
      this.listTickets();
    },
    handleOwnershipChange(payload) {
      this.ownershipFilter = payload;
      this.pageNum = 1;
      this.listTickets();
    },
    handlePageSizeChange(pageSize) {
      this.pageSize = pageSize;
      this.handlePageChange(1);
    },
    handleTabClick(name) {
      if (this.ticketListType === name) {
        return;
      }
      this.ticketListType = name;
      this.pageNum = 1;
      this.listTickets();
    },
    handleShowTicketCreateModal() {
      if (this.dmGlobalSetting?.hideStandardTicketEntry === true) {
        this.$router.push('/ticket_create');
        return;
      }
      this.showTicketCreateModal = true;
    },
    async listTickets() {
      this.loading = true;
      // 快捷时间只传区间的一端为空的情况不会出现：选「全部」时两段都为 null，后端据此不加时间条件。
      const startTimeMs = this.searchKey.timeRange ? Date.now() - this.searchKey.timeRange * 24 * 60 * 60 * 1000 : null;
      const res = await this.$services.rdpTicketListBasic({
        data: {
          ...this.ownershipFilter,
          ticketId: null,
          userName: '',
          startTimeMs,
          endTimeMs: null,
          ticketBizId: null,
          ticketTitleName: null,
          ticketDescription: null,
          ticketContent: null,
          ticketListType: this.ticketListType,
          page: {
            pageSize: this.pageSize,
            pageNum: this.pageNum
          }
        }
      });
      this.loading = false;
      if (res.success) {
        this.ticketData = res.data.records;
        this.total = res.data.total;
      }
    }
  }
};
</script>

<style lang="less" scoped>
.ticket-container {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  overflow: hidden;
}

// 操作列：查看为路由链接，复制为同级行内链接，两者共用全局链接色。
.ticket-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  white-space: nowrap;
}

.ticket-actions__copy {
  cursor: pointer;
}

.ticket-resource {
  display: flex;
  min-width: 0;
  min-height: 32px;
  align-items: center;
  gap: 8px;
}

.ticket-resource__icon {
  display: inline-flex;
  width: 28px;
  flex: 0 0 28px;
  align-items: center;
  justify-content: center;
}

.ticket-resource__name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-primary);
  font-size: 14px;
  font-weight: 500;
  line-height: 20px;
}

.ticket-description-poptip {
  display: block;
  width: 100%;
}

.ticket-description-poptip :deep(.ivu-poptip-rel) {
  display: block;
  width: 100%;
}

.ticket-description-trigger {
  display: block;
  width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ticket-description-popover__content {
  max-height: 240px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
  user-select: text;
}

.ticket-description-popover__actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 8px;
}
</style>
