import GovTicketCreate from '../../src/views/ticket/components/GovTicketV2Create.vue';
import DbPairPage from '../../src/views/system/dbPair/index.vue';
import { reactive, watch } from 'vue';
import TicketDetail from '../../src/views/ticket/ticketDetail.vue';
import ReleaseDetail from '../../src/views/dbChange/releaseDetail.vue';
import Ledger from '../../src/views/dbChange/ledger.vue';
import TicketProgress from '../../src/components/function/TicketProgress.vue';

jest.mock('nanoid', () => ({ nanoid: () => 'submission-test-key' }));
jest.mock('@/components/editor/TicketEditor', () => ({}));
jest.mock('@/components/editor/ReadOnlyEditor', () => ({}));
jest.mock('@/views/ticket/components/GhostGroupPanel.vue', () => ({}));
jest.mock('@/views/ticket/components/DmlBatchGroupPanel.vue', () => ({}));
jest.mock('@/components/function/DingBridgeOutboundPanel.vue', () => ({}));
jest.mock('@/components/function/SqlExecutionUnits.vue', () => ({}));
jest.mock('@/components/function/ProjectOwnershipSelect', () => ({}));
jest.mock('@/services/formatError', () => jest.fn());
jest.mock('@/utils', () => ({ RULE_WARN_LEVEL: {}, isCk: jest.fn(), isMongoDB: jest.fn() }));
jest.mock('@/const', () => ({ TICKET_PROCESS_STATUS: {} }));

function context() {
  const vm = reactive(TicketDetail.data.call({ $t: (key) => key }));
  for (const [name, method] of Object.entries(TicketDetail.methods)) {
    vm[name] = method.bind(vm);
  }
  vm.$t = (key) => key;
  vm.$services = {};
  vm.$Message = { warning: jest.fn(), success: jest.fn() };
  vm.userInfo = { uid: 'applicant' };
  vm.myAuth = ['RDP_WORKER_ORDER_REQUEST'];
  Object.defineProperty(vm, 'ticketProgressSteps', { get: () => [] });
  vm.loadTicketSqlContent = jest.fn();
  // Older cases focus on refresh and use abbreviated unit projections.
  vm.initialExecutionDraftRows = jest.fn(() => []);
  return vm;
}

