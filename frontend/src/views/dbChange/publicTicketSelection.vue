<template>
  <main class="public-tickets page-shell">
    <div class="page-shell__body">
      <section class="page-section">
        <h1 class="page-section__title">{{ $t('publicTickets.title') }}</h1>
        <p class="public-tickets__hint">{{ $t('publicTickets.readOnly') }}</p>
      </section>
      <p v-if="loading">{{ $t('publicTickets.loading') }}</p>
      <div v-else-if="requestFailed" role="alert">
        <p>{{ $t('publicTickets.requestFailed') }}</p>
        <Button class="public-tickets__retry" @click="load">{{ $t('publicTickets.retry') }}</Button>
      </div>
      <p v-else-if="error || !detail" role="alert">{{ $t('publicTickets.invalid') }}</p>
      <template v-else>
        <section class="page-section public-tickets__meta">
          <span>{{ $t('risk-level-label') }}: {{ riskText(detail.riskLevel) }}</span>
          <span>{{ $t('publicTickets.expiresAt') }}: {{ expiresAtText }}</span>
        </section>
        <section v-for="ticket in detail.tickets" :key="ticket.ticketId" class="page-section">
          <h2 class="page-section__title">{{ '#' + ticket.ticketId + ' ' + ticket.title }}</h2>
          <div class="public-tickets__meta">
            <span>{{ ticket.projectName }} / {{ ticket.projectGroupName }}</span>
            <span>{{ typeText(ticket.ticketType) }}</span>
            <span>{{ $t('publicTickets.status') }}: {{ statusText(ticket.status) }}</span>
            <span>{{ $t('risk-level-label') }}: {{ riskText(ticket.riskLevel) }}</span>
          </div>
          <p v-if="!ticket.groups.length" class="public-tickets__hint">{{ $t('publicTickets.noGroups') }}</p>
          <details v-for="group in ticket.groups" :key="group.groupId" class="public-tickets__group" open>
            <summary>{{ group.dbName + ' · ' + statusText(group.execStatus) }}</summary>
            <pre :style="sqlStyle">{{ group.sqlContent }}</pre>
          </details>
        </section>
      </template>
    </div>
  </main>
</template>

<script>
import { SQL_EDITOR_TYPOGRAPHY } from '@/components/editor/sqlEditorTypography';

export default {
  name: 'PublicTicketSelection',
  data() {
    return { detail: null, loading: true, error: false, requestFailed: false, controller: null, requestVersion: 0 };
  },
  computed: {
    sqlStyle() {
      const { fontFamily, fontSize, fontWeight, lineHeight, letterSpacing } = SQL_EDITOR_TYPOGRAPHY;
      return { fontFamily, fontSize: `${fontSize}px`, fontWeight, lineHeight: `${lineHeight}px`, letterSpacing };
    },
    expiresAtText() {
      return new Date(this.detail.expiresAt).toLocaleString();
    }
  },
  watch: {
    '$route.query.token'() {
      this.load();
    }
  },
  mounted() {
    this.load();
  },
  beforeUnmount() {
    this.requestVersion += 1;
    this.controller?.abort();
  },
  methods: {
    riskText(risk) {
      const keys = { 低: 'low', 中: 'medium', 高: 'high', 极高: 'critical' };
      if (keys[risk]) return this.$t('risk-level-' + keys[risk]);
      return this.$t('publicTickets.unknown');
    },
    typeText(type) {
      if (type === 'PRE_DDL') return this.$t('publicTickets.preDdl');
      if (type === 'PROD_DML') return this.$t('publicTickets.prodDml');
      return this.$t('publicTickets.unknown');
    },
    statusText(status) {
      const values = [
        'WAIT_APPROVAL',
        'WAIT_CONFIRM',
        'EXECUTING',
        'FINISHED',
        'WAIT_RELEASE',
        'EXEC_FAIL',
        'REVISION',
        'PRECHECK_PENDING',
        'PRECHECK_FAILED',
        'PRE_INIT_WAIT',
        'PRE_INIT_RUN',
        'WAIT_EXEC',
        'RUNNING',
        'EXEC_PAUSE',
        'CLOSED',
        'REJECTED',
        'PENDING',
        'SUCCESS',
        'FAILED',
        'CANCELED',
        'CANCELLED'
      ];
      if (values.includes(status)) return this.$t('publicTickets.statuses.' + status);
      return this.$t('publicTickets.unknown');
    },
    async load() {
      this.controller?.abort();
      const version = ++this.requestVersion;
      this.loading = true;
      this.error = false;
      this.requestFailed = false;
      this.detail = null;
      const token = this.$route.query.token;
      if (typeof token !== 'string' || !/^[A-Za-z0-9_-]{43}$/.test(token)) {
        this.error = true;
        this.loading = false;
        return;
      }
      const controller = new AbortController();
      this.controller = controller;
      const timeout = setTimeout(() => controller.abort(), 15000);
      try {
        const response = await fetch('/api/entry/public/tickets/detail?' + new URLSearchParams({ token }), {
          credentials: 'omit',
          cache: 'no-store',
          referrerPolicy: 'no-referrer',
          signal: controller.signal
        });
        if (version !== this.requestVersion) return;
        if (!response.ok) throw new Error('Request failed');
        const result = await response.json();
        if (version !== this.requestVersion) return;
        if (!result.success || !result.data) {
          this.error = true;
          return;
        }
        this.detail = result.data;
      } catch {
        if (version === this.requestVersion) this.requestFailed = true;
      } finally {
        clearTimeout(timeout);
        if (version === this.requestVersion) this.loading = false;
      }
    }
  }
};
</script>

<style scoped>
.public-tickets {
  background: var(--bg-primary);
  color: var(--text-primary);
  height: 100dvh;
}
.public-tickets .page-shell__body {
  width: min(100%, 1120px);
  margin: 0 auto;
  padding: 16px 24px;
}
.public-tickets .page-section {
  margin-bottom: 32px;
}
.public-tickets__hint {
  margin-top: 16px;
  color: var(--text-secondary);
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}
.public-tickets__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 24px;
  color: var(--text-secondary);
}
.public-tickets__group {
  margin-top: 24px;
}
.public-tickets__group summary {
  padding: 8px 0;
  cursor: pointer;
  overflow-wrap: anywhere;
}
.public-tickets pre {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  padding: 16px;
  background: var(--bg-secondary);
  margin-top: 8px;
}
.public-tickets__retry {
  margin-top: 16px;
}
@media (max-width: 640px) {
  .public-tickets .page-shell__body {
    padding: 16px;
  }
}
</style>
