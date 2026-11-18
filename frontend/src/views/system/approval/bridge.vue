<template>
  <div class="page-shell bridge-settings">
    <div class="page-shell__body">
      <div class="page-panel-body bridge-settings__panel">
        <Spin v-if="loading" fix />
        <Form v-if="loaded" ref="bridgeForm" :model="draft" :rules="rules" label-position="top" class="bridge-settings__form">
          <section class="page-section">
            <div class="page-section__title">{{ $t('ding-qiao-biao-ti') }}</div>
            <p class="bridge-settings__hint">{{ $t('ding-qiao-kuai-ti-shi') }}</p>
            <div class="bridge-settings__fields">
              <FormItem :label="$t('ding-qiao-fu-wu-di-zhi')" prop="dingBridgeBaseUrl">
                <PreferenceSettingField
                  :field="fields.dingBridgeBaseUrl"
                  :model-value="draft.dingBridgeBaseUrl"
                  @update:model-value="setValue('dingBridgeBaseUrl', $event)"
                />
                <p class="bridge-settings__help">{{ $t('ding-qiao-fu-wu-di-zhi-ti-shi') }}</p>
              </FormItem>
              <FormItem :label="$t('ding-qiao-gong-wang-di-zhi')" prop="dingBridgePublicBaseUrl">
                <PreferenceSettingField
                  :field="fields.dingBridgePublicBaseUrl"
                  :model-value="draft.dingBridgePublicBaseUrl"
                  @update:model-value="setValue('dingBridgePublicBaseUrl', $event)"
                />
                <p class="bridge-settings__help">{{ $t('ding-qiao-gong-wang-di-zhi-ti-shi') }}</p>
              </FormItem>
              <FormItem :label="$t('ding-qiao-ren-zheng-ling-pai')" prop="dingBridgeAuthToken">
                <PreferenceSettingField
                  :field="fields.dingBridgeAuthToken"
                  :model-value="draft.dingBridgeAuthToken"
                  :configured="tokenConfigured"
                  @update:model-value="setValue('dingBridgeAuthToken', $event)"
                />
                <p class="bridge-settings__help">{{ $t('ding-qiao-ren-zheng-ling-pai-ti-shi') }}</p>
              </FormItem>
              <FormItem :label="$t('ding-qiao-chao-shi')" prop="dingBridgeTimeoutMs">
                <PreferenceSettingField
                  :field="fields.dingBridgeTimeoutMs"
                  :model-value="draft.dingBridgeTimeoutMs"
                  @update:model-value="setValue('dingBridgeTimeoutMs', $event)"
                />
              </FormItem>
              <FormItem :label="$t('ding-qiao-chu-zhan-kai-guan')" prop="dingBridgeOutboundEnable">
                <PreferenceSettingField
                  :field="fields.dingBridgeOutboundEnable"
                  :model-value="draft.dingBridgeOutboundEnable"
                  @update:model-value="setValue('dingBridgeOutboundEnable', $event)"
                />
                <p class="bridge-settings__help">{{ $t('ding-qiao-chu-zhan-kai-guan-ti-shi') }}</p>
              </FormItem>
            </div>
          </section>
          <section class="page-section">
            <div class="page-section__title">{{ $t('ding-oa-ledger-title') }}</div>
            <p class="bridge-settings__hint">{{ $t('ding-oa-ledger-hint') }}</p>
            <div class="bridge-settings__fields">
              <FormItem :label="$t('ding-oa-ledger-secret')" prop="dingOaLedgerApiSecret">
                <PreferenceSettingField
                  :field="fields.dingOaLedgerApiSecret"
                  :model-value="draft.dingOaLedgerApiSecret"
                  :configured="ledgerSecretConfigured"
                  @update:model-value="setValue('dingOaLedgerApiSecret', $event)"
                />
                <p class="bridge-settings__help">{{ $t('ding-oa-ledger-secret-help') }}</p>
              </FormItem>
              <FormItem :label="$t('ding-oa-ledger-account')" prop="dingOaLedgerAccessKey">
                <PreferenceSettingField
                  :field="fields.dingOaLedgerAccessKey"
                  :model-value="draft.dingOaLedgerAccessKey"
                  @update:model-value="setValue('dingOaLedgerAccessKey', $event)"
                />
                <p class="bridge-settings__help">{{ $t('ding-oa-ledger-account-help') }}</p>
              </FormItem>
            </div>
          </section>
          <div class="bridge-settings__actions">
            <Button :loading="restoring" :disabled="loading || saving" @click="confirmRestore">{{ $t('fen-pi-hui-fu-mo-ren') }}</Button>
            <Button :disabled="!dirty || loading || saving || restoring" @click="resetDraft">{{ $t('qu-xiao') }}</Button>
            <Button type="primary" :loading="saving" :disabled="!dirty || loading || restoring" @click="save">{{ $t('bao-cun') }}</Button>
          </div>
        </Form>
        <div v-else-if="!loading" class="bridge-settings__empty">{{ $t('preference-load-failed') }}</div>
      </div>
    </div>
  </div>