describe('Ticket detail refresh and failure actions', () => {
  it('preserves initial-check drafts during polling and accepts edits without a reason', async () => {
    const vm = context();
    vm.ticketId = 100;
    vm.ticketDetail = { ticketType: 'PROD_DML', ticketStatus: 'PRECHECK_FAILED', ownerUid: 'applicant' };
    const group = { groupId: 7, canEditInitialSql: true, sqlContent: 'UPDATE t SET n=1;' };
    vm.$services.dbChangeV2GroupList = jest.fn().mockResolvedValue({ success: true, data: [group] });
    const stop = watch(
      () => vm.v2GroupList,
      () => expect(vm.initialCheckSqlMap[7]).toBe('UPDATE t SET n=1;'),
      { flush: 'sync' }
    );
    await vm.loadV2GroupList(true);
    stop();
    expect(vm.initialCheckSqlMap[7]).toBe('UPDATE t SET n=1;');
    vm.initialCheckSqlMap[7] = 'UPDATE t SET n=2;';
    await vm.loadV2GroupList(true);
    expect(vm.initialCheckSqlMap[7]).toBe('UPDATE t SET n=2;');
    vm.$services.dbChangeV2Resubmit = jest.fn().mockResolvedValue({ success: true });
    vm.getTicketDetail = jest.fn();
    await vm.resubmitInitialChecks(group);
    expect(vm.$services.dbChangeV2Resubmit).toHaveBeenCalledWith({
      data: { ticketId: 100, groups: [{ groupId: 7, sqlContent: 'UPDATE t SET n=2;' }] }
    });
    expect(vm.$Message.success).toHaveBeenCalledWith('submission.accepted');
    expect(vm.initialCheckSqlMap[7]).toBeUndefined();
    expect(vm.v2ResubmitLoading).toBe(false);
  });

  it('preserves intentional empty drafts and rejects resubmitting them', async () => {
    const vm = context();
    vm.ticketDetail = { ticketType: 'PROD_DML' };
    const group = { groupId: 7, canEditInitialSql: true, sqlContent: 'original SQL' };
    vm.$services.dbChangeV2GroupList = jest.fn().mockResolvedValue({ success: true, data: [group] });
    await vm.loadV2GroupList();
    vm.initialCheckSqlMap[7] = '';
    await vm.loadV2GroupList(true);
    expect(vm.initialCheckSqlMap[7]).toBe('');
    vm.$services.dbChangeV2Resubmit = jest.fn();
    await vm.resubmitInitialChecks(group);
    expect(vm.$services.dbChangeV2Resubmit).not.toHaveBeenCalled();
    expect(vm.$Message.warning).toHaveBeenCalledWith('gov-v2-resubmit-empty');
  });

  it('confirms deleting an initial group and submits the other edited database drafts together', async () => {
    const vm = context();
    vm.ticketId = 100;
    vm.v2GroupList = [
      { groupId: 1, canEditInitialSql: true },
      { groupId: 2, canEditInitialSql: true }
    ];
    vm.initialCheckSqlMap = { 1: '', 2: 'corrected SQL' };
    vm.$Modal = { confirm: jest.fn(), remove: jest.fn() };
    vm.$services.dbChangeV2Resubmit = jest.fn().mockResolvedValue({ success: true });
    vm.getTicketDetail = jest.fn();
    vm.confirmDeleteInitialGroup(vm.v2GroupList[0]);
    expect(vm.$services.dbChangeV2Resubmit).not.toHaveBeenCalled();
    await vm.$Modal.confirm.mock.calls[0][0].onOk();
    expect(vm.$services.dbChangeV2Resubmit).toHaveBeenCalledWith({
      data: {
        ticketId: 100,
        groups: [
          { groupId: 1, deleted: true },
          { groupId: 2, sqlContent: 'corrected SQL' }
        ]
      }
    });
    expect(vm.initialCheckSqlMap).toEqual({});
    expect(vm.$Modal.remove).toHaveBeenCalledTimes(1);
    vm.v2GroupList = [{ groupId: 2, canEditInitialSql: true }];
    vm.$Modal.confirm.mockClear();
    vm.confirmDeleteInitialGroup(vm.v2GroupList[0]);
    expect(vm.$Modal.confirm).not.toHaveBeenCalled();
    expect(vm.$Message.warning).toHaveBeenCalledWith('submission.keepOneGroup');
  });

  it('retains all drafts when resubmission fails and releases loading', async () => {
    const vm = context();
    vm.v2GroupList = [
      { groupId: 1, canEditInitialSql: true },
      { groupId: 2, canEditInitialSql: true }
    ];
    vm.initialCheckSqlMap = { 1: 'first edit', 2: 'second edit' };
    vm.$services.dbChangeV2Resubmit = jest.fn().mockRejectedValue(new Error('offline'));
    await expect(vm.resubmitInitialChecks(vm.v2GroupList[0])).rejects.toThrow('offline');
    expect(vm.initialCheckSqlMap).toEqual({ 1: 'first edit', 2: 'second edit' });
    expect(vm.v2ResubmitLoading).toBe(false);
  });

  it('retries failed checks once and releases loading on failure', async () => {
    const vm = context();
    vm.ticketId = 100;
    let finish;
    vm.$services.dbChangeV2RetryChecks = jest.fn(
      () =>
        new Promise((resolve) => {
          finish = resolve;
        })
    );
    vm.getTicketDetail = jest.fn();
    const request = vm.retrySubmissionChecks();
    await vm.retrySubmissionChecks();
    expect(vm.$services.dbChangeV2RetryChecks).toHaveBeenCalledTimes(1);
    finish({ success: false });
    await request;
    expect(vm.retryChecksLoading).toBe(false);
    expect(vm.getTicketDetail).not.toHaveBeenCalled();
  });

  it('keeps rejected suffix rows editable in PRECHECK_FAILED while the committed prefix stays locked', () => {
    const vm = context();
    vm.ticketDetail = { ticketStatus: 'PRECHECK_FAILED', ownerUid: 'applicant' };
    const group = {
      executionModelVersion: 2,
      execStatus: 'FAILED',
      canVerifyExecution: true,
      acceptedSql: 'UPDATE c SET n=2;',
      acceptedUnits: ['UPDATE c SET n=2;'],
      execution: {
        revision: 3,
        resumeFromUnitId: 'b',
        activeAttemptId: null,
        units: [
          { editable: false, unit: { unitId: 'a' } },
          { editable: true, unit: { unitId: 'b' } }
        ]
      }
    };
    expect(vm.canReviseExecutionGroup(group)).toBe(true);
    vm.initialExecutionDraftRows = TicketDetail.methods.initialExecutionDraftRows.bind(vm);
    expect(vm.initialExecutionDraftRows(group).map((row) => row.sql)).toEqual(['UPDATE c SET n=2;']);
    vm.ticketDetail.ticketStatus = 'PRECHECK_PENDING';
    expect(vm.canReviseExecutionGroup(group)).toBe(false);
  });

  it('opens the actual ticket detail from a ledger row and returns to the ledger', () => {
    const $router = { push: jest.fn() };
    Ledger.methods.goTicketDetail.call({ $router }, { ticketId: 42 });
    expect($router.push).toHaveBeenLastCalledWith({ path: '/ticket/42', query: { from: 'ledger' } });
    TicketDetail.methods.handleBack.call({ $router, $route: { query: { from: 'ledger' } } });
    expect($router.push).toHaveBeenLastCalledWith('/dbChange/ledger');
    TicketDetail.methods.handleBack.call({ $router, $route: { query: {} } });
    expect($router.push).toHaveBeenLastCalledWith('/ticket');
    $router.push.mockClear();
    Ledger.methods.goTicketDetail.call({ $router }, null);
    Ledger.methods.goTicketDetail.call({ $router }, {});
    expect($router.push).not.toHaveBeenCalled();
  });

  it('preserves SQL detail while the base response has arrived and SQL detail is still pending', async () => {
    const vm = context();
    vm.ticketDetail = { riskLevel: 'HIGH', rollBackSql: 'SELECT 1', ticketMessage: 'parse message', ticketProcessVOList: [] };
    const original = vm.ticketDetail;
    vm.ticketSqlContentInitialized = true;
    vm.$services.rdpTicketQueryTicketBaseInfo = jest.fn().mockResolvedValue({
      success: true,
      data: { approBiz: 'DM_CHANGE', ticketStatus: 'WAIT_EXEC', ticketMessage: null, ticketProcessVOList: [] }
    });
    let finishSql;
    vm.$services.dmTicketQueryQueryTicketDetail = jest.fn().mockImplementation(
      () =>
        new Promise((resolve) => {
          finishSql = resolve;
        })
    );

    const pending = vm.getTicketDetail('auto');
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(vm.ticketDetail).toBe(original);
    expect(vm.ticketDetail.riskLevel).toBe('HIGH');
    expect(vm.ticketDetail.rollBackSql).toBe('SELECT 1');
    expect(vm.ticketDetail.ticketMessage).toBe('parse message');
    expect(vm.loading).toBe(false);
    finishSql({ success: true, data: { riskLevel: 'LOW', rollBackSql: '', impactScopeText: '' } });
    await pending;
    expect(vm.ticketDetail.riskLevel).toBe('LOW');
    expect(vm.ticketDetail.rollBackSql).toBe('');
    expect(vm.$services.dmTicketQueryQueryTicketDetail).toHaveBeenCalledWith(expect.objectContaining({ modal: false }));
  });

  it('retains unchanged group rows and edited SQL when another group progresses', async () => {
    const vm = context();
    vm.ticketDetail = { ticketType: 'PRE_DDL', ticketStatus: 'REVISION' };
    vm.v2GroupList = [
      {
        groupId: 1,
        execStatus: 'FAILED',
        executionModelVersion: 2,
        canVerifyExecution: true,
        sqlContent: 'old sql',
        execution: { revision: 1, status: 'FAILED', editableSql: 'old sql', resumeFromUnitId: 'a', units: [{ editable: true }] }
      },
      { groupId: 2, execStatus: 'EXECUTING' }
    ];
    vm.v2ResubmitSqlMap = { 1: 'edited sql' };
    const first = vm.v2GroupList[0];
    vm.$services.dbChangeV2GroupList = jest.fn().mockResolvedValue({
      success: true,
      data: [
        {
          groupId: 1,
          execStatus: 'FAILED',
          executionModelVersion: 2,
          canVerifyExecution: true,
          sqlContent: 'old sql',
          execution: { revision: 1, status: 'FAILED', editableSql: 'old sql', resumeFromUnitId: 'a', units: [{ editable: true }] }
        },
        { groupId: 2, execStatus: 'SUCCESS' },
        {
          groupId: 3,
          execStatus: 'FAILED',
          executionModelVersion: 2,
          canVerifyExecution: true,
          sqlContent: 'newly failed sql',
          execution: { revision: 1, status: 'FAILED', editableSql: 'newly failed sql', resumeFromUnitId: 'c', units: [{ editable: true }] }
        }
      ]
    });
    await vm.loadV2GroupList(true);
    expect(vm.v2GroupList[0]).toBe(first);
    expect(vm.v2GroupList[1].execStatus).toBe('SUCCESS');
    expect(vm.v2ResubmitSqlMap).toEqual({ 1: 'edited sql', 3: 'newly failed sql' });
    const rows = vm.v2GroupList;
    await vm.loadV2GroupList(true);
    expect(vm.v2GroupList).toBe(rows);
  });

  it('keeps per-unit edits, deletes and inserted SQL through background polling', async () => {
    const vm = context();
    vm.initialExecutionDraftRows = TicketDetail.methods.initialExecutionDraftRows.bind(vm);
    vm.ticketDetail = { ticketType: 'PRE_DDL', ticketStatus: 'REVISION' };
    const group = {
      groupId: 10,
      executionModelVersion: 2,
      execStatus: 'FAILED',
      canVerifyExecution: true,
      execution: {
        revision: 1,
        status: 'UNKNOWN',
        resumeFromUnitId: 'b',
        editableSql: 'UPDATE b SET n=1;\nDELETE FROM c;',
        units: [
          { editable: false, status: 'SUCCESS', unit: { unitId: 'a', statements: [{ sql: 'UPDATE a SET n=1' }] } },
          { editable: true, status: 'UNKNOWN', unit: { unitId: 'b', statements: [{ sql: 'UPDATE b SET n=1' }] } },
          { editable: true, status: 'PENDING', unit: { unitId: 'c', statements: [{ sql: 'DELETE FROM c;' }] } }
        ]
      }
    };
    vm.$services.dbChangeV2GroupList = jest.fn().mockResolvedValue({ success: true, data: [group] });
    await vm.loadV2GroupList();
    expect(vm.v2ResubmitUnitsMap[10].map((row) => row.unitId)).toEqual(['b', 'c']);
    const draft = [
      { key: 'c', unitId: 'c', sql: 'DELETE FROM c;' },
      { key: 'new', sql: 'UPDATE d SET n=2 -- comment' }
    ];
    vm.updateExecutionDraftRows(group, draft);
    await vm.loadV2GroupList(true);
    expect(vm.v2ResubmitUnitsMap[10]).toEqual(draft);
    expect(vm.v2ResubmitSqlMap[10]).toBe('DELETE FROM c;\nUPDATE d SET n=2 -- comment\n;');
    expect(vm.v2ResubmitSqlMap[10]).not.toContain('UPDATE a');
    vm.ticketId = 5;
    vm.v2ResubmitGroupId = 10;
    vm.v2ResubmitReason = 'Checked the database; B already applied';
    vm.$services.dbChangeV2Resubmit = jest.fn().mockResolvedValue({ success: false });
    await vm.handleResubmitSubmit();
    expect(vm.$services.dbChangeV2Resubmit).toHaveBeenCalledWith(
      expect.objectContaining({
        data: expect.objectContaining({ groups: [expect.objectContaining({ replacementUnits: draft.map((row) => row.sql) })] })
      })
    );
    vm.$services.dbChangeV2Resubmit.mockClear();
    vm.updateExecutionDraftRows(group, [{ key: 'empty', sql: '' }]);
    await vm.handleResubmitSubmit();
    expect(vm.$services.dbChangeV2Resubmit).not.toHaveBeenCalled();
  });

  it('seeds resubmit units from the execution plan when a legacy revision has acceptedSql but no acceptedUnits', async () => {
    const vm = context();
    vm.initialExecutionDraftRows = TicketDetail.methods.initialExecutionDraftRows.bind(vm);
    vm.ticketDetail = { ticketStatus: 'REVISION', ownerUid: 'applicant' };
    vm.ticketId = 100;
    const group = {
      groupId: 10,
      executionModelVersion: 2,
      execStatus: 'FAILED',
      canVerifyExecution: true,
      acceptedSql: 'UPDATE b SET n=2;',
      execution: {
        revision: 2,
        resumeFromUnitId: 'b',
        activeAttemptId: null,
        units: [
          { editable: false, unit: { unitId: 'a', statements: [{ sql: 'UPDATE a SET n=1;' }] } },
          { editable: true, unit: { unitId: 'b', statements: [{ sql: 'UPDATE b SET n=2;' }] } }
        ]
      }
    };
    expect(vm.initialExecutionDraftRows(group)).toEqual([{ key: 'b', unitId: 'b', sql: 'UPDATE b SET n=2;' }]);
    vm.v2GroupList = [group];
    vm.v2ResubmitUnitsMap[10] = vm.initialExecutionDraftRows(group);
    vm.v2ResubmitSqlMap[10] = 'UPDATE b SET n=2;';
    vm.v2ResubmitExecutionMap[10] = { expectedRevision: 2, resumeFromUnitId: 'b' };
    vm.v2ResubmitGroupId = 10;
    vm.v2ResubmitReason = '';
    vm.$services.dbChangeV2Resubmit = jest.fn().mockResolvedValue({ success: true });
    vm.getTicketDetail = jest.fn();
    vm.loadV2GroupList = jest.fn();
    await vm.handleResubmitSubmit();
    expect(vm.$services.dbChangeV2Resubmit).toHaveBeenCalledWith(
      expect.objectContaining({
        data: expect.objectContaining({ groups: [expect.objectContaining({ replacementUnits: ['UPDATE b SET n=2;'] })] })
      })
    );
  });

  it('preserves loaded release summary on a failed refresh', async () => {
    const vm = context();
    vm.ticketDetail = { releaseId: 1 };
    vm.releaseSummary = { id: 1, status: 'APPROVING' };
    const summary = vm.releaseSummary;
    vm.$services.govReleaseDetail = jest.fn().mockResolvedValue({ success: false });
    await vm.loadReleaseSummary();
    expect(vm.releaseSummary).toBe(summary);
    vm.$services.govReleaseDetail.mockRejectedValue(new Error('offline'));
    await vm.loadReleaseSummary();
    expect(vm.releaseSummary).toBe(summary);
  });

  it('clears manual refresh loading after a transport failure', async () => {
    const vm = context();
    vm.$services.rdpTicketQueryTicketBaseInfo = jest.fn().mockRejectedValue(new Error('offline'));
    await expect(vm.getTicketDetail('refresh')).rejects.toThrow('offline');
    expect(vm.loading).toBe(false);
  });

  it('retries background refresh after a transport failure without clearing displayed content', async () => {
    const vm = context();
    vm.ticketDetail = { ticketStatus: 'WAIT_EXEC' };
    vm.getTicketDetail = jest.fn().mockRejectedValue(new Error('offline'));
    vm.scheduleTicketAutoRefresh = jest.fn();
    await vm.refreshTicketAutomatically();
    expect(vm.scheduleTicketAutoRefresh).toHaveBeenCalledTimes(1);
    expect(vm.ticketDetail.ticketStatus).toBe('WAIT_EXEC');
  });

  it('uses backend return eligibility together with the existing request permission', () => {
    const canReturn = TicketDetail.computed.canReturnTicket;
    expect(canReturn.call({ myAuth: ['RDP_WORKER_ORDER_REQUEST'], v2GroupList: [{ canReturnForRevision: true }] })).toBe(true);
    expect(canReturn.call({ myAuth: [], v2GroupList: [{ canReturnForRevision: true }] })).toBe(false);
    expect(canReturn.call({ myAuth: ['RDP_WORKER_ORDER_REQUEST'], v2GroupList: [{ canReturnForRevision: false }] })).toBe(false);
    expect(TicketDetail.watch.canReturnTicket).toBeUndefined();
  });

  it('initializes revision SQL from only editable suffix and retains the original version during polling', async () => {
    const vm = context();
    vm.ticketDetail = { ticketType: 'PRE_DDL', ticketStatus: 'REVISION' };
    const group = {
      groupId: 10,
      execStatus: 'FAILED',
      executionModelVersion: 2,
      canVerifyExecution: true,
      sqlContent: 'successful A; failed B;',
      execution: {
        planId: 20,
        revision: 1,
        status: 'FAILED',
        editableSql: 'failed B;',
        resumeFromUnitId: 'b',
        units: [{ status: 'FAILED', editable: true }]
      }
    };
    vm.$services.dbChangeV2GroupList = jest.fn().mockResolvedValue({ success: true, data: [group] });
    await vm.loadV2GroupList();
    expect(vm.v2ResubmitSqlMap[10]).toBe('failed B;');
    expect(vm.v2ResubmitExecutionMap[10]).toEqual({ expectedRevision: 1, resumeFromUnitId: 'b' });
    vm.v2ResubmitSqlMap[10] = 'revised B;';
    vm.$services.dbChangeV2GroupList.mockResolvedValue({ success: true, data: [{ ...group, execution: { ...group.execution, revision: 2 } }] });
    await vm.loadV2GroupList(true);
    expect(vm.v2ResubmitSqlMap[10]).toBe('revised B;');
    expect(vm.v2ResubmitExecutionMap[10].expectedRevision).toBe(1);
  });

  it('sends only the editable suffix with the captured revision and accepts an omitted or blank reason', async () => {
    const vm = context();
    vm.ticketDetail = { ticketType: 'PRE_DDL', ticketStatus: 'REVISION' };
    vm.ticketId = 5;
    vm.v2GroupList = [
      {
        groupId: 10,
        execStatus: 'FAILED',
        executionModelVersion: 2,
        canVerifyExecution: true,
        execution: { planId: 20, revision: 1, status: 'FAILED', resumeFromUnitId: 'b', units: [{ status: 'FAILED', editable: true }] }
      }
    ];
    vm.v2ResubmitGroupId = 10;
    vm.v2ResubmitSqlMap = { 10: 'revised B;' };
    vm.v2ResubmitExecutionMap = { 10: { expectedRevision: 1, resumeFromUnitId: 'b' } };
    vm.$services.dbChangeV2Resubmit = jest.fn().mockResolvedValue({ success: false });
    await vm.handleResubmitSubmit();
    expect(vm.$services.dbChangeV2Resubmit).toHaveBeenLastCalledWith({
      data: {
        ticketId: 5,
        groups: [{ groupId: 10, expectedRevision: 1, resumeFromUnitId: 'b', replacementSql: 'revised B;' }],
        reason: undefined,
        rollBackSql: undefined
      }
    });
    vm.v2ResubmitReason = '   ';
    await vm.handleResubmitSubmit();
    expect(vm.$services.dbChangeV2Resubmit.mock.calls[1][0].data.reason).toBeUndefined();
    vm.v2ResubmitReason = 'correct failure after checking database';
    await vm.handleResubmitSubmit();
    expect(vm.$services.dbChangeV2Resubmit).toHaveBeenCalledWith({
      data: {
        ticketId: 5,
        groups: [{ groupId: 10, expectedRevision: 1, resumeFromUnitId: 'b', replacementSql: 'revised B;' }],
        reason: 'correct failure after checking database',
        rollBackSql: undefined
      }
    });
    vm.$services.dbChangeV2Resubmit.mockClear();
    vm.v2GroupList[0].execution.revision = 2;
    await vm.handleResubmitSubmit();
    expect(vm.$services.dbChangeV2Resubmit).not.toHaveBeenCalled();
    expect(vm.$Message.warning).toHaveBeenLastCalledWith('sqlExecution.staleVerification');
  });

  it('allows stopped unknown outcomes to return and edit, but blocks active executions', () => {
    const vm = context();
    vm.ticketDetail = { ticketStatus: 'REVISION' };
    const group = {
      groupId: 10,
      execStatus: 'FAILED',
      executionModelVersion: 2,
      canVerifyExecution: true,
      canReturnForRevision: true,
      execution: { revision: 1, status: 'UNKNOWN', resumeFromUnitId: 'b', units: [{ status: 'UNKNOWN', editable: true }] }
    };
    expect(vm.executionGroupAvailable(group)).toBe(true);
    expect(vm.canReviseExecutionGroup(group)).toBe(true);
    expect(TicketDetail.computed.canReturnTicket.call({ myAuth: ['RDP_WORKER_ORDER_REQUEST'], v2GroupList: [group] })).toBe(true);
    group.execution.activeAttemptId = 'active';
    expect(vm.executionGroupAvailable(group)).toBe(false);
    expect(vm.canReviseExecutionGroup(group)).toBe(false);
    group.execution.status = 'RUNNING';
    expect(TicketDetail.computed.canReturnTicket.call({ myAuth: ['RDP_WORKER_ORDER_REQUEST'], v2GroupList: [group] })).toBe(false);
  });

  it('never initializes full SQL drafts for legacy groups or model2 groups with missing execution data', async () => {
    const vm = context();
    vm.ticketDetail = { ticketType: 'PRE_DDL', ticketStatus: 'REVISION' };
    const legacy = { groupId: 1, execStatus: 'FAILED', sqlContent: 'already executed A; failed B;', canVerifyExecution: true };
    const unavailable = { ...legacy, groupId: 2, executionModelVersion: 2 };
    vm.$services.dbChangeV2GroupList = jest.fn().mockResolvedValue({ success: true, data: [legacy, unavailable] });
    await vm.loadV2GroupList();
    expect(vm.v2ResubmitSqlMap).toEqual({});
    expect(vm.canReviseExecutionGroup(legacy)).toBe(false);
    expect(vm.canReviseExecutionGroup(unavailable)).toBe(false);
    expect(vm.executionGroupAvailable(unavailable)).toBe(false);
    expect(vm.executionGroupAvailable(legacy)).toBe(true);
    vm.openResubmitModal(1);
    expect(vm.showResubmitModal).toBe(false);
  });

  it('allows only the owner to revise a failed database and preserves multiline suffix text', async () => {
    const vm = context();
    vm.ticketDetail = { ticketType: 'PRE_DDL', ticketStatus: 'REVISION' };
    const suffix = 'UPDATE t\nSET value = 2\nWHERE id = 1;\n\nDELETE FROM t WHERE id = 3;';
    const group = {
      groupId: 1,
      execStatus: 'FAILED',
      executionModelVersion: 2,
      canVerifyExecution: false,
      execution: { revision: 1, status: 'FAILED', editableSql: suffix, resumeFromUnitId: 'b', units: [{ editable: true }] }
    };
    expect(vm.canReviseExecutionGroup(group)).toBe(false);
    group.canVerifyExecution = true;
    expect(vm.canReviseExecutionGroup(group)).toBe(true);
    vm.$services.dbChangeV2GroupList = jest.fn().mockResolvedValue({ success: true, data: [group] });
    await vm.loadV2GroupList();
    expect(vm.v2ResubmitSqlMap[1]).toBe(suffix);
    expect(vm.canReviseExecutionGroup({ ...group, execStatus: 'SUCCESS' })).toBe(false);
    vm.myAuth = [];
    expect(vm.canReviseExecutionGroup(group)).toBe(false);
  });

  it('uses each selected database full SQL for viewing and copying without the ticket first-group endpoint', async () => {
    const vm = context();
    vm.copyText = jest.fn();
    vm.$services.dmTicketPreviewApprovalSql = jest.fn();
    const first = { groupId: 1, sqlContent: 'db1 sql' };
    const second = { groupId: 2, sqlContent: 'old sql', execution: { fullSql: 'db2 A;\ndb2 B;' } };
    vm.handleShowGroupContent(second);
    expect(vm.selectedSqlGroup).toEqual(second);
    expect(vm.groupSqlContent(vm.selectedSqlGroup)).toBe('db2 A;\ndb2 B;');
    await vm.handleCopyGroupSql(first);
    await vm.handleCopyGroupSql(second);
    expect(vm.copyText.mock.calls).toEqual([['db1 sql'], ['db2 A;\ndb2 B;']]);
    expect(vm.$services.dmTicketPreviewApprovalSql).not.toHaveBeenCalled();
    vm.handleShowTicketContentModal();
    expect(vm.selectedSqlGroup).toBeNull();
  });
  it('renders only the grouped SQL section and a multiline editable suffix for the failed database', () => {
    const vm = context();
    vm.ticketType = 'DM_CHANGE';
    vm.ticketDetail = { ticketType: 'PRE_DDL', ticketStatus: 'REVISION', ticketProcessVOList: [], rollBackSql: 'ROLLBACK', impactScopeText: 'scope' };
    vm.v2GroupList = [
      {
        groupId: 1,
        dbName: 'first',
        executionModelVersion: 2,
        canVerifyExecution: true,
        execStatus: 'SUCCESS',
        execution: { status: 'SUCCESS', fullSql: 'done;', units: [] }
      },
      {
        groupId: 2,
        dbName: 'second',
        executionModelVersion: 2,
        canVerifyExecution: true,
        execStatus: 'FAILED',
        execution: {
          status: 'FAILED',
          fullSql: 'done;\nfailed;',
          editableSql: 'failed;\npending;',
          resumeFromUnitId: 'b',
          units: [{ editable: true }]
        }
      },
      { groupId: 3, dbName: 'legacy', execStatus: 'FAILED', sqlContent: 'whole legacy sql' },
      { groupId: 4, dbName: 'missing', executionModelVersion: 2, execStatus: 'FAILED', sqlContent: 'whole missing sql' }
    ];
    vm.v2ResubmitSqlMap = { 2: 'failed;\npending;' };
    for (const [name, getter] of Object.entries(TicketDetail.computed)) {
      if (['userInfo', 'myAuth', 'dmGlobalSetting', 'ticketProgressSteps'].includes(name)) continue;
      Object.defineProperty(vm, name, { configurable: true, get: () => getter.call(vm) });
    }
    vm.dmGlobalSetting = {};
    const renderWarning = jest.spyOn(console, 'warn').mockImplementation(() => {});
    const tree = TicketDetail.render.call(vm, vm, [], {}, {}, vm, vm);
    renderWarning.mockRestore();
    const nodes = [];
    const visit = (node) => {
      if (!node || typeof node !== 'object') return;
      nodes.push(node);
      if (Array.isArray(node.children)) node.children.forEach(visit);
      else if (node.children?.['pending-editor']) node.children['pending-editor']({ rows: [] }).forEach(visit);
    };
    visit(tree);
    const classContains = (node, value) => JSON.stringify(node.props?.class || '').includes(value);
    expect(nodes.filter((node) => classContains(node, 'ticket-sql-section'))).toHaveLength(0);
    expect(nodes.filter((node) => classContains(node, 'gov-v2-group-section'))).toHaveLength(1);
    const unitTables = nodes.filter((node) => node.props?.editable === true);
    expect(unitTables).toHaveLength(1);
    unitTables[0].props['onUpdate:draftRows']([{ key: 'b', sql: '\nupdated;\n' }]);
    expect(vm.v2ResubmitSqlMap[2]).toBe('updated;');
    expect(vm.v2ResubmitUnitsMap[2][0].sql).toBe('\nupdated;\n');
    expect(nodes.some((node) => node.children === 'sqlExecution.legacyRevisionUnavailable')).toBe(true);
    expect(nodes.some((node) => node.children === 'sqlExecution.executionUnavailable')).toBe(true);
    expect(nodes.some((node) => node.children === 'sqlExecution.legacyExecutionUnavailable')).toBe(true);
    const unavailableSections = nodes.filter((node) => classContains(node, 'gov-v2-group-row__unavailable'));
    expect(unavailableSections).toHaveLength(2);
    for (const section of unavailableSections) {
      const descendants = [];
      const descend = (node) => {
        if (!node || typeof node !== 'object') return;
        descendants.push(node);
        if (Array.isArray(node.children)) node.children.forEach(descend);
      };
      descend(section);
      expect(descendants.filter((node) => node.props?.['data-execution-section']).map((node) => node.props['data-execution-section'])).toEqual([
        'applied',
        'pending'
      ]);
      expect(descendants.some((node) => node.children === 'sqlExecution.appliedEvidenceUnavailable')).toBe(true);
      expect(descendants.some((node) => node.children === 'sqlExecution.pendingEvidenceUnavailable')).toBe(true);
      expect(descendants.some((node) => node.children === 'sqlExecution.originalSqlTitle')).toBe(true);
      expect(descendants.filter((node) => node.type === 'table')).toHaveLength(0);
      expect(descendants.filter((node) => node.props?.['read-only'] === false)).toHaveLength(0);
    }

    vm.v2GroupList[1].execution.activeAttemptId = 'retained-claim';
    expect(vm.canReviseExecutionGroup(vm.v2GroupList[1])).toBe(false);
  });

  it('does not show the unit-plan fallback for a segmented (ghost) group', () => {
    const vm = context();
    vm.ticketId = 101;
    vm.ticketDetail = { ticketType: 'PRE_DDL', ticketStatus: 'FINISHED', ownerUid: 'applicant', dataSourceType: 'MySQL' };
    // segments deliberately skip execution-model-2: the plan/runtime segment list is the surface
    vm.v2GroupList = [
      {
        groupId: 9,
        execStatus: 'SUCCESS',
        executionModelVersion: null,
        sqlContent: 'ALTER TABLE t ADD COLUMN c INT;',
        precheckResult: JSON.stringify({ segments: [{ segIdx: 1, type: 'GHOST', stmtIndex: 1, table: 't' }] })
      }
    ];
    for (const [name, getter] of Object.entries(TicketDetail.computed)) {
      if (['userInfo', 'myAuth', 'dmGlobalSetting', 'ticketProgressSteps'].includes(name)) continue;
      Object.defineProperty(vm, name, { configurable: true, get: () => getter.call(vm) });
    }
    vm.dmGlobalSetting = {};
    const renderWarning = jest.spyOn(console, 'warn').mockImplementation(() => {});
    const tree = TicketDetail.render.call(vm, vm, [], {}, {}, vm, vm);
    renderWarning.mockRestore();
    const nodes = [];
    const visit = (node) => {
      if (!node || typeof node !== 'object') return;
      nodes.push(node);
      if (Array.isArray(node.children)) node.children.forEach(visit);
    };
    visit(tree);
    expect(nodes.some((node) => node.children === 'sqlExecution.legacyExecutionUnavailable')).toBe(false);
    expect(nodes.some((node) => node.children === 'sqlExecution.executionUnavailable')).toBe(false);
    expect(nodes.filter((node) => JSON.stringify(node.props?.class || '').includes('gov-v2-group-row__unavailable'))).toHaveLength(0);
  });
  it('submits one failed database without erasing another database revision draft', async () => {
    const vm = context();
    vm.ticketDetail = { ticketType: 'PRE_DDL', ticketStatus: 'REVISION' };
    const makeGroup = (groupId) => ({
      groupId,
      execStatus: 'FAILED',
      executionModelVersion: 2,
      canVerifyExecution: true,
      execution: { revision: 1, status: 'FAILED', editableSql: `db${groupId} pending;`, resumeFromUnitId: `u${groupId}`, units: [{ editable: true }] }
    });
    vm.v2GroupList = [makeGroup(1), makeGroup(2)];
    vm.v2ResubmitSqlMap = { 1: 'db1 corrected;', 2: 'db2 unfinished draft;\nnext;' };
    vm.v2ResubmitExecutionMap = { 1: { expectedRevision: 1, resumeFromUnitId: 'u1' }, 2: { expectedRevision: 1, resumeFromUnitId: 'u2' } };
    vm.v2ResubmitGroupId = 1;
    vm.v2ResubmitReason = '';

    vm.$services.dbChangeV2Resubmit = jest.fn().mockResolvedValue({ success: true });
    vm.getTicketDetail = jest.fn();
    vm.$services.dbChangeV2GroupList = jest
      .fn()
      .mockResolvedValue({ success: true, data: [{ ...makeGroup(1), execStatus: 'PENDING' }, makeGroup(2)] });
    await vm.handleResubmitSubmit();
    expect(vm.$services.dbChangeV2Resubmit.mock.calls[0][0].data.groups).toEqual([
      { groupId: 1, expectedRevision: 1, resumeFromUnitId: 'u1', replacementSql: 'db1 corrected;' }
    ]);
    expect(vm.v2ResubmitSqlMap[2]).toBe('db2 unfinished draft;\nnext;');
    expect(vm.v2ResubmitExecutionMap[2]).toEqual({ expectedRevision: 1, resumeFromUnitId: 'u2' });
    expect(vm.v2ResubmitSqlMap[1]).toBeUndefined();
  });

  it('downloads the selected second database SQL without loading another group', () => {
    const vm = context();
    vm.ticketId = 8;
    const BlobType = global.Blob;
    global.Blob = jest.fn().mockImplementation((parts) => ({ parts }));
    const createUrl = URL.createObjectURL;
    const revokeUrl = URL.revokeObjectURL;
    URL.createObjectURL = jest.fn().mockReturnValue('blob:sql');
    URL.revokeObjectURL = jest.fn();
    const link = { click: jest.fn() };
    const createElement = jest.spyOn(document, 'createElement').mockReturnValue(link);
    vm.handleDownloadGroupSql({ groupId: 2, sqlContent: 'db2 A;\n  db2 B;' });
    expect(global.Blob).toHaveBeenCalledWith(['db2 A;\n  db2 B;'], { type: 'text/plain;charset=utf-8' });
    expect(link.download).toBe('ticket-8-group-2.sql');
    expect(link.click).toHaveBeenCalledTimes(1);
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:sql');
    global.Blob = BlobType;
    URL.createObjectURL = createUrl;
    URL.revokeObjectURL = revokeUrl;
    createElement.mockRestore();
  });
});

