<template>
  <div class="public-release page-shell">
    <div class="page-shell__body">
      <section class="page-section">
        <h1 class="page-section__title">{{ $t('gong-kai-fa-bu-dan-biao-ti') }}</h1>
        <p class="public-release__hint">{{ $t('gong-kai-fa-bu-dan-zhi-du') }}</p>
      </section>
      <div v-if="loading">{{ $t('gong-kai-fa-bu-dan-jia-zai') }}</div>
      <div v-else-if="requestFailed" role="alert">{{ $t('gong-kai-fa-bu-dan-qing-qiu-shi-bai') }}</div>
      <div v-else-if="error || !detail">
        {{
          $t(
            !$route.params.releaseId || $route.params.releaseId === 'pending'
              ? 'gong-kai-fa-bu-dan-lin-shi-token-shi-xiao'
              : 'gong-kai-fa-bu-dan-shi-xiao'
          )
        }}
      </div>
      <template v-else>
        <section class="page-section">
          <div class="public-release__grid">
            <div>
              <span>{{ $t('gov-release-no') }}</span>
              <strong>{{ detail.releaseNo }}</strong>
            </div>
            <div>
              <span>{{ $t('gov-release-title') }}</span>
              <strong>{{ detail.title }}</strong>
            </div>
            <div>
              <span>{{ $t('gov-release-status-label') }}</span>
              <strong :class="{ 'public-release__error': detail.status === 'PARTIAL_FAILED' }">{{ releaseStatusText(displayStatus) }}</strong>
            </div>
            <div>
              <span>{{ $t('release-execution-mode') }}</span>
              <strong>{{ $t(detail.executionMode === 'PER_TICKET_CONFIRM' ? 'release-execution-per-ticket' : 'release-execution-auto') }}</strong>
            </div>
            <div v-if="detail.executionMode === 'PER_TICKET_CONFIRM' && detail.status === 'PAUSED'">
              <span>{{ $t('release-execution-paused-hint') }}</span>
            </div>
            <div>
              <span>{{ $t('sqlExecution.snapshotProgress') }}</span>
              <strong>{{ detail.executeStatus }}</strong>
            </div>
            <div v-if="detail.executionUnitProgress">
              <span>{{ $t('sqlExecution.unitProgressLabel') }}</span>
              <strong>{{ detail.executionUnitProgress }}</strong>
            </div>
            <div>
              <span>{{ $t('gov-release-creator') }}</span>
              <strong>{{ detail.creatorDisplayName || $t('publicRelease.unknownCreator') }}</strong>
            </div>
            <div>
              <span>{{ $t('chuang-jian-shi-jian') }}</span>
              <strong>{{ detail.gmtCreate }}</strong>
            </div>
          </div>
        </section>
        <section v-if="sourceTickets.length" class="page-section">
          <h2 class="page-section__title">{{ $t('gong-kai-fa-bu-dan-lai-yuan') + ' · ' + sourceTickets.length }}</h2>
          <details v-for="ticket in sourceTickets" :key="ticket.ticketId" class="public-release__ticket" open>
            <summary class="public-release__summary">
              <span class="public-release__ticket-title">{{ '#' + ticket.ticketId + ' ' + ticket.ticketTitle }}</span>
              <span class="public-release__summary-meta">
                <span>{{ unitCountText(ticket.executionUnitCount) }}</span>
                <span v-if="ticket.preEnvironmentVerified" class="public-release__verified">{{ $t('publicRelease.preVerified') }}</span>
              </span>
            </summary>
            <div class="public-release__databases">
              <p v-if="!ticket.databases.length" class="public-release__hint">{{ $t('publicRelease.noSnapshots') }}</p>
              <details v-for="group in ticket.databases" :key="group.key" class="public-release__database">
                <summary class="public-release__summary">
                  <span>{{ group.prodDbName }}</span>
                  <span class="public-release__summary-meta">
                    <span>{{ $t('gov-release-ds-label') }}{{ group.prodDsId }}</span>
                    <span>{{ $t('publicRelease.sqlGroups', { count: group.stmts.length }) }}</span>
                  </span>
                </summary>
                <div v-for="stmt in group.stmts" :key="stmt.id" class="public-release__statement">
                  <div class="public-release__statement-meta">
                    <span>{{ $t('gov-release-seq-label') }}{{ stmt.seq }}</span>
                    <span>{{ executionStatusText(stmt.execStatus) }}</span>
                  </div>
                  <p v-if="stmt.execDetail" class="public-release__error">{{ stmt.execDetail }}</p>
                  <SqlExecutionUnits v-if="stmt.execution" :execution="stmt.execution" production />
                  <pre v-else :style="sqlStyle">{{ stmt.sqlContent }}</pre>
                </div>
              </details>
            </div>
          </details>
        </section>
        <details v-if="detail.gateResult" class="page-section public-release__technical">
          <summary>{{ $t('gov-release-gate-result') }}</summary>
          <pre>{{ formatJson(detail.gateResult) }}</pre>
        </details>
        <section v-if="detail.events?.length" class="page-section">
          <h2 class="page-section__title">{{ $t('gong-kai-fa-bu-dan-shi-jian') }}</h2>
          <div v-for="(event, index) in detail.events" :key="index" class="public-release__row">
            {{ [event.gmtCreate, releaseStatusText(event.toStatus)].join(' · ') }}
            <pre v-if="event.eventData">{{ event.eventData }}</pre>
          </div>
        </section>
      </template>
    </div>
  </div>
