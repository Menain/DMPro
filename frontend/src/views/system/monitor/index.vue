<template>
  <div class="page-shell platform-monitor">
    <div class="page-shell__body">
      <div class="page-panel-body platform-monitor__content">
        <section class="page-section">
          <div class="platform-monitor__toolbar">
            <h2 class="page-section__title">{{ $t('platform-monitor-title') }}</h2>
            <div class="platform-monitor__toolbar-actions">
              <span v-if="generatedAt" class="platform-monitor__help">{{ $t('platform-monitor-updated', [generatedAt]) }}</span>
              <Button :loading="loading" @click="refresh">{{ $t('shua-xin') }}</Button>
            </div>
          </div>
          <p v-if="refreshFailed" role="alert" class="platform-monitor__error">{{ $t('platform-monitor-refresh-failed') }}</p>
          <dl class="platform-monitor__tiles">
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-data-sources') }}</dt>
              <dd>{{ metric(data.dataSources.total) }}</dd>
              <span class="platform-monitor__help">
                {{ $t('monitor-ds-summary', [metric(data.dataSources.normal), metric(data.dataSources.abnormal)]) }}
              </span>
            </div>
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-connections') }}</dt>
              <dd>{{ metric(data.connections.total) }}</dd>
            </div>
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-login-users') }}</dt>
              <dd>{{ metric(data.logins.usersToday) }}</dd>
              <span class="platform-monitor__help">
                {{ $t('monitor-login-summary', [metric(data.logins.countToday), metric(data.logins.failToday)]) }}
              </span>
            </div>
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-running-stmts') }}</dt>
              <dd>{{ metric(data.execution.runningStmtsTotal) }}</dd>
            </div>
          </dl>
        </section>

        <section class="page-section">
          <h2 class="page-section__title">{{ $t('monitor-today-sql') }}</h2>
          <dl class="platform-monitor__tiles">
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-sql-total') }}</dt>
              <dd>{{ metric(data.todaySql.total) }}</dd>
            </div>
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-sql-success') }}</dt>
              <dd>{{ metric(data.todaySql.success) }}</dd>
            </div>
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-sql-failed') }}</dt>
              <dd>{{ metric(data.todaySql.failed) }}</dd>
            </div>
          </dl>

          <h3 class="platform-monitor__subheading">{{ $t('monitor-sql-by-type') }}</h3>
          <div class="platform-monitor__table">
            <Table :columns="typeColumns" :data="typeRows" :no-data-text="$t('monitor-no-data')" />
          </div>

          <h3 class="platform-monitor__subheading">{{ $t('monitor-sql-by-env') }}</h3>
          <div class="platform-monitor__table">
            <Table :columns="envColumns" :data="data.todaySql.byEnv" :no-data-text="$t('monitor-no-data')" />
          </div>
        </section>

        <section class="page-section">
          <h2 class="page-section__title">{{ $t('monitor-execution') }}</h2>
          <dl class="platform-monitor__tiles">
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-running-tickets') }}</dt>
              <dd>{{ metric(data.execution.runningTickets) }}</dd>
            </div>
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-waiting-tickets') }}</dt>
              <dd>{{ metric(data.execution.waitingExecTickets) }}</dd>
            </div>
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-executing-releases') }}</dt>
              <dd>{{ metric(data.execution.executingReleases) }}</dd>
            </div>
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-release-stmts') }}</dt>
              <dd>{{ metric(data.execution.runningReleaseStmts) }}</dd>
            </div>
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-ticket-stmts') }}</dt>
              <dd>{{ metric(data.execution.runningTicketStmts) }}</dd>
            </div>
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-workbench-sql') }}</dt>
              <dd>{{ metric(data.execution.runningWorkbenchSql) }}</dd>
            </div>
          </dl>

          <h3 class="platform-monitor__subheading">{{ $t('monitor-release-list') }}</h3>
          <div class="platform-monitor__table">
            <Table :columns="releaseColumns" :data="data.execution.executingReleaseList" :no-data-text="$t('monitor-no-data')" />
          </div>
        </section>

        <section class="page-section">
          <h2 class="page-section__title">{{ $t('monitor-today-created') }}</h2>
          <dl class="platform-monitor__tiles">
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-today-tickets') }}</dt>
              <dd>{{ metric(data.todayCreated.tickets) }}</dd>
            </div>
            <div class="platform-monitor__tile">
              <dt>{{ $t('monitor-today-releases') }}</dt>
              <dd>{{ metric(data.todayCreated.releases) }}</dd>
            </div>
          </dl>

          <h3 class="platform-monitor__subheading">{{ $t('monitor-ds-types') }}</h3>
          <div class="platform-monitor__table">
            <Table :columns="dsTypeColumns" :data="data.dataSources.types" :no-data-text="$t('monitor-no-data')" />
          </div>
        </section>
      </div>
    </div>
  </div>
</template>

