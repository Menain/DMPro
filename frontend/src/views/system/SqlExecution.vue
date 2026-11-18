<template>
  <div class="page-shell sql-execution">
    <div class="page-shell__body">
      <div class="page-panel-body sql-execution__content">
        <section class="page-section">
          <h2 class="page-section__title">{{ $t('sql-exec-concurrency') }}</h2>
          <p class="sql-execution__help">{{ $t('sql-exec-scope') }}</p>
          <div class="sql-execution__settings">
            <div class="sql-execution__field">
              <div class="sql-execution__field-row">
                <label for="sql-execution-concurrency">{{ $t('sql-exec-limit') }}</label>
                <InputNumber
                  id="sql-execution-concurrency"
                  v-model="draft"
                  :min="minConcurrency"
                  :max="maxConcurrency"
                  :precision="0"
                  :disabled="!loaded || saving"
                  :aria-label="$t('sql-exec-limit')"
                  aria-describedby="sql-execution-concurrency-help sql-execution-session-help"
                />
              </div>
              <p id="sql-execution-concurrency-help" class="sql-execution__help">{{ $t('sql-exec-apply-help') }}</p>
              <p id="sql-execution-session-help" class="sql-execution__help">{{ $t('sql-exec-session-help') }}</p>
            </div>
            <div class="sql-execution__field">
              <div class="sql-execution__field-row">
                <label for="sql-execution-queue">{{ $t('sql-exec-queue-limit') }}</label>
                <InputNumber
                  id="sql-execution-queue"
                  v-model="queueDraft"
                  :min="minQueueCapacity"
                  :max="maxQueueCapacity"
                  :precision="0"
                  :disabled="!loaded || saving"
                  :aria-label="$t('sql-exec-queue-limit')"
                  aria-describedby="sql-execution-queue-help"
                />
              </div>
              <p id="sql-execution-queue-help" class="sql-execution__help">{{ $t('sql-exec-queue-help') }}</p>
            </div>
            <div class="sql-execution__field">
              <div class="sql-execution__field-row">
                <label for="ghost-execution-concurrency">{{ $t('sql-exec-ghost-limit') }}</label>
                <InputNumber
                  id="ghost-execution-concurrency"
                  v-model="ghostDraft"
                  :min="minGhostConcurrency"
                  :max="maxGhostConcurrency"
                  :precision="0"
                  :disabled="!loaded || saving"
                  :aria-label="$t('sql-exec-ghost-limit')"
                  aria-describedby="ghost-execution-concurrency-help"
                />
              </div>
              <p id="ghost-execution-concurrency-help" class="sql-execution__help">{{ $t('sql-exec-ghost-help') }}</p>
            </div>
            <div class="sql-execution__actions">
              <Button type="primary" :loading="saving" :disabled="loading || !validDraft || !dirty" @click="save">
                {{ $t('bao-cun') }}
              </Button>
            </div>
          </div>
        </section>

        <section class="page-section">
          <div class="sql-execution__toolbar">
            <h2 class="page-section__title">{{ $t('sql-exec-workers') }}</h2>
            <div class="sql-execution__actions">
              <span v-if="updatedAt" class="sql-execution__help">{{ $t('sql-exec-updated', [time(updatedAt)]) }}</span>
              <Button :loading="loading" :disabled="saving" @click="refresh">{{ $t('shua-xin') }}</Button>
            </div>
          </div>
          <p class="sql-execution__help">{{ $t('sql-exec-metrics-help') }}</p>
          <p v-if="overviewFailed" role="alert" class="sql-execution__error">{{ $t('sql-exec-refresh-failed') }}</p>
          <div class="sql-execution__table">
            <Table :columns="workerColumns" :data="workerRows" :loading="loading" :no-data-text="$t('sql-exec-no-workers')" />
          </div>
          <h3 class="sql-execution__subheading">{{ $t('sql-exec-datasource-queues') }}</h3>
          <div class="sql-execution__table">
            <Table :columns="queueColumns" :data="queueRows" :no-data-text="$t('sql-exec-no-queued-jobs')" />
          </div>
        </section>

        <section class="page-section">
          <h2 class="page-section__title">{{ $t('sql-exec-database-load') }}</h2>
          <p class="sql-execution__help">{{ $t('sql-exec-database-help') }}</p>
          <div class="sql-execution__actions">
            <Select
              v-model="dsId"
              filterable
              clearable
              class="sql-execution__select"
              :placeholder="$t('sql-exec-select-datasource')"
              @on-change="selectDatasource"
            >
              <Option v-for="ds in datasources" :key="ds.id" :value="ds.id">
                {{ $t('sql-exec-datasource-label', [ds.name || ds.instanceId, ds.type]) }}
              </Option>
            </Select>
            <Button :loading="loadLoading" :disabled="!dsId || loadLoading" @click="fetchDatabaseLoad">{{ $t('shua-xin') }}</Button>
          </div>
          <p v-if="databaseLoad" class="sql-execution__help" role="status">
            {{ $t('sql-exec-sample-label', [$t(`sql-exec-load-${databaseLoad.status.toLowerCase()}`), time(databaseLoad.sampledAt)]) }}
          </p>
          <dl v-if="databaseLoad && databaseLoad.status === 'AVAILABLE'" class="sql-execution__metrics">
            <div>
              <dt>{{ $t('sql-exec-connections') }}</dt>
              <dd>{{ metric(databaseLoad.connections) }}</dd>
            </div>
            <div>
              <dt>{{ $t('sql-exec-active-sessions') }}</dt>
              <dd>{{ metric(databaseLoad.activeSessions) }}</dd>
            </div>
            <div>
              <dt>{{ $t('sql-exec-max-connections') }}</dt>
              <dd>{{ metric(databaseLoad.maxConnections) }}</dd>
            </div>
          </dl>
        </section>
      </div>
    </div>
  </div>
