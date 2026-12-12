<template>
  <div class="db-pair-page">
    <div class="page-shell__body table-list-layout">
      <div class="table-list">
        <div class="content">
          <div class="option border-radius-card">
            <div class="left">
              <Input
                v-model.trim="searchKeyword"
                :placeholder="$t('qing-shu-ru-guan-jian-zi')"
                style="width: 280px; margin-right: 10px"
                @on-keydown="handleEnterSearch"
                @on-clear="handleSearch"
                clearable
              />
              <Button :loading="loading" type="primary" ghost @click="handleSearch">
                {{ $t('cha-xun') }}
              </Button>
            </div>
            <div class="right">
              <Button v-if="myAuth.includes('GOV_DB_PAIR_MANAGE')" type="primary" icon="md-add" @click="handleOpenPairCreate">
                {{ $t('xin-jian-ku-ying-she') }}
              </Button>
            </div>
          </div>

          <div class="pair-hint">{{ $t('pair-hint-pre-prod') }}</div>

          <div class="table-container">
            <Table :columns="pairColumns" :data="showPairList" size="small" :loading="loading" border stripe>
              <template #preSide="{ row }">
                <span v-if="row.preDsId">
                  {{ row.preDsName || row.preDsId }}
                  <span v-if="row.preEnvName" class="text-muted">（{{ row.preEnvName }}）</span>
                  <br />
                  <span class="db-name-text">
                    {{ row.preDbName }}
                    <template v-if="row.preSchemaName">.{{ row.preSchemaName }}</template>
                  </span>
                </span>
                <span v-else class="text-muted">{{ $t('zhan-wei-fu') }}</span>
              </template>
              <template #prodSide="{ row }">
                {{ row.prodDsName || row.prodDsId }}
                <span v-if="row.prodEnvName" class="text-muted">（{{ row.prodEnvName }}）</span>
                <br />
                <span class="db-name-text">
                  {{ row.prodDbName }}
                  <template v-if="row.prodSchemaName">.{{ row.prodSchemaName }}</template>
                </span>
              </template>
              <template #ownership="{ row }">
                <span v-if="row.projectId">{{ row.projectName }} / {{ row.projectGroupName || $t('dbPairOwnership.shared') }}</span>
                <span v-else class="text-muted">{{ $t('dbPairOwnership.unassigned') }}</span>
              </template>
              <template #status="{ row }">
                <Tag :color="row.status === 'ENABLED' ? 'success' : 'default'">
                  {{ row.status === 'ENABLED' ? $t('qi-yong') : $t('jin-yong') }}
                </Tag>
              </template>
              <template #pairAction="{ row }">
                <Button v-if="myAuth.includes('GOV_DB_PAIR_MANAGE')" type="text" size="small" @click="handleOpenPairEdit(row)">
                  {{ $t('bian-ji') }}
                </Button>
                <Poptip
                  v-if="myAuth.includes('GOV_DB_PAIR_MANAGE')"
                  confirm
                  transfer
                  :cancel-text="$t('qu-xiao')"
                  :ok-text="$t('que-ding')"
                  :title="$t('que-ding-shan-chu-gai-ku-ying-she-ma')"
                  @on-ok="handlePairDelete(row)"
                >
                  <Button type="text" size="small">{{ $t('shan-chu') }}</Button>
                </Poptip>
              </template>
            </Table>
          </div>
        </div>
      </div>

      <div class="footer">
        <Page
          :total="pairTotal"
          show-total
          show-elevator
          show-sizer
          :page-size="pageSize"
          :model-value="pageNum"
          @on-change="handlePageChange"
          @on-page-size-change="handlePageSizeChange"
        />
      </div>
    </div>

    <CCModal
      v-model="pairFormVisible"
      :mask-closable="false"
      :width="620"
      :title="pairFormMode === 'create' ? $t('xin-jian-ku-ying-she') : $t('bian-ji-ku-ying-she')"
      @on-cancel="pairFormVisible = false"
    >
      <Form ref="pairForm" :model="pairFormData" :rules="pairFormRules" :label-width="120">
        <FormItem :label="$t('yu-sheng-chan-shu-ju-yuan')" prop="preDsId">
          <Select
            v-model="pairFormData.preDsId"
            filterable
            transfer
            clearable
            :placeholder="$t('qing-xuan-ze-yu-sheng-chan-shu-ju-yuan')"
            :disabled="pairFormMode === 'edit'"
            @on-change="handlePreDsChange"
          >
            <Option v-for="ds in dsList" :key="ds.id" :value="ds.id">
              {{ ds.instanceDesc || ds.instanceId }}
              <span v-if="ds.dsEnvName">（{{ ds.dsEnvName }}）</span>
            </Option>
          </Select>
        </FormItem>
        <FormItem :label="$t('yu-sheng-chan-ku-ming')" prop="preDbName">
          <AutoComplete
            v-model="pairFormData.preDbName"
            transfer
            filterable
            :placeholder="$t('qing-shu-ru-yu-xuan-ze-yu-sheng-chan-ku-ming')"
            :disabled="pairFormMode === 'edit'"
          >
            <Option v-for="name in preDbCandidates" :key="name" :value="name">{{ name }}</Option>
          </AutoComplete>
        </FormItem>
        <FormItem :label="$t('yu-sheng-chan-schema')" prop="preSchemaName">
          <Input
            v-model.trim="pairFormData.preSchemaName"
            :placeholder="$t('schema-ke-xuan-pg')"
            :disabled="pairFormMode === 'edit'"
            :maxlength="192"
          />
        </FormItem>
        <FormItem :label="$t('sheng-chan-shu-ju-yuan')" prop="prodDsId">
          <Select
            v-model="pairFormData.prodDsId"
            filterable
            transfer
            :placeholder="$t('qing-xuan-ze-sheng-chan-shu-ju-yuan')"
            :disabled="pairFormMode === 'edit'"
            @on-change="handleProdDsChange"
          >
            <Option v-for="ds in dsList" :key="ds.id" :value="ds.id">
              {{ ds.instanceDesc || ds.instanceId }}
              <span v-if="ds.dsEnvName">（{{ ds.dsEnvName }}）</span>
            </Option>
          </Select>
        </FormItem>
        <FormItem :label="$t('sheng-chan-ku-ming')" prop="prodDbName">
          <AutoComplete
            v-model="pairFormData.prodDbName"
            transfer
            filterable
            :placeholder="$t('qing-shu-ru-yu-xuan-ze-sheng-chan-ku-ming')"
            :disabled="pairFormMode === 'edit'"
          >
            <Option v-for="name in prodDbCandidates" :key="name" :value="name">{{ name }}</Option>
          </AutoComplete>
        </FormItem>
        <FormItem :label="$t('sheng-chan-schema')" prop="prodSchemaName">
          <Input
            v-model.trim="pairFormData.prodSchemaName"
            :placeholder="$t('schema-ke-xuan-pg')"
            :disabled="pairFormMode === 'edit'"
            :maxlength="192"
          />
        </FormItem>
        <FormItem :label="$t('ownership-title')" prop="projectId">
          <ProjectOwnershipSelect v-model="pairFormData.projectGroupId" v-model:project-id="pairFormData.projectId" />
          <div class="text-muted">{{ $t('dbPairOwnership.hint') }}</div>
        </FormItem>
        <FormItem v-if="pairFormMode === 'edit'" :label="$t('zhuang-tai')" prop="status">
          <Select v-model="pairFormData.status" transfer>
            <Option value="ENABLED">{{ $t('qi-yong') }}</Option>
            <Option value="DISABLED">{{ $t('jin-yong') }}</Option>
          </Select>
        </FormItem>
        <FormItem :label="$t('bei-zhu')" prop="remark">
          <Input v-model.trim="pairFormData.remark" type="textarea" :rows="3" :maxlength="512" />
        </FormItem>
      </Form>
      <template #footer>
        <Button @click="pairFormVisible = false">{{ $t('qu-xiao') }}</Button>
        <Button type="primary" :loading="pairSubmitLoading" @click="handlePairSubmit">
          {{ $t('que-ding') }}
        </Button>
      </template>
    </CCModal>
  </div>