</template>

<script>
import SqlExecutionUnits from '@/components/function/SqlExecutionUnits.vue';
import { SQL_EDITOR_TYPOGRAPHY } from '@/components/editor/sqlEditorTypography';

const DETAIL_REQUEST_TIMEOUT_MS = 15000;

export default {
  name: 'PublicReleaseDetail',
  components: { SqlExecutionUnits },
  data() {
    return { detail: null, loading: true, error: false, requestFailed: false };
  },
  computed: {
    displayStatus() {
      return this.detail?.status;
    },
    sourceTickets() {
      const tickets = new Map((this.detail?.includedTickets || []).map((ticket) => [ticket.ticketId, { ...ticket, databases: [] }]));
      for (const group of this.detail?.stmtGroups || []) {
        for (const stmt of group.stmts) {
          let ticket = tickets.get(stmt.sourceTicketId);
          if (!ticket) {
            ticket = { ticketId: stmt.sourceTicketId, ticketTitle: '', databases: [] };
            tickets.set(stmt.sourceTicketId, ticket);
          }
          const key = `${group.prodDsId}:${group.prodDbName}`;
          let database = ticket.databases.find((item) => item.key === key);
          if (!database) {
            database = { key, prodDsId: group.prodDsId, prodDbName: group.prodDbName, stmts: [] };
            ticket.databases.push(database);
          }
          database.stmts.push(stmt);
        }
      }
      const result = [...tickets.values()];
      const order = this.detail?.executionTicketOrder || [];
      if (order.length) result.sort((a, b) => order.indexOf(a.ticketId) - order.indexOf(b.ticketId));
      return result;
    },
    sqlStyle() {
      const { fontFamily, fontSize, fontWeight, lineHeight, letterSpacing } = SQL_EDITOR_TYPOGRAPHY;
      return { fontFamily, fontSize: `${fontSize}px`, fontWeight, lineHeight: `${lineHeight}px`, letterSpacing };
    }
  },
  mounted() {
    this.load();
  },
  methods: {
    releaseStatusText(status) {
      if (['APPROVING', 'APPROVED', 'EXECUTING', 'DONE', 'PARTIAL_FAILED', 'RETURNED', 'REVISING', 'PAUSING', 'PAUSED'].includes(status)) {
        return this.$t(`publicRelease.status.${status}`);
      }
      if (['REJECTED', 'CANCELLED'].includes(status)) return this.$t(`gov-release-status-${status}`);
      return this.$t('publicRelease.unknownStatus');
    },
    executionStatusText(status) {
      const labels = { PENDING: 'APPROVED', EXECUTING: 'EXECUTING', SUCCESS: 'DONE', FAILED: 'PARTIAL_FAILED', REVISION: 'REVISING' };
      return this.releaseStatusText(labels[status]);
    },
    unitCountText(count) {
      if (count == null) return this.$t('publicRelease.unitCountUnavailable');
      return this.$t('publicRelease.unitCount', { count });
    },
    formatJson(value) {
      try {
        return JSON.stringify(JSON.parse(value), null, 2);
      } catch {
        return value;
      }
    },
    async load() {
      const pending = !this.$route.params.releaseId || this.$route.params.releaseId === 'pending';
      const releaseId = pending ? 0 : Number(this.$route.params.releaseId);
      const { approvalId, round, expiresAt, token } = this.$route.query;
      if (!Number.isSafeInteger(releaseId) || releaseId < 0 || (!pending && !Number.isSafeInteger(Number(approvalId))) || !token) {
        this.error = true;
        this.loading = false;
        return;
      }
      const controller = new AbortController();
      const timeout = setTimeout(() => controller.abort(), DETAIL_REQUEST_TIMEOUT_MS);
      try {
        const query = new URLSearchParams({ token });
        if (!pending) {
          query.set('releaseId', releaseId);
          query.set('approvalId', approvalId);
          query.set('round', round);
          query.set('expiresAt', expiresAt);
        }
        const response = await fetch('/api/entry/public/release/detail?' + query.toString(), {
          credentials: 'omit',
          cache: 'no-store',
          signal: controller.signal
        });
        if (!response.ok) {
          if ([400, 401, 403, 404].includes(response.status)) {
            this.error = true;
            return;
          }
          throw new Error('Release request failed');
        }
        const result = await response.json();
        if (!result.success) {
          this.error = true;
          return;
        }
        this.detail = result.data;
      } catch {
        this.requestFailed = true;
      } finally {
        clearTimeout(timeout);
        this.loading = false;
      }
    }
  }
};
</script>