describe('Withdrawn release actions', () => {
  it('locks cancelled releases and legacy releases whose approval was cancelled', () => {
    expect(ReleaseDetail.computed.releaseWithdrawn.call({ detail: { status: 'CANCELLED' } })).toBe(true);
    expect(ReleaseDetail.computed.releaseWithdrawn.call({ detail: { status: 'APPROVING' }, approvalBaseInfo: { ticketStatus: 'CANCELED' } })).toBe(
      true
    );
    expect(ReleaseDetail.computed.releaseWithdrawn.call({ detail: { status: 'RETURNED' } })).toBe(false);
    expect(ReleaseDetail.computed.releaseWithdrawn.call({ detail: { status: 'RETURNED' }, approvalBaseInfo: { ticketStatus: 'CANCELED' } })).toBe(
      false
    );
    expect(ReleaseDetail.computed.releaseWithdrawn.call({ detail: { status: 'APPROVING' } })).toBe(false);
  });

  it('blocks every mutation handler after withdrawal without invoking any service', async () => {
    const vm = { releaseWithdrawn: true, detail: { approvalId: 55 }, $services: {}, $Modal: { confirm: jest.fn() } };
    const handlers = [
      'openOverrideModal',
      'handleOverrideGrantSubmit',
      'handleRevokeOverride',
      'openRouteOverrideModal',
      'handleRouteOverrideGrantSubmit',
      'handleReissueFlow',
      'openStmtRevision',
      'submitStmtRevision',
      'handleRetryStmt',
      'openReturnStmtModal',
      'handleReturnStmtSubmit',
      'openReturnModal',
      'handleReturnSubmit',
      'openResubmitModal',
      'handleResubmitSubmit'
    ];
    for (const name of handlers) await ReleaseDetail.methods[name].call(vm);
    expect(vm.$Modal.confirm).not.toHaveBeenCalled();
    expect(vm.showOverrideModal).toBeUndefined();
    expect(vm.showResubmitModal).toBeUndefined();
  });

  it('closes open action dialogs when polling observes withdrawal', () => {
    const vm = {};
    const dialogs = [
      'showStmtRevision',
      'showReturnStmtModal',
      'showReturnModal',
      'showResubmitModal',
      'showOverrideModal',
      'showRouteOverrideModal'
    ];
    dialogs.forEach((name) => {
      vm[name] = true;
    });
    ReleaseDetail.watch.releaseWithdrawn.call(vm, true);
    dialogs.forEach((name) => expect(vm[name]).toBe(false));
  });
});

