<template>
  <div class="page-shell ops-defaults">
    <div class="page-shell__body">
      <div class="page-panel-body ops-defaults__panel">
        <Spin v-if="loading" fix />

        <Alert type="info" show-icon class="ops-defaults__intro">
          {{ $t('yun-wei-zhen-duan-mo-ren-xiang-shuo-ming') }}
        </Alert>

        <Form label-position="top" class="ops-defaults__form">
          <section class="page-section ops-defaults__section">
            <div class="page-section__title">{{ $t('man-sql') }}</div>
            <div class="ops-defaults__fields">
              <FormItem :label="$t('mo-ren-shu-ju-yuan')">
                <Select v-model="form.slowSqlDsId" filterable clearable transfer :placeholder="$t('yun-wei-zhen-duan-qing-xuan-ze')">
                  <Option v-for="ds in dsList" :key="ds.id" :value="ds.id" :label="dsLabel(ds)" />
                </Select>
              </FormItem>
              <FormItem :label="$t('mo-ren-shi-jian-fan-wei')">
                <Select v-model="form.slowSqlTimeRangeMinutes" clearable transfer :placeholder="$t('yun-wei-zhen-duan-qing-xuan-ze')">
                  <Option v-for="item in timeRanges" :key="item.value" :value="item.value">{{ $t(item.labelKey) }}</Option>
                </Select>
              </FormItem>
            </div>
          </section>

          <section class="page-section ops-defaults__section">
            <div class="page-section__title">{{ $t('hui-hua-guan-li') }}</div>
            <div class="ops-defaults__fields ops-defaults__fields--single">
              <FormItem :label="$t('mo-ren-shu-ju-yuan')">
                <Select v-model="form.sessionDsId" filterable clearable transfer :placeholder="$t('yun-wei-zhen-duan-qing-xuan-ze')">
                  <Option v-for="ds in dsList" :key="ds.id" :value="ds.id" :label="dsLabel(ds)" />
                </Select>
              </FormItem>
            </div>
          </section>

          <section class="page-section ops-defaults__section">
            <div class="page-section__title">{{ $t('suo-fen-xi') }}</div>
            <div class="ops-defaults__fields ops-defaults__fields--single">
              <FormItem :label="$t('mo-ren-shu-ju-yuan')">
                <Select v-model="form.lockAnalysisDsId" filterable clearable transfer :placeholder="$t('yun-wei-zhen-duan-qing-xuan-ze')">
                  <Option v-for="ds in dsList" :key="ds.id" :value="ds.id" :label="dsLabel(ds)" />
                </Select>
              </FormItem>
            </div>
          </section>

          <section class="page-section ops-defaults__section">
            <div class="page-section__title">{{ $t('kong-jian-zhan-yong') }}</div>
            <div class="ops-defaults__fields ops-defaults__fields--single">
              <FormItem :label="$t('mo-ren-shu-ju-yuan')">
                <Select v-model="form.spaceDsId" filterable clearable transfer :placeholder="$t('yun-wei-zhen-duan-qing-xuan-ze')">
                  <Option v-for="ds in dsList" :key="ds.id" :value="ds.id" :label="dsLabel(ds)" />
                </Select>
              </FormItem>
            </div>
          </section>
        </Form>
      </div>
    </div>

    <div class="page-shell__footer">
      <Button :disabled="!dirty || loading || saving" @click="resetDraft">{{ $t('qu-xiao') }}</Button>
      <Button type="primary" :loading="saving" :disabled="!dirty || loading" @click="handleSave">{{ $t('bao-cun') }}</Button>
    </div>
  </div>
</template>

<script>
const TIME_RANGES = [
  { value: 5, labelKey: '5-fen-zhong' },
  { value: 30, labelKey: '30-fen-zhong' },
  { value: 60, labelKey: '1-xiao-shi' },
  { value: 180, labelKey: '3-xiao-shi' },
  { value: 360, labelKey: '6-xiao-shi' },
  { value: 1440, labelKey: 'yi-tian' },
  { value: 4320, labelKey: 'man-sql-san-tian' },
  { value: 10080, labelKey: 'yi-zhou' }
];

function emptyForm() {
  return {
    slowSqlDsId: null,
    slowSqlTimeRangeMinutes: null,
    sessionDsId: null,
    lockAnalysisDsId: null,
    spaceDsId: null
  };
}

function normalizeForm(data) {
  const form = emptyForm();
  Object.keys(form).forEach((key) => {
    const value = data && data[key];
    form[key] = value === undefined ? null : value;
  });
  return form;
}

export default {
  name: 'OpsDiagnosticsDefaults',
  data() {
    return {
      loading: false,
      saving: false,
      dsList: [],
      timeRanges: TIME_RANGES,
      originalForm: emptyForm(),
      form: emptyForm()
    };
  },
  computed: {
    dirty() {
      return JSON.stringify(this.form) !== JSON.stringify(this.originalForm);
    }
  },
  mounted() {
    this.loadAll();
  },
  methods: {
    async loadAll() {
      this.loading = true;
      try {
        const [dsRes, defaultRes] = await Promise.all([
          this.$services.dmDataSourceListByCondition({ data: { useVisibility: true } }),
          this.$services.dmOpsDefaultsGet()
        ]);
        this.dsList = Array.isArray(dsRes.data) ? dsRes.data : [];
        this.originalForm = normalizeForm(defaultRes.data);
        this.form = normalizeForm(defaultRes.data);
      } finally {
        this.loading = false;
      }
    },
    resetDraft() {
      this.form = { ...this.originalForm };
    },
    dsLabel(ds) {
      return ds.instanceDesc ? `${ds.instanceId}（${ds.instanceDesc}）` : ds.instanceId;
    },
    async handleSave() {
      this.saving = true;
      try {
        await this.$services.dmOpsDefaultsSave({ data: { ...this.form } });
        this.originalForm = { ...this.form };
        this.$Message.success(this.$t('bao-cun-cheng-gong'));
      } finally {
        this.saving = false;
      }
    }
  }
};
</script>

<style lang="less" scoped>
.ops-defaults__panel {
  display: flex;
  flex-direction: column;
  gap: 24px;
}
.ops-defaults__intro {
  margin: 0;
}
.ops-defaults__form {
  display: flex;
  flex-direction: column;
  gap: 32px;
}
.ops-defaults__fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 320px));
  gap: 24px;
  margin-top: 16px;
}
.ops-defaults__fields--single {
  grid-template-columns: minmax(0, 320px);
}

@media (max-width: 767px) {
  .ops-defaults__fields {
    grid-template-columns: minmax(0, 1fr);
    gap: 16px;
  }
}
</style>