</template>

<script>
import PreferenceSettingField from '@/views/system/PreferenceSettingField';

const KEYS = [
  'dingBridgeBaseUrl',
  'dingBridgePublicBaseUrl',
  'dingBridgeAuthToken',
  'dingBridgeTimeoutMs',
  'dingBridgeOutboundEnable',
  'dingOaLedgerApiSecret',
  'dingOaLedgerAccessKey'
];
const DEFAULTS = {
  dingBridgeBaseUrl: '',
  dingBridgePublicBaseUrl: '',
  dingBridgeAuthToken: '',
  dingBridgeTimeoutMs: 10000,
  dingBridgeOutboundEnable: false,
  dingOaLedgerApiSecret: '',
  dingOaLedgerAccessKey: ''
};
const LABELS = {
  dingBridgeBaseUrl: 'ding-qiao-fu-wu-di-zhi',
  dingBridgePublicBaseUrl: 'ding-qiao-gong-wang-di-zhi',
  dingBridgeAuthToken: 'ding-qiao-ren-zheng-ling-pai',
  dingBridgeTimeoutMs: 'ding-qiao-chao-shi',
  dingBridgeOutboundEnable: 'ding-qiao-chu-zhan-kai-guan',
  dingOaLedgerApiSecret: 'ding-oa-ledger-secret',
  dingOaLedgerAccessKey: 'ding-oa-ledger-account'
};
const FIELDS = {
  dingBridgeBaseUrl: { key: 'dingBridgeBaseUrl', widget: 'text', labelKey: LABELS.dingBridgeBaseUrl },
  dingBridgePublicBaseUrl: { key: 'dingBridgePublicBaseUrl', widget: 'text', labelKey: LABELS.dingBridgePublicBaseUrl },
  dingBridgeAuthToken: { key: 'dingBridgeAuthToken', widget: 'password', labelKey: LABELS.dingBridgeAuthToken },
  dingBridgeTimeoutMs: {
    key: 'dingBridgeTimeoutMs',
    widget: 'number',
    labelKey: LABELS.dingBridgeTimeoutMs,
    min: 1000,
    max: 60000,
    unitKey: 'fen-pi-dan-wei-hao-miao'
  },
  dingBridgeOutboundEnable: { key: 'dingBridgeOutboundEnable', widget: 'switch', labelKey: LABELS.dingBridgeOutboundEnable },
  dingOaLedgerApiSecret: { key: 'dingOaLedgerApiSecret', widget: 'password', labelKey: LABELS.dingOaLedgerApiSecret },
  dingOaLedgerAccessKey: { key: 'dingOaLedgerAccessKey', widget: 'text', labelKey: LABELS.dingOaLedgerAccessKey }
};