describe('Production release administrator return', () => {
  function releaseContext(userInfo = { uid: 'applicant' }, status = 'APPROVING') {
    const vm = reactive(ReleaseDetail.data());
    for (const [name, method] of Object.entries(ReleaseDetail.methods)) vm[name] = method.bind(vm);
    vm.userInfo = userInfo;
    vm.detail = { status, creatorUid: 'applicant' };
    vm.releaseId = '42';
    vm.myAuth = [];
    for (const name of ['isPrimaryOrMaintainer', 'isReleaseAdministrator', 'canReturnRelease']) {
      Object.defineProperty(vm, name, { get: () => ReleaseDetail.computed[name].call(vm) });
    }
    vm.$services = { govReleaseReturn: jest.fn().mockResolvedValue({ success: true }) };
    vm.$Message = { warning: jest.fn(), success: jest.fn(), error: jest.fn() };
    vm.$t = (key) => key;
    vm.loadDetail = jest.fn();
    return vm;
  }

  it('restricts whole release return to administrators in returnable states', () => {
    for (const info of [{ accountType: 'PRIMARY_ACCOUNT' }, { isMaintainer: true }]) {
      for (const status of ['APPROVING', 'APPROVED']) expect(releaseContext(info, status).canReturnRelease).toBe(true);
      for (const status of ['EXECUTING', 'DONE', 'PARTIAL_FAILED', 'RETURNED', 'REJECTED', 'CANCELLED', 'REVISING', 'PAUSED']) {
        expect(releaseContext(info, status).canReturnRelease).toBe(false);
      }
    }
    expect(releaseContext().canReturnRelease).toBe(false);
    const approver = releaseContext();
    approver.myAuth = ['RDP_WORKER_ORDER_APPROVE'];
    expect(approver.canReturnRelease).toBe(true);
  });

  it('blocks applicant submissions and requires an administrator return reason', async () => {
    const applicant = releaseContext();
    applicant.returnReason = 'reason';
    applicant.openReturnModal();
    await applicant.handleReturnSubmit();
    expect(applicant.showReturnModal).toBe(false);
    expect(applicant.$services.govReleaseReturn).not.toHaveBeenCalled();
    const admin = releaseContext({ isMaintainer: true });
    admin.openReturnModal();
    admin.returnReason = '  ';
    await admin.handleReturnSubmit();
    expect(admin.$Message.warning).toHaveBeenCalledWith('gov-release-return-reason-required');
    expect(admin.$services.govReleaseReturn).not.toHaveBeenCalled();
  });

  it('submits the reason once and refreshes the release after success', async () => {
    const vm = releaseContext({ isMaintainer: true });
    vm.openReturnModal();
    vm.returnReason = '  autoOps event synchronization failed  ';
    const first = vm.handleReturnSubmit();
    await vm.handleReturnSubmit();
    await first;
    expect(vm.$services.govReleaseReturn).toHaveBeenCalledTimes(1);
    expect(vm.$services.govReleaseReturn).toHaveBeenCalledWith({ data: { releaseId: 42, reason: 'autoOps event synchronization failed' } });
    expect(vm.showReturnModal).toBe(false);
    expect(vm.returningRelease).toBe(false);
    expect(vm.loadDetail).toHaveBeenCalledTimes(1);
  });

  it('keeps the reason and modal available for retry after a failed request', async () => {
    const vm = releaseContext({ isMaintainer: true });
    vm.openReturnModal();
    vm.returnReason = 'event sync failed';
    vm.$services.govReleaseReturn.mockRejectedValue(new Error('offline'));
    await expect(vm.handleReturnSubmit()).rejects.toThrow('offline');
    expect(vm.showReturnModal).toBe(true);
    expect(vm.returnReason).toBe('event sync failed');
    expect(vm.returningRelease).toBe(false);
    expect(vm.loadDetail).not.toHaveBeenCalled();
  });
});

