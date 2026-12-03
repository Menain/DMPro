<template>
  <section class="page-section ticket-flow">
    <div class="page-section__title">{{ $t('jin-du') }}</div>
    <div class="ticket-flow__steps">
      <template v-for="(step, index) in steps" :key="step.key">
        <button
          type="button"
          :class="['ticket-flow__step', `is-${step.state}`, { 'is-selected': selected.key === step.key }]"
          @click="selectedKey = step.key"
        >
          <span class="ticket-flow__icon"><Icon :type="step.icon" /></span>
          <span class="ticket-flow__meta">
            <strong>{{ step.title }}</strong>
            <span>{{ step.time || '-' }}</span>
            <span>{{ $t('chu-li-ren') }}：{{ step.handler || '-' }}</span>
          </span>
        </button>
        <span v-if="index < steps.length - 1" :class="['ticket-flow__connector', { 'is-reached': steps[index + 1].state !== 'pending' }]"></span>
      </template>
    </div>
    <div class="page-section__title">{{ $t('ticket-step-details') }}</div>
    <div class="ticket-flow__summary">
      <div>
        <span>{{ $t('ticket-current-step') }}</span>
        <strong>{{ selected.title }}</strong>
      </div>
      <div>
        <span>{{ $t('chu-li-ren') }}</span>
        <strong>{{ selected.handler || '-' }}</strong>
      </div>
      <div>
        <span>{{ $t('kai-shi-shi-jian') }}</span>
        <strong>{{ selected.startTime || '-' }}</strong>
      </div>
      <div>
        <span>{{ $t('zhuang-tai') }}</span>
        <strong>{{ selected.statusText }}</strong>
      </div>
    </div>
    <div v-for="(activity, index) in selected.activities" :key="index" class="ticket-flow__activity">
      <span>{{ activityTitle(activity) }}</span>
      <span>{{ activity.startTime || '-' }}</span>
      <span>{{ activity.finishTime || '-' }}</span>
      <span>{{ activity.remark || activityStatusText(activity.activityStatus) }}</span>
    </div>
  </section>
</template>