</template>

<script>
export default {
  name: 'SqlExecution',
  data() {
    return {
      configured: null,
      draft: null,
      minConcurrency: 1,
      maxConcurrency: 2147483647,
      configuredGhost: null,
      ghostDraft: null,
      minGhostConcurrency: 1,
      maxGhostConcurrency: 200,
      configuredQueue: null,
      queueDraft: null,
      minQueueCapacity: 1,
      maxQueueCapacity: 10000,
      loaded: false,
      loading: false,
      saving: false,
      overviewFailed: false,
      updatedAt: null,
      workers: [],
      datasources: [],
      dsId: null,
      databaseLoad: null,
      loadLoading: false,
      loadRequest: 0,
      disposed: false,
      refreshTimer: null
    };
  },
  computed: {
    validDraft() {
      return (
        this.loaded &&
        Number.isInteger(this.draft) &&
        this.draft >= this.minConcurrency &&
        this.draft <= this.maxConcurrency &&
        Number.isInteger(this.queueDraft) &&
        this.queueDraft >= this.minQueueCapacity &&
        this.queueDraft <= this.maxQueueCapacity &&
        Number.isInteger(this.ghostDraft) &&
        this.ghostDraft >= this.minGhostConcurrency &&
        this.ghostDraft <= this.maxGhostConcurrency
      );
    },
    dirty() {
      return this.draft !== this.configured || this.queueDraft !== this.configuredQueue || this.ghostDraft !== this.configuredGhost;
    },
    workerColumns() {
      return [
        { title: this.$t('sql-exec-worker'), key: 'name', minWidth: 160 },
        { title: this.$t('zhuang-tai'), key: 'status', minWidth: 120 },
        { title: this.$t('sql-exec-applied-limit'), key: 'concurrency', minWidth: 110 },
        { title: this.$t('sql-exec-running'), key: 'running', minWidth: 90 },
        { title: this.$t('sql-exec-queued'), key: 'queued', minWidth: 90 },
        { title: this.$t('sql-exec-capacity'), key: 'queueCapacity', minWidth: 100 },
        { title: this.$t('sql-exec-completed'), key: 'completed', minWidth: 110 },
        { title: this.$t('sql-exec-rejected'), key: 'rejected', minWidth: 110 },
        { title: this.$t('sql-exec-config-synced'), key: 'configSyncedAt', minWidth: 180 }
      ];
    },
    workerRows() {
      return this.workers.map((worker) => {
        const row = { name: worker.name || worker.workerSeqNumber, status: this.$t('sql-exec-unavailable') };
        ['concurrency', 'running', 'queued', 'queueCapacity', 'completed', 'rejected'].forEach((key) => {
          row[key] = this.metric(worker.stats?.[key]);
        });
        row.configSyncedAt = this.time(worker.stats?.configSyncedAt);
        if (worker.available && worker.stats) {
          row.status = this.$t('sql-exec-online');
          if (worker.stats.concurrency !== this.configured || worker.stats.queueCapacity !== this.configuredQueue || !worker.stats.configSyncedAt) {
            row.status = this.$t('sql-exec-pending-config');
          }
        }
        return row;
      });
    },
    queueColumns() {
      return [
        { title: this.$t('sql-exec-worker'), key: 'worker', minWidth: 160 },
        { title: this.$t('sql-exec-datasource'), key: 'datasource', minWidth: 200 },
        { title: this.$t('sql-exec-running'), key: 'running', minWidth: 100 },
        { title: this.$t('sql-exec-queued'), key: 'queued', minWidth: 100 }
      ];
    },
    queueRows() {
      const names = new Map(this.datasources.map((ds) => [ds.id, ds.name || ds.instanceId]));
      return this.workers.flatMap((worker) =>
        (worker.stats?.databases || []).map((db) => ({
          worker: worker.name || worker.workerSeqNumber,
          datasource: names.get(db.dsId) || String(db.dsId),
          running: db.running,
          queued: db.queued
        }))
      );
    }
  },
  mounted() {
    this.refresh();
  },
  beforeUnmount() {
    this.disposed = true;
    this.loadRequest += 1;
    clearTimeout(this.refreshTimer);
  },
  methods: {
    metric(value) {
      if (value === null || value === undefined) return '—';
      return value;
    },
    time(value) {
      if (!value) return '—';
      return new Date(value).toLocaleString();
    },
    async refresh() {
      if (this.loading || this.saving || this.disposed) return;
      clearTimeout(this.refreshTimer);
      this.loading = true;
      try {
        const response = await this.$services.sqlExecutionOverview({ modal: false });
        if (this.disposed) return;
        this.overviewFailed = !response.success;
        if (!response.success) return;
        const data = response.data;
        if (!this.loaded || this.draft === this.configured) this.draft = data.concurrency;
        if (!this.loaded || this.queueDraft === this.configuredQueue) this.queueDraft = data.queueCapacity;
        if (!this.loaded || this.ghostDraft === this.configuredGhost) this.ghostDraft = data.ghostConcurrency;
        this.configuredGhost = data.ghostConcurrency;
        this.minGhostConcurrency = data.minGhostConcurrency;
        this.maxGhostConcurrency = data.maxGhostConcurrency;
        this.configured = data.concurrency;
        this.configuredQueue = data.queueCapacity;
        this.minConcurrency = data.minConcurrency;
        this.maxConcurrency = data.maxConcurrency;
        this.minQueueCapacity = data.minQueueCapacity;
        this.maxQueueCapacity = data.maxQueueCapacity;
        this.workers = data.workers;
        this.datasources = data.datasources;
        this.updatedAt = Date.now();
        this.loaded = true;
      } catch (error) {
        this.overviewFailed = true;
      } finally {
        this.loading = false;
        if (!this.disposed) this.refreshTimer = setTimeout(() => this.refresh(), 15000);
      }
    },
    async save() {
      if (!this.validDraft || this.saving || this.loading) return;
      this.saving = true;
      try {
        const response = await this.$services.sqlExecutionConfigure({
          data: { concurrency: this.draft, queueCapacity: this.queueDraft, ghostConcurrency: this.ghostDraft }
        });
        if (response.success && !this.disposed) {
          this.$Message.success(this.$t('pei-zhi-yi-xiu-gai-cheng-gong'));
        }
      } finally {
        this.saving = false;
        await this.refresh();
      }
    },
    selectDatasource() {
      this.loadRequest += 1;
      this.databaseLoad = null;
      this.loadLoading = false;
      if (this.dsId) this.fetchDatabaseLoad();
    },
    async fetchDatabaseLoad() {
      if (!this.dsId || this.loadLoading || this.disposed) return;
      const request = ++this.loadRequest;
      const dsId = this.dsId;
      this.loadLoading = true;
      this.databaseLoad = null;
      try {
        const response = await this.$services.sqlExecutionDatabaseLoad({ data: { dsId }, modal: false });
        if (this.disposed || request !== this.loadRequest) return;
        if (response.success) this.databaseLoad = response.data;
        else this.databaseLoad = { status: 'UNAVAILABLE', sampledAt: Date.now() };
      } catch (error) {
        if (!this.disposed && request === this.loadRequest) this.databaseLoad = { status: 'UNAVAILABLE', sampledAt: Date.now() };
      } finally {
        if (request === this.loadRequest) this.loadLoading = false;
      }
    }
  }
};
</script>