describe('Production release correction submission', () => {
  function releaseContext() {
    const vm = reactive(ReleaseDetail.data());
    for (const [name, method] of Object.entries(ReleaseDetail.methods)) vm[name] = method.bind(vm);
    vm.userInfo = { uid: 'applicant' };
    vm.myAuth = ['RDP_WORKER_ORDER_REQUEST'];
    vm.detail = { status: 'PARTIAL_FAILED', creatorUid: 'creator', stmtGroups: [] };
    Object.defineProperty(vm, 'releaseStopped', { get: () => ReleaseDetail.computed.releaseStopped.call(vm) });
    vm.$services = { govReleaseReviseStmt: jest.fn().mockResolvedValue({ success: true }) };
    vm.$Message = { success: jest.fn() };
    vm.$t = (key) => key;
    vm.loadDetail = jest.fn();
    return vm;
  }
  function snapshot() {
    return {
      id: 10,
      sourceOwnerUid: 'applicant',
      execStatus: 'REVISION',
      execution: {
        planId: 900,
        revision: 3,
        status: 'FAILED',
        units: [
          { unit: { unitId: 'done', statements: [{ sql: 'INSERT INTO t VALUES(1);' }] }, status: 'SUCCESS' },
          { unit: { unitId: 'failed', statements: [{ sql: 'INSERT INTO t VALUES(2);' }] }, status: 'FAILED' },
          { unit: { unitId: 'pending', statements: [{ sql: 'INSERT INTO t VALUES(3);' }] }, status: 'PENDING' }
        ]
      }
    };
  }
  it('sends only the failed unit modification or deletion and never sends pending SQL', async () => {
    const vm = releaseContext();
    const stmt = snapshot();
    vm.openStmtRevision(stmt);
    expect(vm.revisionRows.map((row) => row.unitId)).toEqual(['failed']);
    vm.revisionReason = 'fix failed SQL';
    vm.revisionRows[0].sql = 'INSERT INTO t VALUES(22);';
    await vm.submitStmtRevision();
    expect(vm.$services.govReleaseReviseStmt.mock.calls[0][0].data).toEqual({
      stmtId: 10,
      expectedRevision: 3,
      reason: 'fix failed SQL',
      unitChanges: [{ unitId: 'failed', sql: 'INSERT INTO t VALUES(22);', delete: false }]
    });
    vm.revisionRows = [];
    await vm.submitStmtRevision();
    expect(vm.$services.govReleaseReviseStmt.mock.calls[1][0].data.unitChanges).toEqual([{ unitId: 'failed', delete: true }]);
    expect(stmt.execution.units[2].unit.statements[0].sql).toBe('INSERT INTO t VALUES(3);');
  });
  it('hides correction actions until every database stops and checks applicant ownership', () => {
    const vm = releaseContext();
    const stmt = snapshot();
    stmt.execStatus = 'FAILED';
    vm.detail.stmtGroups = [{ stmts: [stmt] }];
    expect(vm.canReturnStmt(stmt)).toBe(true);
    vm.detail.stmtGroups.push({ stmts: [{ execStatus: 'EXECUTING' }] });
    expect(vm.canReturnStmt(stmt)).toBe(false);
    vm.detail.stmtGroups.pop();
    vm.detail.status = 'EXECUTING';
    expect(vm.canReturnStmt(stmt)).toBe(false);
    vm.detail.status = 'PARTIAL_FAILED';
    vm.userInfo.uid = 'other';
    expect(vm.canReturnStmt(stmt)).toBe(false);
    vm.userInfo.uid = 'applicant';
    stmt.execStatus = 'SUCCESS';
    expect(vm.canReturnStmt(stmt)).toBe(false);
  });
});

