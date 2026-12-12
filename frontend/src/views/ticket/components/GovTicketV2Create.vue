<script lang="js">
import ProjectOwnershipSelect from '@/components/function/ProjectOwnershipSelect';
import TicketEditor from '@/components/editor/TicketEditor';
import dayjs from 'dayjs';
import { nanoid } from 'nanoid';
import { mapState } from 'vuex';
import { segmentRangeI18n } from '@/const/ghost';
import { segmentTypeBadgeI18n } from '@/const/dmlBatch';
import { SQL_EDITOR_TYPOGRAPHY } from '@/components/editor/sqlEditorTypography';
import { GOV_TICKET_PREFILL_KEY as PREFILL_KEY, GOV_TICKET_PREFILL_TTL_MS as PREFILL_TTL_MS } from '@/views/ticket/constant';

export default {
  name: 'GovTicketV2Create',
  components: {
    TicketEditor,
    ProjectOwnershipSelect
  },
  data() {
    return {
      TYPE_PRE_DDL: 'PRE_DDL',
      TYPE_PROD_DML: 'PROD_DML',
      MODE_DIRECT: 'DIRECT',
      MODE_VIA_RELEASE: 'VIA_RELEASE',
      ticketType: 'PRE_DDL',
      approvalMode: null,
      titleSuffix: null,
      pairList: [],
      selectedPairIds: [],
      selectedProjectId: null,
      selectedProjectGroupId: null,
      groupSqlMap: {},
      checkResult: null,
      submitLoading: false,
      submissionKey: null,
      submissionPayload: null,
      checkLoading: false,
      showExpandConfirm: false,
      expandPreview: [],
      loadingPairs: false,
      pairsReady: false,
      pairRequestGeneration: 0,
      pendingPrefill: null,
      // 复制工单草稿带来的库映射列表；等 availablePairs 返回、确认映射仍属于该项目归属后才回填，
      // 期间用户若改动项目归属则随下一次加载重新校验。
      pendingCopyPairIds: null,
      ticketForm: {
        ticketTitle: '',
        description: ''
      }
    };
  },
  computed: {
    ...mapState(['dmGlobalSetting']),
    // The failed statement is SQL, so it follows the shared editor typography (no editor instance
    // for a ≤500-char preview).
    failSqlStyle() {
      const { fontFamily, fontSize, fontWeight, lineHeight, letterSpacing } = SQL_EDITOR_TYPOGRAPHY;
      return {
        fontFamily,
        fontSize: `${fontSize}px`,
        fontWeight,
        lineHeight: `${lineHeight}px`,
        letterSpacing: `${letterSpacing}px`
      };
    },
    side() {
      return this.ticketType === 'PRE_DDL' ? 'PRE' : 'PROD';
    },
    selectedPairs() {
      return this.selectedPairIds.map((id) => this.pairList.find((p) => p.id === id)).filter(Boolean);
    },
    pairSelectOptions() {
      const field = this.ticketType === 'PRE_DDL' ? 'preDbName' : 'prodDbName';
      const dsField = this.ticketType === 'PRE_DDL' ? 'preDsName' : 'prodDsName';
      const envField = this.ticketType === 'PRE_DDL' ? 'preEnvName' : 'prodEnvName';
      if (this.loadingPairs) return [];
      return this.pairList.map((p) => ({
        value: p.id,
        label: `${p[dsField]}/${p[field]}（${p[envField] || '-'}）`
      }));
    },
    typeHint() {
      if (this.ticketType === this.TYPE_PROD_DML) {
        return this.$t('gov-v2-type-prod-dml-hint');
      }
      return this.$t('gov-v2-type-pre-ddl-hint');
    },
    modeHint() {
      if (this.approvalMode === this.MODE_DIRECT) {
        return this.$t('gov-v2-approval-mode-direct-desc');
      }
      if (this.approvalMode === this.MODE_VIA_RELEASE) {
        return this.$t('gov-v2-approval-mode-via-release-desc');
      }
      return '';
    }
  },
  watch: {
    ticketForm: {
      deep: true,
      handler() {
        this.submissionKey = null;
        this.titleSuffix = null;
      }
    },
    groupSqlMap: {
      deep: true,
      handler() {
        this.submissionKey = null;
      }
    },
    approvalMode() {
      this.submissionKey = null;
    },
    selectedProjectId() {
      this.handleOwnershipChange();
    },
    selectedProjectGroupId() {
      this.handleOwnershipChange();
    },
    selectedPairIds(ids) {
      const map = {};
      ids.forEach((id) => {
        map[id] = this.groupSqlMap[id] || '';
      });
      this.groupSqlMap = map;
    }
  },
  mounted() {
    this.loadPairs();
    this.$nextTick(() => this.layoutEditors());
    window.addEventListener('resize', this.handleWindowResize);
    this.applyPrefill();
  },
  beforeUnmount() {
    this.pairRequestGeneration++;
    window.removeEventListener('resize', this.handleWindowResize);
  },
  methods: {
    handleOwnershipChange() {
      this.submissionKey = null;
      this.checkResult = null;
      this.loadPairs();
    },
    async loadPairs() {
      const generation = ++this.pairRequestGeneration;
      this.pairsReady = false;
      if (!this.selectedProjectId) {
        this.pairList = [];
        this.selectedPairIds = [];
        this.checkResult = null;
        this.loadingPairs = false;
        return;
      }
      this.loadingPairs = true;
      try {
        const res = await this.$services.dbChangeV2AvailablePairs({
          data: {
            side: this.side,
            projectId: this.selectedProjectId,
            projectGroupId: this.selectedProjectGroupId
          }
        });
        if (generation !== this.pairRequestGeneration) return;
        if (res.success) {
          this.pairsReady = true;
          this.pairList = res.data || [];
          const allowed = new Set(this.pairList.map((pair) => pair.id));
          const removed = this.selectedPairIds.some((id) => !allowed.has(id));
          this.selectedPairIds = this.selectedPairIds.filter((id) => allowed.has(id));
          if (removed) this.$Message.warning(this.$t('dbPairOwnership.selectionCleared'));
          if (this.pendingPrefill && allowed.has(this.pendingPrefill.pairId)) {
            const { pairId, sql } = this.pendingPrefill;
            this.selectedPairIds = [pairId];
            this.pendingPrefill = null;
            this.setSqlForPair(pairId, sql);
          }
          if (this.pendingCopyPairIds) {
            // 复制来的映射可能已停用或改归属，只回填当前项目归属下仍然可用的那些。
            const kept = this.pendingCopyPairIds.filter((id) => allowed.has(id));
            this.pendingCopyPairIds = null;
            this.selectedPairIds = kept;
            if (!kept.length) this.$Message.warning(this.$t('fu-zhi-gong-dan-ying-she-yi-shi-xiao'));
          }
        }
      } finally {
        if (generation === this.pairRequestGeneration) this.loadingPairs = false;
      }
    },
    handleTypeChange() {
      this.selectedPairIds = [];
      this.groupSqlMap = {};
      this.checkResult = null;
      this.approvalMode = null;
      this.loadPairs();
    },
    handleRemovePair(pairId) {
      this.selectedPairIds = this.selectedPairIds.filter((id) => id !== pairId);
      const map = { ...this.groupSqlMap };
      delete map[pairId];
      this.groupSqlMap = map;
      this.checkResult = null;
    },
    getEditorRef(pairId) {
      return this.$refs[`editor-${pairId}`];
    },
    getSqlForPair(pairId) {
      const editor = this.getEditorRef(pairId);
      if (Array.isArray(editor)) {
        return editor[0]?.getSql() || '';
      }
      return editor?.getSql() || '';
    },
    setSqlForPair(pairId, sql) {
      this.$nextTick(() => {
        const editor = this.getEditorRef(pairId);
        if (Array.isArray(editor)) {
          editor[0]?.setSql(sql || '');
        } else {
          editor?.setSql(sql || '');
        }
      });
    },
    layoutEditors() {
      this.$nextTick(() => {
        this.selectedPairIds.forEach((id) => {
          const editor = this.getEditorRef(id);
          if (Array.isArray(editor)) {
            editor[0]?.monacoEditor?.layout();
          } else {
            editor?.monacoEditor?.layout();
          }
        });
      });
    },
    handleWindowResize() {
      this.layoutEditors();
    },
    pairDisplay(pair) {
      const field = this.ticketType === 'PRE_DDL' ? 'preDbName' : 'prodDbName';
      const dsField = this.ticketType === 'PRE_DDL' ? 'preDsName' : 'prodDsName';
      const envField = this.ticketType === 'PRE_DDL' ? 'preEnvName' : 'prodEnvName';
      return `${pair[dsField]}/${pair[field]}（${pair[envField] || '-'}）`;
    },
    validateForm() {
      if (this.loadingPairs || !this.pairsReady) return false;
      if (this.ticketType === this.TYPE_PROD_DML && !this.approvalMode) {
        this.$Message.error(this.$t('gov-v2-approval-mode-required'));
        return false;
      }
      if (!this.selectedProjectId) {
        this.$Message.error(this.$t('dbPairOwnership.projectRequired'));
        return false;
      }
      if (!this.selectedProjectGroupId) {
        this.$Message.error(this.$t('ownership-required'));
        return false;
      }
      if (this.selectedPairIds.length === 0) {
        this.$Message.error(this.$t('gov-v2-pair-required'));
        return false;
      }
      for (const id of this.selectedPairIds) {
        const sql = this.getSqlForPair(id);
        if (!sql.trim()) {
          this.$Message.error(this.$t('gov-v2-sql-required'));
          return false;
        }
      }
      if (!this.ticketForm.ticketTitle.trim()) {
        this.$Message.error(this.$t('biao-ti-bu-neng-wei-kong'));
        return false;
      }
      if (!this.ticketForm.description.trim()) {
        this.$Message.error(this.$t('gov-v2-change-description-required'));
        return false;
      }
      return true;
    },
    buildCheckData() {
      return {
        ticketType: this.ticketType,
        groups: this.selectedPairIds.map((pairId) => ({
          pairId,
          sqlContent: this.getSqlForPair(pairId)
        }))
      };
    },
    async handleCheck() {
      if (this.checkLoading) {
        return;
      }
      if (!this.validateForm()) {
        return;
      }
      this.checkLoading = true;
      const generation = this.pairRequestGeneration;
      try {
        const res = await this.$services.dbChangeV2Check({ data: this.buildCheckData() });
        if (res.success && generation === this.pairRequestGeneration) {
          this.checkResult = res.data;
        }
      } finally {
        this.checkLoading = false;
      }
    },
    buildSubmitData() {
      const data = {
        submissionKey: this.submissionKey,
        ticketType: this.ticketType,
        projectGroupId: this.selectedProjectGroupId,
        ticketTitle: this.composeTicketTitle(),
        description: this.ticketForm.description,
        groups: this.selectedPairIds.map((pairId) => ({
          pairId,
          sqlContent: this.getSqlForPair(pairId)
        }))
      };
      if (this.ticketType === this.TYPE_PROD_DML) {
        data.approvalMode = this.approvalMode;
      }
      return data;
    },
    // The submitted title is what the applicant typed plus the creation timestamp, so a ticket is
    // recognizable by title alone. The suffix freezes for the current form content: buildSubmitData
    // runs twice per attempt (payload fingerprint, then the request) and a lost-response retry must
    // replay the identical payload to keep submissionKey deduplication effective.
    composeTicketTitle() {
      if (!this.titleSuffix) {
        this.titleSuffix = dayjs().format('YYYYMMDDHHmmss');
      }
      return `${this.ticketForm.ticketTitle.trim()}-${this.titleSuffix}`;
    },
    // Leading `SET @x = literal` declarations are expanded server-side at submit time (the only
    // authority). This preview is lexical-only (no EXPLAIN, no DB) and asks for confirmation first;
    // on confirm the ORIGINAL sqlContent is submitted so the submissionKey payload stays byte-stable.
    async handleSubmit() {
      if (this.submitLoading) {
        return;
      }
      if (!this.validateForm()) {
        return;
      }
      this.submitLoading = true;
      try {
        const preview = await this.$services.dbChangeV2PrepareSql({ data: this.buildCheckData() });
        if (!preview.success) {
          return;
        }
        const changed = (preview.data?.groups || []).filter((g) => g.changed);
        if (changed.length) {
          this.expandPreview = changed.map((g) => ({
            ...g,
            label: this.pairSelectOptions.find((o) => o.value === g.pairId)?.label || String(g.pairId)
          }));
          this.showExpandConfirm = true;
          return;
        }
      } finally {
        this.submitLoading = false;
      }
      await this.doSubmit();
    },
    async confirmExpandSubmit() {
      this.showExpandConfirm = false;
      await this.doSubmit();
    },
    async doSubmit() {
      if (this.submitLoading) {
        return;
      }
      const request = this.buildSubmitData();
      delete request.submissionKey;
      const payload = JSON.stringify(request);
      if (!this.submissionKey || payload !== this.submissionPayload) this.submissionKey = nanoid();
      this.submissionPayload = payload;
      this.submitLoading = true;
      try {
        const res = await this.$services.dbChangeV2Submit({ data: this.buildSubmitData() });
        if (res.success && res.data) {
          this.$Message.success(this.$t('submission.accepted'));
          await this.$router.push({ path: `/ticket/${res.data.ticketId}` });
        }
      } finally {
        this.submitLoading = false;
      }
    },
    checkGroupForPair(pairId) {
      if (!this.checkResult?.groups) {
        return null;
      }
      return this.checkResult.groups.find((g) => g.pairId === pairId) || null;
    },
    // DML depending on a table/column this ticket introduces (created table, added column) skips
    // the EXPLAIN validation; say so next to the PASS tag instead of letting the submitter believe
    // every statement was validated.
    skippedPrecheckText(group) {
      if (!group || !Array.isArray(group.precheckSkippedStatements) || !group.precheckSkippedStatements.length) {
        return '';
      }
      return this.$t('gov-v2-precheck-skipped-object', [group.precheckSkippedStatements.join(', ')]);
    },
    // Statements beyond the precheck estimation caps were not analyzed or EXPLAINed at all —
    // surfaced separately from the new-object dependency skip so the submitter knows the check
    // was intentionally bounded, not that those statements passed.
    deferredPrecheckText(group) {
      if (!group || !Array.isArray(group.precheckDeferredStatements) || !group.precheckDeferredStatements.length) {
        return '';
      }
      return this.$t('gov-v2-precheck-deferred', [group.precheckDeferredStatements.join(', ')]);
    },
    // The FAIL's offending statement (GroupResult.failStmtIndex/failStmtSql): say which statement
    // to fix, not only why, and mark the same row in the statement list below.
    failStmtLabel(group) {
      if (!group || group.failStmtIndex == null) {
        return '';
      }
      return this.$t('gov-v2-precheck-fail-stmt', [group.failStmtIndex]);
    },
    isFailStatement(group, stmt) {
      return Boolean(group && group.failStmtIndex != null && group.failStmtIndex === stmt.index + 1);
    },
    // 语句列表用 1-based 序号展示（stmt.index 是 0-based），与后端 failStmtIndex 同一口径
    stmtPositionLabel(stmt) {
      return `#${stmt.index + 1}`;
    },
    // B6 M4: the mixed-group segment PLAN (check VO GroupResult.segments, 1-based exec_order
    // bounds) — shows the submitter how the group will be split and serially executed (the M1
    // multi-statement intercept is gone since M2; the plan display is its successor)
    segmentRangeText(seg) {
      const range = segmentRangeI18n(seg);
      if (!range) {
        return '';
      }
      return this.$t(range.key, range.args);
    },
    segmentTypeBadgeI18n(segType) {
      return segmentTypeBadgeI18n(segType);
    },
    // GHOST plan segments freeze `rows` (B6), DML_BATCH plan segments freeze `estimatedRows` (B7)
    segmentRowsOf(seg) {
      if (seg.rows != null) {
        return seg.rows;
      }
      return seg.estimatedRows != null ? seg.estimatedRows : null;
    },
    // B7 N3: dmlBatchRoutes display marks — the message copy is backend pre-translated (the
    // GHOST_ROUTE_ANNOUNCE precedent, rendered verbatim incl. the multi-line non-idempotent risk)
    dmlRouteTagI18n(route) {
      if (route === 'DML_BATCH') {
        return 'fen-pi-lu-you-biao-qian';
      }
      if (route === 'SAME_TABLE_ACCUMULATE') {
        return 'fen-pi-lei-ji-ti-shi';
      }
      return 'wu-suo-seg-zhi-jie';
    },
    dmlRouteTagColor(route) {
      if (route === 'DML_BATCH' || route === 'DIRECT_KEY_UNSUPPORTED' || route === 'SAME_TABLE_ACCUMULATE') {
        return 'warning';
      }
      return 'default';
    },
    dmlRouteRowClass(route) {
      // yellow-flag rows: 将分批 / 键型不支持(长锁风险) / 同表累计提示; grey rows: 形状不支持 /
      // 探测失败 / 组内会话状态语句(能力限制非违规)
      if (route === 'DML_BATCH' || route === 'DIRECT_KEY_UNSUPPORTED' || route === 'SAME_TABLE_ACCUMULATE') {
        return 'is-batch';
      }
      return 'is-direct';
    },
    applyPrefill() {
      const query = this.$route.query;
      if (query.govV2 !== '1') {
        return;
      }
      const prefillRaw = localStorage.getItem(PREFILL_KEY);
      let prefill = null;
      if (prefillRaw) {
        try {
          const parsed = JSON.parse(prefillRaw);
          if (parsed.ts && Date.now() - parsed.ts < PREFILL_TTL_MS) prefill = parsed;
        } catch {
          // Ignore expired or malformed draft data.
        }
        localStorage.removeItem(PREFILL_KEY);
      }
      // 列表「复制工单」写入的草稿带上整张工单的起单要素，此时以草稿为准；SQL 工作台的
      // 起单入口只有 pairId + sql，工单类型仍由 query 决定。
      let copied = null;
      if (prefill && (prefill.pairIds?.length || prefill.description !== undefined)) {
        copied = prefill;
      }
      if (copied) {
        this.ticketType = copied.ticketType === 'PROD_DML' ? 'PROD_DML' : 'PRE_DDL';
      } else {
        this.ticketType = query.ticketType === 'PROD_DML' ? 'PROD_DML' : 'PRE_DDL';
      }
      if (copied) {
        // 标题不复制（新工单自己填），变更说明沿用原工单内容。
        this.ticketForm.description = copied.description || '';
        this.selectedProjectGroupId = copied.projectGroupId || null;
        this.selectedProjectId = copied.projectId || null;
        this.pendingCopyPairIds = copied.pairIds || [];
        // 项目归属的 watcher 会重拉映射列表；只有原工单没有项目归属时才需要手动拉一次。
        if (!copied.projectId) this.loadPairs();
        return;
      }
      if (query.pairId) {
        this.pendingPrefill = { pairId: Number(query.pairId), sql: prefill?.sql || '' };
      }
      this.loadPairs();
    }
  }
};
</script>

