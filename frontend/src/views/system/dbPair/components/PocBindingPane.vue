<template>
  <div class="poc-binding-pane">
    <div class="page-shell__body table-list-layout">
      <div class="table-list">
        <div class="content">
          <div class="option border-radius-card">
            <div class="left"></div>
            <div class="right">
              <Button v-if="isAdmin" type="primary" icon="md-add" @click="openBindingModal()">
                {{ $t('poc-create-binding') }}
              </Button>
            </div>
          </div>

          <div class="poc-binding-hint">{{ $t('poc-binding-hint') }}</div>

          <div class="table-container">
            <Table :columns="bindingColumns" :data="bindings" size="small" :loading="loading" border stripe>
              <template #sourceSide="{ row }">
                {{ dsName(row.sourceDsId) }}
                <span v-if="dsEnvName(row.sourceDsId)" class="text-muted">（{{ dsEnvName(row.sourceDsId) }}）</span>
                <br />
                <span class="db-name-text">
                  {{ row.sourceDbName }}
                  <template v-if="row.sourceSchemaName">.{{ row.sourceSchemaName }}</template>
                </span>
              </template>
              <template #targetSide="{ row }">
                {{ dsName(row.targetDsId) }}
                <span v-if="dsEnvName(row.targetDsId)" class="text-muted">（{{ dsEnvName(row.targetDsId) }}）</span>
                <br />
                <span class="db-name-text">
                  {{ row.targetDbName }}
                  <template v-if="row.targetSchemaName">.{{ row.targetSchemaName }}</template>
                </span>
              </template>
              <template #status="{ row }">
                <Tag :color="row.status === 'ENABLED' ? 'success' : 'default'">
                  {{ row.status === 'ENABLED' ? $t('qi-yong') : $t('jin-yong') }}
                </Tag>
              </template>
              <template #action="{ row }">
                <template v-if="isAdmin">
                  <Button type="text" size="small" @click="openBindingModal(row)">{{ $t('bian-ji') }}</Button>
                  <Poptip
                    confirm
                    transfer
                    :cancel-text="$t('qu-xiao')"
                    :ok-text="$t('que-ding')"
                    :title="$t('poc-delete-binding-confirm')"
                    @on-ok="handleDeleteBinding(row)"
                  >
                    <Button type="text" size="small">{{ $t('shan-chu') }}</Button>
                  </Poptip>
                </template>
              </template>
            </Table>
          </div>
        </div>
      </div>
    </div>

    <CCModal
      v-model="bindingVisible"
      :mask-closable="false"
      :width="620"
      :title="bindingForm.id ? $t('poc-edit-binding') : $t('poc-create-binding')"
      @on-cancel="bindingVisible = false"
    >
      <Form :label-width="120">
        <FormItem :label="$t('poc-source-ds')" required>
          <Select v-model="bindingForm.sourceDsId" transfer filterable @on-change="handleBindingDsChange('source', $event)">
            <Option v-for="ds in dsList" :key="ds.id" :value="ds.id">{{ dsLabel(ds) }}</Option>
          </Select>
        </FormItem>
        <FormItem :label="$t('poc-source-db')" required>
          <AutoComplete v-model="bindingForm.sourceDbName" transfer filterable>
            <Option v-for="name in sourceDbCandidates" :key="name" :value="name">{{ name }}</Option>
          </AutoComplete>
        </FormItem>
        <FormItem :label="$t('poc-source-schema')">
          <Input v-model.trim="bindingForm.sourceSchemaName" :placeholder="$t('schema-ke-xuan-pg')" :maxlength="127" />
        </FormItem>
        <FormItem :label="$t('poc-target-ds')" required>
          <Select v-model="bindingForm.targetDsId" transfer filterable @on-change="handleBindingDsChange('target', $event)">
            <Option v-for="ds in dsList" :key="ds.id" :value="ds.id">{{ dsLabel(ds) }}</Option>
          </Select>
        </FormItem>
        <FormItem :label="$t('poc-target-db')" required>
          <AutoComplete v-model="bindingForm.targetDbName" transfer filterable>
            <Option v-for="name in targetDbCandidates" :key="name" :value="name">{{ name }}</Option>
          </AutoComplete>
        </FormItem>
        <FormItem :label="$t('poc-target-schema')">
          <Input v-model.trim="bindingForm.targetSchemaName" :placeholder="$t('schema-ke-xuan-pg')" :maxlength="127" />
        </FormItem>
        <FormItem :label="$t('zhuang-tai')">
          <Select v-model="bindingForm.status" transfer>
            <Option value="ENABLED">{{ $t('qi-yong') }}</Option>
            <Option value="DISABLED">{{ $t('jin-yong') }}</Option>
          </Select>
        </FormItem>
        <FormItem :label="$t('bei-zhu')">
          <Input v-model.trim="bindingForm.remark" type="textarea" :rows="2" :maxlength="512" />
        </FormItem>
      </Form>
      <template #footer>
        <Button @click="bindingVisible = false">{{ $t('qu-xiao') }}</Button>
        <Button type="primary" :loading="bindingSaving" @click="submitBinding">{{ $t('que-ding') }}</Button>
      </template>
    </CCModal>
  </div>
</template>