<style scoped>
.public-release {
  background: var(--bg-primary);
  color: var(--text-primary);
  min-height: 100vh;
}
.public-release .page-shell__body {
  width: min(100%, 1120px);
  margin: 0 auto;
  padding: 32px 24px;
}
.public-release .page-section {
  margin-bottom: 32px;
}
.public-release__hint {
  margin-top: 12px;
  color: var(--text-secondary);
}
.public-release__grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px 32px;
}
.public-release__grid > div {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.public-release__grid span {
  color: var(--text-secondary);
}
.public-release__grid strong {
  font-weight: 500;
  overflow-wrap: anywhere;
}
.public-release__ticket {
  margin-top: 24px;
}
.public-release__summary {
  padding: 16px 0;
  cursor: pointer;
  line-height: 1.6;
  overflow-wrap: anywhere;
}
.public-release__ticket-title {
  font-weight: 500;
}
.public-release__summary-meta {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  float: right;
  color: var(--text-secondary);
}
.public-release__databases {
  padding-left: 24px;
}
.public-release__database {
  margin-top: 8px;
}
.public-release__statement {
  padding: 16px;
  margin: 16px 0;
  background: var(--bg-secondary);
  overflow-wrap: anywhere;
}
.public-release__statement-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  margin-bottom: 16px;
  color: var(--text-secondary);
}
.public-release__verified {
  color: var(--success-color);
}
.public-release__error {
  color: var(--error-color);
}
.public-release__row {
  padding: 16px 0;
  overflow-wrap: anywhere;
}
.public-release__technical summary {
  cursor: pointer;
  color: var(--text-secondary);
}
.public-release pre {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
@media (max-width: 640px) {
  .public-release__grid {
    grid-template-columns: 1fr;
  }
  .public-release__summary-meta {
    display: flex;
    float: none;
    margin-top: 8px;
  }
  .public-release__databases {
    padding-left: 16px;
  }
}
</style>