<script>
function emptyOverview() {
  return {
    dataSources: { total: 0, normal: 0, abnormal: 0, types: [] },
    connections: { total: 0, types: [] },
    logins: { usersToday: 0, countToday: 0, failToday: 0 },
    execution: {
      runningTickets: 0,
      waitingExecTickets: 0,
      executingReleases: 0,
      runningReleaseStmts: 0,
      runningTicketStmts: 0,
      runningWorkbenchSql: 0,
      runningStmtsTotal: 0,
      executingReleaseList: []
    },
    todaySql: { total: 0, success: 0, failed: 0, byType: [], byEnv: [] },
    todayCreated: { tickets: 0, releases: 0 }
  };
}

export default {
  name: 'PlatformMonitor',
  data() {
    return {
      data: emptyOverview(),
      generatedAt: '',
      loading: false,
      refreshFailed: false,
      disposed: false,
      refreshTimer: null
    };
  },
  computed: {
    typeColumns() {
      return [
        { title: this.$t('monitor-type'), key: 'typeLabel', minWidth: 120 },
        { title: this.$t('monitor-count'), key: 'count', minWidth: 100 }
      ];
    },
    typeRows() {
      return this.data.todaySql.byType.map((row) => ({
        typeLabel: this.typeLabel(row.type),
        count: row.count
      }));
    },
    envColumns() {
      return [
        { title: this.$t('monitor-env'), key: 'env', minWidth: 160 },
        { title: this.$t('monitor-sql-total'), key: 'total', minWidth: 100 },
        { title: this.$t('monitor-ddl'), key: 'ddl', minWidth: 90 },
        { title: this.$t('monitor-dml'), key: 'dml', minWidth: 90 },
        { title: this.$t('monitor-query'), key: 'query', minWidth: 90 },
        { title: this.$t('monitor-other'), key: 'other', minWidth: 90 },
        { title: this.$t('monitor-sql-success'), key: 'success', minWidth: 90 },
        { title: this.$t('monitor-sql-failed'), key: 'failed', minWidth: 90 }
      ];
    },
    releaseColumns() {
      return [
        { title: this.$t('monitor-release-no'), key: 'releaseNo', minWidth: 200 },
        { title: this.$t('monitor-release-title'), key: 'title', minWidth: 240 }
      ];
    },
    dsTypeColumns() {
      return [
        { title: this.$t('monitor-type'), key: 'type', minWidth: 160 },
        { title: this.$t('monitor-count'), key: 'count', minWidth: 100 }
      ];
    }
  },
  mounted() {
    this.refresh();
  },
  beforeUnmount() {
    this.disposed = true;
    clearTimeout(this.refreshTimer);
  },
  methods: {
    metric(value) {
      if (value === null || value === undefined) return '—';
      return value;
    },
    typeLabel(type) {
      const keys = { DDL: 'monitor-ddl', DML: 'monitor-dml', QUERY: 'monitor-query', OTHER: 'monitor-other' };
      return this.$t(keys[type] || 'monitor-other');
    },
    async refresh() {
      if (this.loading || this.disposed) return;
      clearTimeout(this.refreshTimer);
      this.loading = true;
      try {
        const response = await this.$services.platformMonitorOverview({ modal: false });
        if (this.disposed) return;
        this.refreshFailed = !response.success;
        if (!response.success) return;
        this.data = { ...emptyOverview(), ...response.data };
        this.generatedAt = response.data.generatedAt;
      } catch (error) {
        this.refreshFailed = true;
      } finally {
        this.loading = false;
        if (!this.disposed) this.refreshTimer = setTimeout(() => this.refresh(), 30000);
      }
    }
  }
};
</script>

<style scoped lang="less">
.platform-monitor {
  &__content {
    display: flex;
    flex-direction: column;
    gap: 32px;
    padding: 16px 24px;
  }
  &__toolbar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    flex-wrap: wrap;
    gap: 16px;
  }
  &__toolbar-actions {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px;
  }
  &__tiles {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
    gap: 16px;
    margin: 16px 0 0;
  }
  &__tile {
    background: var(--bg-secondary);
    border-radius: 10px;
    padding: 16px 20px;
    dt {
      color: var(--text-secondary);
      font-size: 13px;
      line-height: 1.6;
    }
    dd {
      color: var(--text-primary);
      font-size: 28px;
      font-weight: 400;
      margin: 8px 0 0;
    }
    .platform-monitor__help {
      display: block;
      margin-top: 8px;
    }
  }
  &__help {
    color: var(--text-secondary);
    font-size: 13px;
    line-height: 1.6;
    margin: 0;
  }
  &__subheading {
    font-size: 14px;
    font-weight: 500;
    margin: 24px 0 16px;
  }
  &__table {
    overflow-x: auto;
  }
  &__error {
    color: var(--error-color);
    margin: 8px 0 0;
  }
  @media (max-width: 767px) {
    &__content {
      padding: 16px;
    }
  }
}
</style>