<template>
  <div class="gov-v2-create">
    <div class="gov-v2-create__body">
      <div class="gov-v2-create__form">
        <div class="v2-row">
          <span class="v2-row__label">
            <span class="v2-row__required">*</span>
            {{ $t('gov-ledger-ticket-type') }}
          </span>
          <div class="v2-row__control">
            <RadioGroup v-model="ticketType" @on-change="handleTypeChange">
              <Radio :label="TYPE_PRE_DDL">{{ $t('gov-v2-type-pre-ddl') }}</Radio>
              <Radio :label="TYPE_PROD_DML">{{ $t('gov-v2-type-prod-dml') }}</Radio>
            </RadioGroup>
            <div class="v2-row__hint">{{ typeHint }}</div>
          </div>
        </div>
        <div v-if="ticketType === TYPE_PROD_DML" class="v2-row">
          <span class="v2-row__label">
            <span class="v2-row__required">*</span>
            {{ $t('gov-v2-approval-mode') }}
          </span>
          <div class="v2-row__control">
            <RadioGroup v-model="approvalMode">
              <Radio :label="MODE_DIRECT">{{ $t('gov-v2-approval-mode-direct') }}</Radio>
              <Radio :label="MODE_VIA_RELEASE">{{ $t('gov-v2-approval-mode-via-release') }}</Radio>
            </RadioGroup>
            <div v-if="modeHint" class="v2-row__hint">{{ modeHint }}</div>
          </div>
        </div>
        <div class="v2-row">
          <span class="v2-row__label">
            <span class="v2-row__required">*</span>
            {{ $t('ownership-title') }}
          </span>
          <div class="v2-row__control">
            <ProjectOwnershipSelect v-model="selectedProjectGroupId" v-model:project-id="selectedProjectId" />
            <div class="v2-row__hint">{{ $t('dbPairOwnership.ticketHint') }}</div>
          </div>
        </div>
        <div class="v2-row">
          <span class="v2-row__label">
            <span class="v2-row__required">*</span>
            {{ $t('gov-v2-mapped-db') }}
          </span>
          <div class="v2-row__control">
            <Select
              v-model="selectedPairIds"
              class="v2-pair-select"
              multiple
              filterable
              clearable
              :placeholder="$t('gov-v2-select-mapped-db')"
              :loading="loadingPairs"
              :disabled="!selectedProjectId || loadingPairs || !pairsReady"
            >
              <Option v-for="opt in pairSelectOptions" :key="opt.value" :value="opt.value" :label="opt.label">
                {{ opt.label }}
              </Option>
            </Select>
            <Button v-if="selectedProjectId && !loadingPairs && !pairsReady" @click="loadPairs">{{ $t('zhong-shi') }}</Button>
            <div class="v2-row__hint">{{ $t('gov-v2-sql-groups-hint') }}</div>
          </div>
        </div>
        <div class="v2-row">
          <span class="v2-row__label">
            <span class="v2-row__required">*</span>
            {{ $t('gov-ledger-ticket-title') }}
          </span>
          <div class="v2-row__control">
            <Input v-model="ticketForm.ticketTitle" class="v2-title-input" :maxlength="480" />
          </div>
        </div>
        <div class="v2-row">
          <span class="v2-row__label">
            <span class="v2-row__required">*</span>
            {{ $t('gov-v2-change-description') }}
          </span>
          <div class="v2-row__control">
            <Input v-model="ticketForm.description" class="v2-description-input" type="textarea" :rows="4" :maxlength="2048" />
          </div>
        </div>
      </div>
      <div class="editor-groups">
        <div v-if="selectedPairs.length === 0" class="editor-empty">
          <span>{{ $t('gov-v2-select-db-to-start') }}</span>
        </div>
        <div v-for="pair in selectedPairs" :key="pair.id" class="editor-group">
          <div class="editor-group__header">
            <span class="editor-group__label">{{ pairDisplay(pair) }}</span>
            <Button type="text" size="small" @click="handleRemovePair(pair.id)">
              <Icon type="md-close" />
            </Button>
          </div>
          <div class="editor-group__body">
            <ticket-editor :ref="`editor-${pair.id}`" data-source-type="MySQL" />
          </div>
          <div v-if="checkGroupForPair(pair.id)" class="editor-group__check">
            <template v-if="checkGroupForPair(pair.id).checkStatus === 'PASS'">
              <Tag color="success">{{ $t('gov-v2-check-pass') }}</Tag>
              <span class="check-change-type">{{ checkGroupForPair(pair.id).changeType }}</span>
              <span v-if="skippedPrecheckText(checkGroupForPair(pair.id))" class="check-skipped-note">
                {{ skippedPrecheckText(checkGroupForPair(pair.id)) }}
              </span>
              <span v-if="deferredPrecheckText(checkGroupForPair(pair.id))" class="check-skipped-note">
                {{ deferredPrecheckText(checkGroupForPair(pair.id)) }}
              </span>
            </template>
            <template v-else>
              <Tag color="error">{{ $t('gov-v2-check-fail') }}</Tag>
              <span v-if="checkGroupForPair(pair.id).errorMessage" class="check-error-msg">
                {{ checkGroupForPair(pair.id).errorMessage }}
              </span>
              <div v-if="checkGroupForPair(pair.id).failStmtSql" class="check-error-stmt">
                <span class="check-error-stmt__label">{{ failStmtLabel(checkGroupForPair(pair.id)) }}</span>
                <pre class="check-error-stmt__sql" :style="failSqlStyle">{{ checkGroupForPair(pair.id).failStmtSql }}</pre>
              </div>
            </template>
            <!-- B7 N3 (裁决 #5/#16, design §8.1): the no-key large-DML rejection renders the
                   structured payload (failCode=DML_NO_KEY + dmlNoKeyReject) — 表/行数/阈值/键详情/
                   guidance; submit refuses the whole ticket server-side (this is the /check 呈现) -->
            <div v-if="checkGroupForPair(pair.id).failCode === 'DML_NO_KEY' && checkGroupForPair(pair.id).dmlNoKeyReject" class="check-dml-reject">
              <div class="check-dml-reject__title">{{ $t('fen-pi-ju-jue-biao-ti') }}</div>
              <div class="check-dml-reject__row">
                <span>{{ $t('fen-pi-ju-jue-biao') }}</span>
                <strong>{{ checkGroupForPair(pair.id).dmlNoKeyReject.dbName }}.{{ checkGroupForPair(pair.id).dmlNoKeyReject.tableName }}</strong>
              </div>
              <div class="check-dml-reject__row">
                <span>{{ $t('fen-pi-ju-jue-hang-shu') }}</span>
                <strong>
                  {{
                    $t('fen-pi-ju-jue-hang-shu-zhi', [
                      checkGroupForPair(pair.id).dmlNoKeyReject.estimatedRows,
                      checkGroupForPair(pair.id).dmlNoKeyReject.rowThreshold
                    ])
                  }}
                </strong>
              </div>
              <div v-if="checkGroupForPair(pair.id).dmlNoKeyReject.keyDetail" class="check-dml-reject__row">
                <span>{{ $t('fen-pi-ju-jue-jian') }}</span>
                <strong>{{ checkGroupForPair(pair.id).dmlNoKeyReject.keyDetail }}</strong>
              </div>
              <div v-if="checkGroupForPair(pair.id).dmlNoKeyReject.sqlSummary" class="check-dml-reject__sql">
                {{ checkGroupForPair(pair.id).dmlNoKeyReject.sqlSummary }}
              </div>
              <div class="check-dml-reject__guidance">{{ $t('fen-pi-ju-jue-zhi-dao') }}</div>
            </div>
            <div v-if="checkGroupForPair(pair.id).statements?.length" class="check-statements">
              <div
                v-for="stmt in checkGroupForPair(pair.id).statements"
                :key="stmt.index"
                :class="['check-stmt-row', { 'is-fail': isFailStatement(checkGroupForPair(pair.id), stmt) }]"
              >
                <span class="check-stmt-index">{{ stmtPositionLabel(stmt) }}</span>
                <Tag size="small">{{ stmt.type }}</Tag>
                <span class="check-stmt-sql">{{ stmt.sql }}</span>
              </div>
            </div>
            <div v-if="checkGroupForPair(pair.id).ghostRoutes?.length" class="check-ghost-routes">
              <div
                v-for="route in checkGroupForPair(pair.id).ghostRoutes"
                :key="route.stmtIndex"
                :class="['check-ghost-route-row', route.route === 'GHOST' ? 'is-ghost' : 'is-alert-pass']"
              >
                <Tag size="small" :color="route.route === 'GHOST' ? 'warning' : 'default'">
                  {{ route.route === 'GHOST' ? $t('wu-suo-lu-you-ghost') : $t('wu-suo-lu-you-alert-pass') }}
                </Tag>
                <span class="check-ghost-route-msg">{{ route.message }}</span>
              </div>
            </div>
            <!-- B7 N3 (design §10): dmlBatchRoutes display marks — 路由公告黄旗(将分批+非幂等风险
                   行) / 键型不支持黄旗 / 形状不支持·探测失败·组内会话状态灰提示 / 同表累计提示(R13);
                   the message copy is backend pre-translated (rendered verbatim, multi-line) -->
            <div v-if="checkGroupForPair(pair.id).dmlBatchRoutes?.length" class="check-dml-routes">
              <div
                v-for="(route, routeIdx) in checkGroupForPair(pair.id).dmlBatchRoutes"
                :key="`${route.stmtIndex}-${routeIdx}`"
                :class="['check-dml-route-row', dmlRouteRowClass(route.route)]"
              >
                <Tag size="small" :color="dmlRouteTagColor(route.route)">
                  {{ $t(dmlRouteTagI18n(route.route)) }}
                </Tag>
                <span class="check-dml-route-msg">{{ route.message }}</span>
              </div>
            </div>
            <!-- B6 M4: mixed-group segment plan — per-segment badges make the serial split
                   explicit at submit time (GHOST segment = yellow flag; replaces the M1
                   multi-statement intercept lifted in M2). B7 N3: the badge is three-way
                   (GHOST / DML_BATCH / AUTOEXEC) — additive, the ghost rows render unchanged -->
            <div v-if="checkGroupForPair(pair.id).segments?.length" class="check-segments">
              <div class="check-segments__title">{{ $t('wu-suo-zhi-xing-duan') }}</div>
              <div v-for="seg in checkGroupForPair(pair.id).segments" :key="seg.segIdx" class="check-segment-row">
                <Tag size="small" :color="seg.type === 'AUTOEXEC' ? 'default' : 'warning'">
                  {{ $t(segmentTypeBadgeI18n(seg.type)) }}
                </Tag>
                <span class="check-segment-range">{{ segmentRangeText(seg) }}</span>
                <span v-if="seg.type !== 'AUTOEXEC' && seg.table" class="check-segment-table">
                  {{ segmentRowsOf(seg) == null ? seg.table : $t('wu-suo-seg-biao-hang-shu', [seg.table, segmentRowsOf(seg)]) }}
                </span>
              </div>
            </div>
            <div v-if="checkGroupForPair(pair.id).rulesCheck?.messages?.length" class="check-rules">
              <div v-for="rule in checkGroupForPair(pair.id).rulesCheck.messages" :key="rule.rule" class="check-rule-row">
                <Tag size="small" :color="rule.level === 'BLOCK' ? 'error' : 'warning'">{{ rule.level }}</Tag>
                <span class="check-rule-name">{{ rule.rule }}</span>
                <span class="check-rule-msg">{{ rule.message }}</span>
              </div>
            </div>
          </div>
        </div>
      </div>
      <div class="create-ticket-form-btn">
        <Button :loading="checkLoading" :disabled="checkLoading || submitLoading" @click="handleCheck">
          {{ $t('gov-v2-check') }}
        </Button>
        <Button type="primary" :loading="submitLoading" :disabled="submitLoading" @click="handleSubmit">
          {{ $t('gov-v2-submit') }}
        </Button>
      </div>
    </div>
    <CCModal v-model="showExpandConfirm" :title="$t('sqlExpand.title')" :width="720">
      <p class="sql-expand__hint">{{ $t('sqlExpand.hint') }}</p>
      <div v-for="group in expandPreview" :key="group.pairId" class="sql-expand__group">
        <div class="sql-expand__title">{{ group.label }}</div>
        <div v-for="item in group.declarations" :key="item.variable + item.line" class="sql-expand__row">
          <code>{{ item.variable }}</code>
          <span class="sql-expand__arrow"></span>
          <code>{{ item.literal }}</code>
        </div>
        <div class="sql-expand__caption">{{ $t('sqlExpand.expandedSql') }}</div>
        <pre class="sql-expand__sql">{{ group.expandedSql }}</pre>
      </div>
      <template #footer>
        <Button @click="showExpandConfirm = false">{{ $t('qu-xiao') }}</Button>
        <Button type="primary" :loading="submitLoading" @click="confirmExpandSubmit">{{ $t('sqlExpand.confirm') }}</Button>
      </template>
    </CCModal>
  </div>
</template>

<style lang="less">
.sql-expand__hint {
  margin-bottom: 16px;
  color: #475569;
}

.sql-expand__group {
  margin-bottom: 16px;
  padding: 16px;
  background: #f8fafc;
}

.sql-expand__title {
  margin-bottom: 8px;
  font-weight: 500;
}

.sql-expand__row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 2px 0;
}