function configValue(meta, fallback) {
  if (!meta) return fallback;
  if (meta.configValue !== undefined && meta.configValue !== null) return meta.configValue;
  if (meta.defaultValue !== undefined && meta.defaultValue !== null) return meta.defaultValue;
  return fallback;
}

export default {
  name: 'DingBridgeSettings',
  components: { PreferenceSettingField },
  data() {
    return {
      loading: false,
      loaded: false,
      saving: false,
      restoring: false,
      configMeta: {},
      original: { ...DEFAULTS },
      draft: { ...DEFAULTS },
      fields: FIELDS
    };
  },
  computed: {
    dirty() {
      return this.loaded && KEYS.some((key) => this.draft[key] !== this.original[key]);
    },
    tokenConfigured() {
      const meta = this.configMeta.dingBridgeAuthToken;
      return Boolean(meta && meta.secret && meta.configured);
    },
    ledgerSecretConfigured() {
      const meta = this.configMeta.dingOaLedgerApiSecret;
      return Boolean(meta && meta.secret && meta.configured);
    },
    rules() {
      return {
        dingBridgePublicBaseUrl: [
          {
            trigger: 'blur',
            validator: (rule, value, callback) => {
              if (value && !/^https:\/\/[^/?#]+\/?$/.test(String(value).trim())) {
                callback(new Error(this.$t('ding-qiao-gong-wang-di-zhi-cuo-wu')));
                return;
              }
              callback();
            }
          }
        ],
        dingBridgeTimeoutMs: [
          {
            trigger: 'change',
            validator: (rule, value, callback) => {
              if (!Number.isInteger(value) || value < 1000 || value > 60000) {
                callback(new Error(this.$t('preference-validation-range', [1000, 60000])));
                return;
              }
              callback();
            }
          }
        ]
      };
    }
  },
  mounted() {
    window.addEventListener('beforeunload', this.handleBeforeUnload);
    this.load();
  },
  beforeUnmount() {
    window.removeEventListener('beforeunload', this.handleBeforeUnload);
  },
  beforeRouteLeave(to, from, next) {
    if (!this.dirty) {
      next();
      return;
    }
    this.$Modal.confirm({
      title: this.$t('preference-unsaved-title'),
      content: this.$t('wu-suo-wei-bao-cun-ti-shi'),
      okText: this.$t('preference-discard-and-continue'),
      cancelText: this.$t('qu-xiao'),
      onOk: () => next(),
      onCancel: () => next(false)
    });
  },
  methods: {
    async load() {
      this.loading = true;
      try {
        const res = await this.$services.rdpUserConfigGetCurrUserConfigs();
        if (!res.success) return;
        const byName = Object.fromEntries((res.data || []).map((entry) => [entry.configName, entry]));
        this.configMeta = Object.fromEntries(KEYS.map((key) => [key, byName[key] || null]));
        const values = {
          dingBridgeBaseUrl: String(configValue(byName.dingBridgeBaseUrl, '')),
          dingBridgePublicBaseUrl: String(configValue(byName.dingBridgePublicBaseUrl, '')),
          dingBridgeAuthToken: '',
          dingOaLedgerApiSecret: '',
          dingOaLedgerAccessKey: String(configValue(byName.dingOaLedgerAccessKey, '')),
          dingBridgeTimeoutMs: Number(configValue(byName.dingBridgeTimeoutMs, DEFAULTS.dingBridgeTimeoutMs)) || DEFAULTS.dingBridgeTimeoutMs,
          dingBridgeOutboundEnable: String(configValue(byName.dingBridgeOutboundEnable, 'false')).toLowerCase() === 'true'
        };
        this.original = values;
        this.draft = { ...values };
        this.loaded = true;
        await this.$nextTick();
        this.$refs.bridgeForm?.clearValidate?.();
      } finally {
        this.loading = false;
      }
    },
    setValue(key, value) {
      this.draft[key] = value;
    },
    resetDraft() {
      this.draft = { ...this.original };
      this.$nextTick(() => this.$refs.bridgeForm?.clearValidate?.());
    },
    upsertData(key, value) {
      const meta = this.configMeta[key];
      if (meta && !meta.needCreated) return { updateConfigs: { [key]: value }, needCreateConfigs: {} };
      return { updateConfigs: {}, needCreateConfigs: { [key]: value } };
    },
    async upsert(writes) {
      let failed = false;
      for (const { key, value } of writes) {
        const res = await this.$services.rdpUserConfigUpsertUserConfigs({ data: this.upsertData(key, value), modal: false });
        if (!res.success) {
          failed = true;
          this.$Message.error({
            content: this.$t('wu-suo-bao-cun-shi-bai-xiang', [this.$t(LABELS[key]), res.msg || this.$t('cao-zuo-shi-bai')]),
            duration: 5
          });
        }
      }
      if (!failed) this.$Message.success(this.$t('pei-zhi-yi-xiu-gai-cheng-gong'));
      await this.load();
    },
    async save() {
      if (!this.dirty || this.saving || this.restoring) return;
      if (!(await this.$refs.bridgeForm.validate())) return;
      this.saving = true;
      try {
        await this.upsert(
          KEYS.filter((key) => this.draft[key] !== this.original[key]).map((key) => ({ key, value: String(this.draft[key]).trim() }))
        );
      } finally {
        this.saving = false;
      }
    },
    confirmRestore() {
      let content = this.$t('ding-qiao-hui-fu-mo-ren-ti-shi');
      if (this.dirty) content += ' ' + this.$t('fen-pi-hui-fu-mo-ren-diu-qi');
      this.$Modal.confirm({
        title: this.$t('fen-pi-hui-fu-mo-ren-que-ren'),
        content,
        okText: this.$t('que-ren'),
        cancelText: this.$t('qu-xiao'),
        onOk: () => this.restore()
      });
    },
    async restore() {
      this.restoring = true;
      try {
        await this.upsert(KEYS.map((key) => ({ key, value: '' })));
      } finally {
        this.restoring = false;
      }
    },
    handleBeforeUnload(event) {
      if (!this.dirty) return;
      event.preventDefault();
      event.returnValue = '';
    }
  }
};
</script>

<style lang="less" scoped>
.bridge-settings {
  &.page-shell {
    height: 100%;
  }
  .page-shell__body {
    position: relative;
  }
  .page-panel-body {
    padding: 16px 24px;
  }
  &__panel {
    min-height: 100%;
  }
  &__form {
    display: flex;
    flex-direction: column;
    gap: 32px;
    max-width: 760px;
  }
  .page-section__title {
    position: relative;
    margin-bottom: 16px;
    padding-left: 11px;
    color: var(--text-primary);
    font-size: 16px;
    font-weight: 500;
    line-height: 1.5;
  }
  .page-section__title::before {
    position: absolute;
    top: 5px;
    bottom: 5px;
    left: 0;
    width: 3px;
    border-radius: 2px;
    background: var(--primary-color);
    content: '';
  }
  &__fields {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 8px;
    padding-left: 11px;
  }
  &__hint,
  &__help {
    color: var(--text-tertiary);
    line-height: 1.5;
  }
  &__hint {
    margin: 0 0 16px;
    padding-left: 11px;
    font-size: 13px;
  }
  &__help {
    margin-top: 7px;
    font-size: 12px;
  }
  &__actions {
    display: flex;
    gap: 8px;
    padding-left: 11px;
  }
  :deep(.ivu-form-item) {
    min-width: 0;
    margin-bottom: 16px;
  }
  :deep(.ivu-form-item-label) {
    padding-bottom: 8px;
    color: var(--text-primary);
    font-size: 14px;
    font-weight: 500;
  }
  &__empty {
    padding: 48px 0;
    color: var(--text-tertiary);
    text-align: center;
  }
  @media (max-width: 767px) {
    .page-panel-body {
      padding: 16px;
    }
    &__actions {
      flex-wrap: wrap;
    }
  }
}
</style>