</template>

<script>
import { mapState } from 'vuex';
import ProjectOwnershipSelect from '@/components/function/ProjectOwnershipSelect';

export default {
  name: 'PairListPane',
  components: { ProjectOwnershipSelect },
  computed: {
    ...mapState(['myAuth']),
    pairColumns() {
      return [
        { title: this.$t('yu-sheng-chan-shu-ju-yuan'), slot: 'preSide', minWidth: 200 },
        { title: this.$t('sheng-chan-shu-ju-yuan'), slot: 'prodSide', minWidth: 200 },
        { title: this.$t('ownership-title'), slot: 'ownership', minWidth: 220 },
        { title: this.$t('zhuang-tai'), slot: 'status', width: 100 },
        { title: this.$t('bei-zhu'), key: 'remark', minWidth: 160, ellipsis: true, tooltip: true },
        { title: this.$t('cao-zuo'), slot: 'pairAction', width: 160, fixed: 'right' }
      ];
    }
  },
  data() {
    return {
      loading: false,
      searchKeyword: '',
      pageNum: 1,
      pageSize: 20,
      pairList: [],
      showPairList: [],
      pairTotal: 0,
      dsList: [],
      dsLoading: false,
      preDbCandidates: [],
      prodDbCandidates: [],
      pairFormVisible: false,
      pairFormMode: 'create',
      pairSubmitLoading: false,
      pairFormData: {
        id: null,
        preDsId: null,
        preDbName: '',
        preSchemaName: '',
        prodDsId: null,
        prodDbName: '',
        prodSchemaName: '',
        projectId: null,
        projectGroupId: null,
        status: 'ENABLED',
        remark: ''
      },
      pairFormRules: {
        projectId: [{ required: true, type: 'number', message: this.$t('dbPairOwnership.projectRequired'), trigger: 'change' }],
        prodDsId: [{ required: true, type: 'number', message: this.$t('qing-xuan-ze-sheng-chan-shu-ju-yuan'), trigger: 'change' }],
        prodDbName: [{ required: true, message: this.$t('qing-shu-ru-yu-xuan-ze-sheng-chan-ku-ming'), trigger: 'blur' }]
      }
    };
  },
  methods: {
    handleEnterSearch(event) {
      if (event.key === 'Enter' || event.keyCode === 13) {
        this.handleSearch();
      }
    },
    handleSearch() {
      this.pageNum = 1;
      this.setPairTableData();
    },
    handlePageChange(pageNum) {
      this.pageNum = pageNum;
      this.setPairTableData();
    },
    handlePageSizeChange(pageSize) {
      this.pageSize = pageSize;
      this.handleSearch();
    },
    setPairTableData() {
      const keyword = (this.searchKeyword || '').trim().toLowerCase();
      let filtered = this.pairList;
      if (keyword) {
        filtered = this.pairList.filter((pair) => {
          const pre = `${pair.preDbName || ''}`.toLowerCase();
          const prod = `${pair.prodDbName || ''}`.toLowerCase();
          const remark = `${pair.remark || ''}`.toLowerCase();
          const ownership = `${pair.projectName || ''} ${pair.projectGroupName || ''}`.toLowerCase();
          return pre.includes(keyword) || prod.includes(keyword) || remark.includes(keyword) || ownership.includes(keyword);
        });
      }
      this.pairTotal = filtered.length;
      this.showPairList = filtered.slice((this.pageNum - 1) * this.pageSize, this.pageNum * this.pageSize);
    },
    // ==================== Pair ====================

    handleOpenPairCreate() {
      this.pairFormMode = 'create';
      this.pairFormData = {
        id: null,
        preDsId: null,
        preDbName: '',
        preSchemaName: '',
        prodDsId: null,
        prodDbName: '',
        prodSchemaName: '',
        projectId: null,
        projectGroupId: null,
        status: 'ENABLED',
        remark: ''
      };
      this.preDbCandidates = [];
      this.prodDbCandidates = [];
      this.pairFormVisible = true;
    },
    handleOpenPairEdit(row) {
      this.pairFormMode = 'edit';
      this.pairFormData = {
        id: row.id,
        preDsId: row.preDsId,
        preDbName: row.preDbName || '',
        preSchemaName: row.preSchemaName || '',
        prodDsId: row.prodDsId,
        prodDbName: row.prodDbName,
        prodSchemaName: row.prodSchemaName || '',
        projectId: row.projectId || null,
        projectGroupId: row.projectGroupId || null,
        status: row.status,
        remark: row.remark || ''
      };
      this.preDbCandidates = [];
      this.prodDbCandidates = [];
      this.pairFormVisible = true;
    },
    async handlePairSubmit() {
      const valid = await this.$refs.pairForm.validate();
      if (!valid) {
        return;
      }
      this.pairSubmitLoading = true;
      try {
        const data = {
          projectId: this.pairFormData.projectId,
          projectGroupId: this.pairFormData.projectGroupId,
          remark: this.pairFormData.remark
        };
        let res;
        if (this.pairFormMode === 'create') {
          Object.assign(data, {
            preDsId: this.pairFormData.preDsId || null,
            preDbName: this.pairFormData.preDbName || null,
            preSchemaName: this.pairFormData.preSchemaName || '',
            prodDsId: this.pairFormData.prodDsId,
            prodDbName: this.pairFormData.prodDbName,
            prodSchemaName: this.pairFormData.prodSchemaName || ''
          });
          res = await this.$services.dbPairCreate({ data, msg: this.$t('cao-zuo-cheng-gong') });
        } else {
          Object.assign(data, { id: this.pairFormData.id, status: this.pairFormData.status });
          res = await this.$services.dbPairUpdate({ data, msg: this.$t('bao-cun-cheng-gong') });
        }
        if (res.success) {
          this.pairFormVisible = false;
          await this.loadPairList();
        }
      } finally {
        this.pairSubmitLoading = false;
      }
    },
    async handlePairDelete(row) {
      const res = await this.$services.dbPairDelete({
        data: { id: row.id },
        msg: this.$t('shan-chu-cheng-gong')
      });
      if (res.success) {
        await this.loadPairList();
      }
    },
    async loadPairList() {
      this.loading = true;
      const res = await this.$services.dbPairList({
        data: { keyword: this.searchKeyword }
      });
      this.loading = false;
      if (res.success && Array.isArray(res.data)) {
        this.pairList = res.data;
        this.setPairTableData();
      }
    },

    // ==================== DS dropdown & DB name candidates ====================

    async loadDsList() {
      this.dsLoading = true;
      const res = await this.$services.dmDataSourceListByCondition({
        data: { useVisibility: true }
      });
      this.dsLoading = false;
      if (res.success && Array.isArray(res.data)) {
        this.dsList = res.data;
      }
    },
    async handlePreDsChange(dsId) {
      this.preDbCandidates = [];
      if (!dsId) {
        return;
      }
      const ds = this.dsList.find((d) => d.id === dsId);
      if (!ds) {
        return;
      }
      await this.loadDbCandidates(ds, 'pre');
    },
    async handleProdDsChange(dsId) {
      this.prodDbCandidates = [];
      if (!dsId) {
        return;
      }
      const ds = this.dsList.find((d) => d.id === dsId);
      if (!ds) {
        return;
      }
      await this.loadDbCandidates(ds, 'prod');
    },
    async loadDbCandidates(ds, side) {
      if (!ds.dsEnvId) {
        return;
      }
      try {
        const res = await this.$services.dmBrowseListLevels({
          data: { levels: [ds.dsEnvId, ds.id] }
        });
        if (res.success && Array.isArray(res.data)) {
          const names = res.data.map((item) => item.objName).filter((n) => n);
          if (side === 'pre') {
            this.preDbCandidates = names;
          } else {
            this.prodDbCandidates = names;
          }
        } else {
          this.$Message.warning(this.$t('ku-ming-hou-xuan-jia-zai-shi-bai-ke-shou-dong-shu-ru'));
        }
      } catch (e) {
        this.$Message.warning(this.$t('ku-ming-hou-xuan-jia-zai-shi-bai-ke-shou-dong-shu-ru'));
      }
    }
  },
  async mounted() {
    await this.loadPairList();
    if (this.dsList.length === 0) {
      this.loadDsList();
    }
  }
};
</script>

<style lang="less" scoped>
.db-pair-page {
  height: 100%;
  display: flex;
  flex-direction: column;
}

.text-muted {
  color: var(--text-secondary);
  font-size: 13px;
}

.pair-hint {
  margin-bottom: 8px;
  color: var(--text-secondary);
  font-size: 13px;
}

.db-name-text {
  font-weight: 500;
}
</style>