describe('Applicant unchanged execution retry', () => {
  function failedGroup() {
    return {
      groupId: 1,
      execStatus: 'FAILED',
      executionModelVersion: 2,
      canVerifyExecution: true,
      execution: {
        planId: 20,
        revision: 3,
        status: 'FAILED',
        units: [
          { status: 'SUCCESS', unit: { unitId: 'done' } },
          { status: 'FAILED', unit: { unitId: 'failed' } },
          { status: 'PENDING', unit: { unitId: 'pending' } }
        ]
      }
    };
  }
  it('allows applicant retry without processing rights and rejects unknown, active or returned SQL', () => {
    const vm = context();
    vm.ticketDetail = { ticketType: 'PRE_DDL', ticketStatus: 'EXEC_FAIL' };
    const group = failedGroup();
    expect(vm.canRetryInitialExecution(group)).toBe(true);
    group.execution.units[1].status = 'UNKNOWN';
    expect(vm.canRetryInitialExecution(group)).toBe(false);
    group.execution.units[1].status = 'FAILED';
    group.execution.activeAttemptId = 'active';
    expect(vm.canRetryInitialExecution(group)).toBe(false);
    group.execution.activeAttemptId = null;
    vm.ticketDetail.ticketStatus = 'REVISION';
    expect(vm.canRetryInitialExecution(group)).toBe(false);
    vm.ticketDetail.ticketStatus = 'EXEC_FAIL';
    vm.ticketDetail.ticketType = 'PROD_DML';
    expect(vm.canRetryInitialExecution(group)).toBe(false);
    vm.ticketDetail.ticketType = 'PRE_DDL';
    group.canVerifyExecution = false;
    expect(vm.canRetryInitialExecution(group)).toBe(false);
  });
  it('retries the original failed unit without sending SQL edits and releases loading on failure', async () => {
    const vm = context();
    vm.ticketDetail = { ticketType: 'PRE_DDL', ticketStatus: 'EXEC_FAIL' };
    vm.$Modal = { confirm: jest.fn(), remove: jest.fn() };
    vm.$services.dbChangeV2RetryExecutionUnit = jest.fn().mockResolvedValue({ success: true });
    vm.getTicketDetail = jest.fn();
    vm.v2ResubmitSqlMap = { 1: 'unsubmitted edit' };
    vm.confirmRetryExecution(failedGroup());
    await vm.$Modal.confirm.mock.calls[0][0].onOk();
    expect(vm.$services.dbChangeV2RetryExecutionUnit).toHaveBeenCalledWith({ data: { planId: 20, expectedRevision: 3, unitId: 'failed' } });
    expect(vm.getTicketDetail).toHaveBeenCalledWith('auto');
    expect(vm.v2ResubmitSqlMap[1]).toBe('unsubmitted edit');
    vm.$services.dbChangeV2RetryExecutionUnit.mockRejectedValue(new Error('offline'));
    await expect(vm.$Modal.confirm.mock.calls[0][0].onOk()).rejects.toThrow('offline');
    expect(vm.v2RetryLoading).toBe(false);
    expect(vm.$Modal.remove).toHaveBeenCalledTimes(2);
  });
});