<script>
export default {
  name: 'TicketProgress',
  props: { ticket: { type: Object, required: true } },
  data() {
    return { selectedKey: '' };
  },
  methods: {
    activityStatusText(status) {
      const keys = { NEW: 'chu-shi-hua', RUNNING: 'sqlExecution.flowActive', COMPLETED: 'yi-wan-cheng', REFUSE: 'yi-ju-jue', CANCELED: 'yi-guan-bi' };
      return this.$t(keys[status] || 'chu-shi-hua');
    },
    // 后端把分析、执行阶段的活动标题以原始枚举下发（不随 ticketStageTitle 一起翻译），
    // 直接渲染会让步骤详情里出现英文标识，这里按业务语义映射成中文。
    activityTitle(activity) {
      const title = activity?.activityTitle;
      const keys = {
        EXECUTION_PREPARATION: 'ticket-execution-preparation',
        EXECUTION_DISPATCH: 'ticket-execution-dispatch',
        EXECUTION_RUNNING: 'ticket-execution-running',
        SQL_RECOGNITION: 'ticket-analysis-sql-recognition',
        BEHAVIOR_ANALYSIS: 'ticket-analysis-behavior',
        SECURITY_RULE: 'ticket-analysis-security-rule',
        DML_EXPLAIN: 'ticket-analysis-dml-explain'
      };
      const key = keys[title];
      return key ? this.$t(key) : title;
    },
    // 阶段标题的后端翻译依赖后端语言环境，前端按 stage 枚举再映射一次，保证与界面语言一致。
    stepTitle(process) {
      const keys = {
        EXPLAIN: 'ticket-stage-explain',
        APPROVAL: 'ticket-stage-approval',
        CONFIRM: 'ticket-stage-confirm',
        EXECUTION: 'ticket-stage-execution'
      };
      const key = keys[process.ticketStage];
      return key ? this.$t(key) : process.ticketStageTitle;
    }
  },
  computed: {
    steps() {
      const steps = [
        {
          key: 'CREATE',
          title: this.$t('chuang-jian'),
          time: this.ticket.gmtCreate,
          startTime: this.ticket.gmtCreate,
          handler: this.ticket.userName,
          state: 'finished',
          icon: 'md-checkmark',
          statusText: this.$t('yi-wan-cheng'),
          activities: []
        }
      ];
      let activeFound = ['REJECTED', 'FINISHED', 'CLOSED', 'CANCELED', 'EXEC_FAIL'].includes(this.ticket.ticketStatus);
      for (const process of this.ticket.ticketProcessVOList || []) {
        let state = 'pending';
        if (process.ticketProcessStatus === 'FINISH') state = 'finished';
        else if (['FAIL', 'REJECT', 'CLOSED'].includes(process.ticketProcessStatus)) {
          state = 'failed';
          activeFound = true;
        } else if (!activeFound) {
          state = 'active';
          activeFound = true;
        }
        const statusKeys = { INIT: 'chu-shi-hua', FINISH: 'yi-wan-cheng', FAIL: 'yi-shi-bai', REJECT: 'yi-ju-jue', CLOSED: 'yi-guan-bi' };
        let statusText = this.$t(statusKeys[process.ticketProcessStatus] || 'chu-shi-hua');
        if (state === 'active') statusText = this.$t('sqlExecution.flowActive');
        const startTime = (process.activityList || []).find((activity) => activity.startTime)?.startTime || process.gmtCreate;
        let stage = {};
        if (process.stageContext) {
          try {
            stage = JSON.parse(process.stageContext);
          } catch (e) {
            stage = {};
          }
        }
        let handlers = stage.execUserName || [];
        if (!handlers.length) handlers = [...new Set((process.activityList || []).flatMap((activity) => activity.approvalUserList || []))];
        let handler = handlers.join(', ');
        if (!handler && ['EXPLAIN', 'EXECUTION'].includes(process.ticketStage)) handler = this.$t('clouddm-system-handler');
        let icon = 'md-time';
        if (state === 'finished') icon = 'md-checkmark';
        if (state === 'failed') icon = 'md-close';
        steps.push({
          key: String(process.ticketProcessId),
          title: this.stepTitle(process),
          state,
          icon,
          statusText,
          time: process.finishTime || startTime,
          startTime,
          handler: state === 'pending' ? '' : handler,
          activities: process.activityList || []
        });
      }
      return steps;
    },
    selected() {
      return (
        this.steps.find((step) => step.key === this.selectedKey) ||
        this.steps.find((step) => ['active', 'failed'].includes(step.state)) ||
        this.steps[this.steps.length - 1]
      );
    }
  }
};
</script>

<style scoped lang="less">
.ticket-flow__steps {
  display: flex;
  align-items: flex-start;
  overflow-x: auto;
  margin: 16px 0 24px;
  padding: 4px;
}
.ticket-flow__step {
  display: flex;
  flex: none;
  gap: 8px;
  border: 0;
  background: transparent;
  color: var(--text-secondary);
  text-align: left;
  cursor: pointer;
  font: inherit;
  padding: 0;
}
.ticket-flow__icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border-radius: 50%;
  background: var(--bg-tertiary);
}
.is-finished .ticket-flow__icon {
  background: var(--success-color);
  color: var(--text-inverse);
}
.is-failed .ticket-flow__icon {
  background: var(--error-color);
  color: var(--text-inverse);
}
.is-active .ticket-flow__icon {
  background: var(--primary-color);
  color: var(--text-inverse);
}
.ticket-flow__meta {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 112px;
  font-size: 12px;
}
.ticket-flow strong {
  font-weight: 500;
  color: var(--text-primary);
}
.is-selected .ticket-flow__meta strong {
  color: var(--primary-color);
}
.ticket-flow__connector {
  height: 2px;
  background: var(--border-primary);
  flex: 1 0 24px;
  margin: 16px 12px 0;
}
.ticket-flow__connector.is-reached {
  background: var(--success-color);
}
.ticket-flow__summary,
.ticket-flow__activity {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 16px;
  margin-top: 16px;
}
.ticket-flow__summary > div {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.ticket-flow__summary span {
  color: var(--text-secondary);
}
.ticket-flow__activity {
  overflow-wrap: anywhere;
}
@media (max-width: 1024px) {
  .ticket-flow__summary,
  .ticket-flow__activity {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 767px) {
  .ticket-flow__summary,
  .ticket-flow__activity {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