.sql-expand__arrow {
  color: #94a3b8;

  &::before {
    content: '\2192';
  }
}

.sql-expand__caption {
  margin: 12px 0 4px;
  color: #64748b;
}

.sql-expand__sql {
  margin: 0;
  max-height: 240px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-all;
}

.gov-v2-create {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
  overflow: hidden;

  .gov-v2-create__body {
    flex: 1;
    min-width: 0;
    min-height: 0;
    overflow-y: auto;
    padding: 16px 24px;
    display: flex;
    flex-direction: column;
    gap: 32px;
  }

  .gov-v2-create__form {
    flex-shrink: 0;
    display: flex;
    flex-direction: column;
    gap: 24px;
    max-width: 1040px;

    .v2-row {
      display: grid;
      grid-template-columns: 140px minmax(0, 1fr);
      column-gap: 16px;
      align-items: start;

      .v2-row__label {
        font-size: 14px;
        color: #181d26;
        line-height: 32px;
      }

      .v2-row__required {
        color: #ed4014;
        margin-right: 4px;
      }

      .v2-row__control {
        display: flex;
        flex-direction: column;
        align-items: flex-start;
        gap: 8px;
        min-width: 0;
      }

      .v2-row__hint {
        font-size: 13px;
        line-height: 1.5;
        color: #707070;
      }

      .v2-pair-select {
        width: 480px;
        max-width: 100%;
      }

      .v2-title-input {
        width: 480px;
        max-width: 100%;
      }

      .v2-description-input {
        width: 640px;
        max-width: 100%;
      }

      .ownership-select {
        width: 560px;
        max-width: 100%;
      }
    }
  }

  .editor-groups {
    flex-shrink: 0;
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 16px;

    .editor-empty {
      display: flex;
      align-items: center;
      justify-content: center;
      height: 100%;
      color: #707070;
      font-size: 14px;
    }

    .editor-group {
      flex-shrink: 0;
      display: flex;
      flex-direction: column;

      &__header {
        flex-shrink: 0;
        display: flex;
        align-items: center;
        justify-content: space-between;
        padding: 8px 12px;
        background: var(--bg-secondary, #f8fafc);
        border-radius: 6px 6px 0 0;

        .editor-group__label {
          font-size: 14px;
          font-weight: 500;
          color: #181d26;
        }
      }

      &__body {
        height: 200px;
        border: 1px solid #eaeaea;
        border-top: none;
        overflow: hidden;
      }

      &__check {
        padding: 8px 12px;
        border: 1px solid #eaeaea;
        border-top: none;
        border-radius: 0 0 6px 6px;
        display: flex;
        flex-direction: column;
        gap: 8px;

        .check-change-type {
          font-size: 13px;
          color: #41454d;
          margin-left: 8px;
        }

        .check-error-msg {
          font-size: 13px;
          color: #ed4014;
          margin-left: 8px;
        }

        .check-error-stmt {
          display: flex;
          flex-direction: column;
          gap: 4px;
          margin-top: 8px;

          &__label {
            font-size: 13px;
            font-weight: 500;
            color: #ed4014;
          }

          &__sql {
            margin: 0;
            padding: 8px 12px;
            color: #333840;
            background: #f8fafc;
            border-radius: 6px;
            white-space: pre-wrap;
            word-break: break-all;
          }
        }

        .check-skipped-note {
          display: block;
          margin-top: 4px;
          font-size: 12px;
          color: #8c8c8c;
        }

        .check-statements {
          display: flex;
          flex-direction: column;
          gap: 4px;

          .check-stmt-row {
            display: flex;
            align-items: center;
            gap: 8px;
            padding: 2px 8px 2px 4px;
            font-size: 12px;
            border-left: 2px solid transparent;

            &.is-fail {
              border-left-color: #ed4014;
              background: #fff7f5;
            }

            .check-stmt-index {
              min-width: 24px;
              color: #8c8c8c;
              text-align: right;
            }

            .check-stmt-sql {
              color: #41454d;
              overflow: hidden;
              text-overflow: ellipsis;
              white-space: nowrap;
              max-width: 600px;
            }
          }
        }

        .check-ghost-routes {
          display: flex;
          flex-direction: column;
          gap: 4px;

          .check-ghost-route-row {
            display: flex;
            align-items: center;
            gap: 8px;
            font-size: 12px;
            padding: 4px 8px;
            border-radius: 4px;

            // yellow flag: threshold-exceeding ALTER auto-routed to gh-ost (design §6.8)
            &.is-ghost {
              background: rgba(255, 153, 0, 0.08);
            }

            // alert-pass: threshold exceeded but not lock-free capable — direct execution,
            // ops already alerted (design §6.10 boundary matrix)
            &.is-alert-pass {
              background: var(--surface-soft, #f8fafc);
            }

            .check-ghost-route-msg {
              color: #41454d;
            }
          }
        }

        // B7 N3: DML batch route marks (the check-ghost-routes twin)
        .check-dml-routes {
          display: flex;
          flex-direction: column;
          gap: 4px;

          .check-dml-route-row {
            display: flex;
            align-items: flex-start;
            gap: 8px;
            font-size: 12px;
            padding: 4px 8px;
            border-radius: 4px;

            // yellow flag: 将分批 / 键型不支持(长锁风险) / 同表累计提示
            &.is-batch {
              background: rgba(255, 153, 0, 0.08);
            }

            // grey hint: 形状不支持 / 探测失败 / 组内会话状态语句(能力限制非违规)
            &.is-direct {
              background: var(--surface-soft, #f8fafc);
            }

            .check-dml-route-msg {
              color: #41454d;
              white-space: pre-wrap;
              word-break: break-all;
            }
          }
        }

        // B7 N3 (裁决 #5): the no-key large-DML rejection block (failCode=DML_NO_KEY payload)
        .check-dml-reject {
          display: flex;
          flex-direction: column;
          gap: 4px;
          padding: 8px 12px;
          border-radius: 4px;
          background: rgba(255, 24, 21, 0.06);
          font-size: 12px;

          .check-dml-reject__title {
            font-size: 13px;
            font-weight: 500;
            color: #ed4014;
          }

          .check-dml-reject__row {
            display: flex;
            gap: 8px;
            color: #41454d;

            span {
              flex: none;
              color: #707070;
            }
          }

          .check-dml-reject__sql {
            color: #41454d;
            font-family: Menlo, Monaco, 'Courier New', monospace;
            white-space: pre-wrap;
            word-break: break-all;
          }

          .check-dml-reject__guidance {
            color: #ed4014;
          }
        }

        // B6 M4: mixed-group segment plan rows (badge + range + ghost target facts)
        .check-segments {
          display: flex;
          flex-direction: column;
          gap: 4px;

          .check-segments__title {
            font-size: 12px;
            font-weight: 500;
            color: #181d26;
          }

          .check-segment-row {
            display: flex;
            align-items: center;
            gap: 8px;
            font-size: 12px;

            .check-segment-range {
              color: #41454d;
            }

            .check-segment-table {
              color: #707070;
            }
          }
        }

        .check-rules {
          display: flex;
          flex-direction: column;
          gap: 4px;

          .check-rule-row {
            display: flex;
            align-items: center;
            gap: 8px;
            font-size: 12px;

            .check-rule-name {
              color: #181d26;
              font-weight: 500;
            }

            .check-rule-msg {
              color: #41454d;
            }
          }
        }
      }
    }
  }
  .create-ticket-form-btn {
    flex-shrink: 0;
    display: flex;
    gap: 8px;
  }
}
</style>