describe('Release progress and source navigation', () => {
  it('groups each source ticket separately even without included-ticket metadata', () => {
    const groups = ReleaseDetail.computed.productionGroups.call({
      detail: { stmtGroups: [{ prodDsId: 1, prodDbName: 'db', stmts: [{ sourceTicketId: 10 }, { sourceTicketId: 11 }, { sourceTicketId: 10 }] }] }
    });
    expect(groups.map((group) => [group.sourceTicketId, group.stmts.length])).toEqual([
      [10, 2],
      [11, 1]
    ]);
    const router = { push: jest.fn() };
    ReleaseDetail.methods.goToTicket.call({ releaseId: 42, $router: router }, 10);
    expect(router.push).toHaveBeenCalledWith({ path: '/ticket/10', query: { from: 'release', releaseId: '42' } });
    TicketDetail.methods.handleBack.call({ $route: { query: { from: 'release', releaseId: '42' } }, $router: router });
    expect(router.push).toHaveBeenLastCalledWith('/dbChange/release/42');
  });
  it('refreshes external progress silently and stops polling on terminal status or unmount', async () => {
    jest.useFakeTimers();
    const vm = reactive(ReleaseDetail.data());
    vm.releaseId = 42;
    vm.$services = { govReleaseDetail: jest.fn().mockResolvedValue({ success: true, data: { status: 'EXECUTING' } }) };
    vm.loadApprovalOutbound = jest.fn();
    vm.loadOverrides = jest.fn();
    vm.loadRouteOverrides = jest.fn();
    vm.loadStmtUnits = jest.fn();
    vm.detailSqlChars = jest.fn().mockReturnValue(0);
    vm.loadDetail = ReleaseDetail.methods.loadDetail.bind(vm);
    vm.scheduleAutoRefresh = ReleaseDetail.methods.scheduleAutoRefresh.bind(vm);
    await vm.loadDetail();
    expect(jest.getTimerCount()).toBe(1);
    vm.$services.govReleaseDetail.mockResolvedValue({ success: true, data: { status: 'DONE' } });
    await vm.loadDetail(true);
    expect(vm.$services.govReleaseDetail).toHaveBeenLastCalledWith({
      data: { releaseId: 42, includeSql: true, includePreview: true },
      modal: false
    });
    expect(vm.detail.status).toBe('DONE');
    expect(jest.getTimerCount()).toBe(0);
    vm.detail.status = 'PARTIAL_FAILED';
    vm.$services.govReleaseDetail.mockRejectedValue(new Error('offline'));
    await expect(vm.loadDetail(true)).rejects.toThrow('offline');
    expect(vm.detail.status).toBe('PARTIAL_FAILED');
    expect(jest.getTimerCount()).toBe(1);
    ReleaseDetail.beforeUnmount.call(vm);
    expect(jest.getTimerCount()).toBe(0);
    jest.useRealTimers();
  });
  it('shows failed and retried execution while preserving the selected historical step', () => {
    const vm = reactive({
      ...TicketProgress.data(),
      $t: (key) => key,
      ticket: {
        ticketStatus: 'EXEC_FAIL',
        gmtCreate: 'created',
        userName: 'creator',
        ticketProcessVOList: [
          {
            ticketProcessId: 1,
            ticketStageTitle: 'approve',
            ticketProcessStatus: 'FINISH',
            stageContext: JSON.stringify({ execUserName: ['approver'] }),
            activityList: []
          },
          {
            ticketProcessId: 2,
            ticketStageTitle: 'execute',
            ticketProcessStatus: 'FAIL',
            activityList: [{ startTime: 'started', approvalUserList: ['executor'] }]
          }
        ]
      }
    });
    Object.defineProperty(vm, 'steps', { get: () => TicketProgress.computed.steps.call(vm) });
    Object.defineProperty(vm, 'selected', { get: () => TicketProgress.computed.selected.call(vm) });
    expect(vm.selected.key).toBe('2');
    expect(vm.selected.state).toBe('failed');
    expect(vm.selected.startTime).toBe('started');
    expect(vm.selected.handler).toBe('executor');
    vm.selectedKey = '1';
    vm.ticket.ticketStatus = 'RUNNING';
    vm.ticket.ticketProcessVOList[1].ticketProcessStatus = 'INIT';
    expect(vm.steps[2].state).toBe('active');
    expect(vm.selected.key).toBe('1');
    expect(TicketProgress.methods.activityStatusText.call(vm, 'REFUSE')).toBe('yi-ju-jue');
  });
});