<style scoped lang="less">
.sql-execution {
  :deep(.ivu-btn-primary:not([disabled])) {
    background: var(--text-primary) !important;
    border-color: var(--text-primary) !important;
    color: var(--bg-primary) !important;
    span {
      color: var(--bg-primary) !important;
    }
  }
  &__content {
    display: flex;
    flex-direction: column;
    gap: 32px;
    padding: 16px 24px;
  }
  &__settings {
    display: flex;
    flex-direction: column;
    gap: 24px;
    max-width: 760px;
  }
  &__field-row {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px 16px;
    label {
      color: var(--text-primary);
      font-size: 14px;
      font-weight: 500;
    }
    :deep(.ivu-input-number) {
      width: 160px;
      max-width: 100%;
    }
  }
  &__field &__help {
    margin: 8px 0 0;
  }
  &__help {
    color: var(--text-secondary);
    font-size: 13px;
    line-height: 1.6;
    margin: 8px 0 16px;
  }
  &__toolbar,
  &__actions {
    display: flex;
    align-items: center;
    gap: 8px;
    flex-wrap: wrap;
  }
  &__toolbar {
    justify-content: space-between;
    gap: 16px;
  }
  &__toolbar &__help {
    margin: 0;
  }
  &__select {
    width: 400px;
    max-width: 100%;
  }
  &__table {
    overflow-x: auto;
  }
  &__subheading {
    font-size: 14px;
    font-weight: 500;
    margin: 24px 0 16px;
  }
  &__metrics {
    display: flex;
    flex-wrap: wrap;
    gap: 32px;
    margin: 16px 0 0;
  }
  &__metrics dt {
    color: var(--text-secondary);
  }
  &__metrics dd {
    font-size: 24px;
    font-weight: 400;
    margin: 8px 0 0;
  }
  &__error {
    color: var(--error-color);
  }
  @media (max-width: 767px) {
    &__content {
      padding: 16px;
    }
  }
}
</style>