<script>
export default {
  name: 'PocBindingPane',
  data() {
    return {
      loading: false,
      bindings: [],
      dsList: [],
      bindingVisible: false,
      bindingSaving: false,
      bindingForm: {
        id: null,
        sourceDsId: null,
        sourceDbName: '',
        sourceSchemaName: '',
        targetDsId: null,
        targetDbName: '',
        targetSchemaName: '',
        status: 'ENABLED',
        remark: ''
      },
      sourceDbCandidates: [],
      targetDbCandidates: []
    };
  },
  computed: {
    isAdmin() {
      const user = this.$store.state.userInfo || {};
      return user.accountType === 'PRIMARY_ACCOUNT' || user.isMaintainer === true;
    },
    bindingColumns() {
      return [
        { title: this.$t('poc-source-db'), slot: 'sourceSide', minWidth: 220 },
        { title: this.$t('poc-target-db'), slot: 'targetSide', minWidth: 220 },
        { title: this.$t('zhuang-tai'), slot: 'status', width: 100 },
        { title: this.$t('bei-zhu'), key: 'remark', minWidth: 160, ellipsis: true, tooltip: true },
        { title: this.$t('cao-zuo'), slot: 'action', width: 150, fixed: 'right' }
      ];
    }
  },
  mounted() {
    this.loadBindings();
  },
  methods: {
    async loadBindings() {
      this.loading = true;
      try {
        const res = await this.$services.pocSyncBindings({ data: {} });
        this.bindings = res.data || [];
        this.ensureDsList().catch(() => {
          // datasource names are display-only; the table falls back to ids
        });
      } catch (e) {
        this.$Message.error(e.message || this.$t('poc-load-failed'));
      } finally {
        this.loading = false;
      }
    },
    dsLabel(ds) {
      return ds.instanceDesc || ds.instanceId || String(ds.id);
    },
    dsName(id) {
      const ds = this.dsList.find((d) => d.id === id);
      return ds ? this.dsLabel(ds) : String(id);
    },
    dsEnvName(id) {
      const ds = this.dsList.find((d) => d.id === id);
      return ds ? ds.dsEnvName : '';
    },
    async ensureDsList() {
      if (this.dsList.length) {
        return;
      }
      const res = await this.$services.dmDataSourceListByCondition({ data: { useVisibility: true } });
      this.dsList = res.success && Array.isArray(res.data) ? res.data : [];
    },
    async openBindingModal(row) {
      await this.ensureDsList();
      this.sourceDbCandidates = [];
      this.targetDbCandidates = [];
      if (row) {
        this.bindingForm = {
          id: row.id,
          sourceDsId: row.sourceDsId,
          sourceDbName: row.sourceDbName,
          sourceSchemaName: row.sourceSchemaName || '',
          targetDsId: row.targetDsId,
          targetDbName: row.targetDbName,
          targetSchemaName: row.targetSchemaName || '',
          status: row.status,
          remark: row.remark || ''
        };
        this.handleBindingDsChange('source', row.sourceDsId);
        this.handleBindingDsChange('target', row.targetDsId);
      } else {
        this.bindingForm = {
          id: null,
          sourceDsId: null,
          sourceDbName: '',
          sourceSchemaName: '',
          targetDsId: null,
          targetDbName: '',
          targetSchemaName: '',
          status: 'ENABLED',
          remark: ''
        };
      }
      this.bindingVisible = true;
    },
    async handleBindingDsChange(side, dsId) {
      if (side === 'source') {
        this.sourceDbCandidates = [];
      } else {
        this.targetDbCandidates = [];
      }
      if (!dsId) {
        return;
      }
      const ds = this.dsList.find((d) => d.id === dsId);
      if (!ds || !ds.dsEnvId) {
        return;
      }
      try {
        const res = await this.$services.dmBrowseListLevels({ data: { levels: [ds.dsEnvId, ds.id] } });
        const names = (res.data || []).map((item) => item.objName).filter((name) => name);
        if (side === 'source') {
          this.sourceDbCandidates = names;
        } else {
          this.targetDbCandidates = names;
        }
      } catch (e) {
        // database list is only a convenience; the name can still be typed
      }
    },
    async submitBinding() {
      const form = this.bindingForm;
      if (!form.sourceDsId || !form.sourceDbName || !form.targetDsId || !form.targetDbName) {
        this.$Message.warning(this.$t('poc-binding-required'));
        return;
      }
      this.bindingSaving = true;
      try {
        const api = form.id ? 'pocSyncBindingUpdate' : 'pocSyncBindingCreate';
        await this.$services[api]({ data: form });
        this.$Message.success(this.$t('poc-saved'));
        this.bindingVisible = false;
        await this.loadBindings();
      } catch (e) {
        this.$Message.error(e.message || this.$t('poc-load-failed'));
      } finally {
        this.bindingSaving = false;
      }
    },
    async handleDeleteBinding(row) {
      try {
        await this.$services.pocSyncBindingDelete({ data: { id: row.id } });
        this.$Message.success(this.$t('poc-saved'));
        await this.loadBindings();
      } catch (e) {
        this.$Message.error(e.message || this.$t('poc-load-failed'));
      }
    }
  }
};
</script>

<style lang="less" scoped>
.poc-binding-pane {
  height: 100%;
  display: flex;
  flex-direction: column;
}

.poc-binding-hint {
  margin-bottom: 8px;
  color: var(--text-secondary);
  font-size: 13px;
}

.text-muted {
  color: var(--text-secondary);
  font-size: 13px;
}

.db-name-text {
  font-weight: 500;
}
</style>