describe('Project-owned database mappings', () => {
  function createContext() {
    const vm = GovTicketCreate.data.call({ $t: (key) => key });
    Object.entries(GovTicketCreate.methods).forEach(([name, method]) => {
      vm[name] = method.bind(vm);
    });
    vm.$t = (key) => key;
    vm.$Message = { warning: jest.fn(), error: jest.fn() };
    vm.$services = {};
    vm.side = 'PRE';
    vm.selectedProjectId = 1;
    vm.selectedProjectGroupId = 11;
    vm.setSqlForPair = jest.fn();
    return vm;
  }

  it('filters by project/group, removes disallowed mappings and applies a matching workbench draft', async () => {
    const vm = createContext();
    vm.selectedPairIds = [7, 8];
    vm.pendingPrefill = { pairId: 9, sql: 'ALTER TABLE t ADD c INT' };
    vm.$services.dbChangeV2AvailablePairs = jest.fn().mockResolvedValue({ success: true, data: [{ id: 8 }, { id: 9 }] });
    await vm.loadPairs();
    expect(vm.$services.dbChangeV2AvailablePairs).toHaveBeenCalledWith({ data: { side: 'PRE', projectId: 1, projectGroupId: 11 } });
    expect(vm.$Message.warning).toHaveBeenCalledWith('dbPairOwnership.selectionCleared');
    expect(vm.selectedPairIds).toEqual([9]);
    expect(vm.setSqlForPair).toHaveBeenCalledWith(9, 'ALTER TABLE t ADD c INT');
    expect(vm.pendingPrefill).toBeNull();
    expect(vm.pairsReady).toBe(true);
  });

  it('ignores out-of-order mapping responses after changing ownership', async () => {
    const vm = createContext();
    let resolveOld;
    vm.$services.dbChangeV2AvailablePairs = jest
      .fn()
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            resolveOld = resolve;
          })
      )
      .mockResolvedValueOnce({ success: true, data: [{ id: 9 }] });
    const oldRequest = vm.loadPairs();
    vm.selectedProjectId = 2;
    await vm.loadPairs();
    resolveOld({ success: true, data: [{ id: 7 }] });
    await oldRequest;
    expect(vm.pairList).toEqual([{ id: 9 }]);
    expect(vm.loadingPairs).toBe(false);
  });

  it('retains SQL editors on request failure but blocks submission until retry succeeds', async () => {
    const vm = createContext();
    vm.pairList = [{ id: 7 }];
    vm.selectedPairIds = [7];
    vm.groupSqlMap = { 7: 'draft' };
    vm.$services.dbChangeV2AvailablePairs = jest
      .fn()
      .mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce({ success: true, data: [{ id: 7 }] });
    await expect(vm.loadPairs()).rejects.toThrow('offline');
    expect(vm.selectedPairIds).toEqual([7]);
    expect(vm.groupSqlMap).toEqual({ 7: 'draft' });
    expect(vm.validateForm()).toBe(false);
    expect(vm.loadingPairs).toBe(false);
    await vm.loadPairs();
    expect(vm.pairsReady).toBe(true);
    expect(vm.selectedPairIds).toEqual([7]);
  });

  it('clears selection without ownership and preserves pending prefill until its project is chosen', async () => {
    const vm = createContext();
    vm.pendingPrefill = { pairId: 7, sql: 'draft' };
    vm.selectedProjectId = null;
    vm.selectedPairIds = [7];
    vm.$services.dbChangeV2AvailablePairs = jest.fn();
    await vm.loadPairs();
    expect(vm.selectedPairIds).toEqual([]);
    expect(vm.pendingPrefill.sql).toBe('draft');
    expect(vm.$services.dbChangeV2AvailablePairs).not.toHaveBeenCalled();
  });

  it('ignores pending response after unmount and submits ownership without service binding', async () => {
    const vm = createContext();
    let resolve;
    vm.$services.dbChangeV2AvailablePairs = jest.fn(
      () =>
        new Promise((done) => {
          resolve = done;
        })
    );
    const request = vm.loadPairs();
    GovTicketCreate.beforeUnmount.call(vm);
    resolve({ success: true, data: [{ id: 7 }] });
    await request;
    expect(vm.pairList).toEqual([]);
    vm.$refs = {};
    expect(vm.buildSubmitData().projectGroupId).toBe(11);
    expect(vm.buildSubmitData()).not.toHaveProperty('serviceId');
  });

  it('saves optional group as null and releases mapping save loading on failure', async () => {
    const vm = DbPairPage.data.call({ $t: (key) => key });
    vm.$t = (key) => key;
    vm.pairFormMode = 'edit';
    vm.pairFormData = { id: 7, projectId: 1, projectGroupId: null, status: 'ENABLED', remark: '' };
    vm.$refs = { pairForm: { validate: jest.fn().mockResolvedValue(true) } };
    vm.$services = { dbPairUpdate: jest.fn().mockRejectedValue(new Error('offline')) };
    await expect(DbPairPage.methods.handlePairSubmit.call(vm)).rejects.toThrow('offline');
    expect(vm.$services.dbPairUpdate.mock.calls[0][0].data).toEqual({ id: 7, projectId: 1, projectGroupId: null, status: 'ENABLED', remark: '' });
    expect(vm.pairSubmitLoading).toBe(false);
  });
});

describe('Release execution confirmation mode', () => {
  it('sends the selected mode when creating a release and defaults to automatic', async () => {
    expect(Ledger.data().createExecutionMode).toBe('AUTO');
    const create = jest.fn().mockResolvedValue({ success: true, data: 88 });
    const vm = {
      selectedTickets: [{ ticketId: 42 }],
      createTitle: '',
      createChangeDesc: 'database change',
      createExecutionMode: 'PER_TICKET_CONFIRM',
      creating: false,
      loadList: jest.fn(),
      $router: { push: jest.fn() },
      $services: { govReleaseCreate: create },
      $Message: { error: jest.fn(), success: jest.fn() },
      $t: (k) => k
    };
    await Ledger.methods.handleCreateRelease.call(vm);
    expect(create).toHaveBeenCalledWith({
      data: {
        ticketIds: [42],
        title: undefined,
        changeDesc: 'database change',
        executionMode: 'PER_TICKET_CONFIRM'
      }
    });
  });

  it('orders release groups by the frozen ticket order across databases', () => {
    const groups = ReleaseDetail.computed.productionGroups.call({
      detail: {
        executionTicketOrder: [20, 10],
        includedTickets: [],
        stmtGroups: [
          { prodDsId: 1, prodDbName: 'a', stmts: [{ sourceTicketId: 10 }] },
          { prodDsId: 2, prodDbName: 'b', stmts: [{ sourceTicketId: 20 }] }
        ]
      }
    });
    expect(groups.map((g) => g.sourceTicketId)).toEqual([20, 10]);
  });
});
