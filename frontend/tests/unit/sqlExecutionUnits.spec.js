import { createApp, h, reactive } from 'vue';
import SqlExecutionUnits from '../../src/components/function/SqlExecutionUnits.vue';
import PublicReleaseDetail from '../../src/views/dbChange/publicReleaseDetail.vue';
import ReadOnlyEditor from '../../src/components/editor/ReadOnlyEditor.vue';
import * as monaco from 'monaco-editor';
import SqlExecutionManagement from '../../src/views/system/SqlExecution.vue';
import DingBridgeSettings from '../../src/views/system/approval/bridge.vue';

jest.mock('monaco-editor', () => ({ editor: { create: jest.fn() } }), { virtual: true });
jest.mock('@/components/editor/sqlLanguage', () => ({ applySqlEditorLanguage: jest.fn(), resolveSqlEditorLanguage: jest.fn() }));

describe('DingTalk connector ledger settings', () => {
  it('loads the query account while keeping configured secrets blank in the draft', async () => {
    const vm = {
      ...DingBridgeSettings.data(),
      $services: {
        rdpUserConfigGetCurrUserConfigs: jest.fn().mockResolvedValue({
          success: true,
          data: [
            { configName: 'dingOaLedgerApiSecret', secret: true, configured: true },
            { configName: 'dingOaLedgerAccessKey', configValue: 'query-account-ak' }
          ]
        })
      },
      $nextTick: jest.fn().mockResolvedValue(),
      $refs: {}
    };
    await DingBridgeSettings.methods.load.call(vm);
    expect(vm.draft.dingOaLedgerApiSecret).toBe('');
    expect(vm.draft.dingOaLedgerAccessKey).toBe('query-account-ak');
    expect(DingBridgeSettings.computed.ledgerSecretConfigured.call(vm)).toBe(true);
    expect(DingBridgeSettings.computed.dirty.call(vm)).toBe(false);
    vm.draft.dingOaLedgerApiSecret = 'new-test-secret';
    expect(DingBridgeSettings.computed.dirty.call(vm)).toBe(true);
    DingBridgeSettings.methods.resetDraft.call(vm);
    expect(vm.draft.dingOaLedgerApiSecret).toBe('');
    expect(DingBridgeSettings.computed.dirty.call(vm)).toBe(false);
  });
});

describe('SQL execution management polling and drafts', () => {
  function managementContext() {
    const vm = {
      ...SqlExecutionManagement.data(),
      $services: { sqlExecutionOverview: jest.fn(), sqlExecutionDatabaseLoad: jest.fn() },
      $t: (key) => key
    };
    for (const [name, method] of Object.entries(SqlExecutionManagement.methods)) vm[name] = method.bind(vm);
    return vm;
  }
  const overview = (concurrency, queueCapacity = 200) => ({
    success: true,
    data: {
      concurrency,
      queueCapacity,
      ghostConcurrency: 2,
      minGhostConcurrency: 1,
      maxGhostConcurrency: 200,
      minConcurrency: 1,
      maxConcurrency: 2147483647,
      minQueueCapacity: 1,
      maxQueueCapacity: 10000,
      workers: [],
      datasources: []
    }
  });

  beforeEach(() => jest.useFakeTimers());
  afterEach(() => {
    jest.clearAllTimers();
    jest.useRealTimers();
  });

  it('preserves unsaved concurrency while polling and adopts new config when clean', async () => {
    const vm = managementContext();
    vm.$services.sqlExecutionOverview.mockResolvedValue(overview(2));
    await vm.refresh();
    expect(vm.draft).toBe(2);
    vm.draft = 5;
    vm.$services.sqlExecutionOverview.mockResolvedValue(overview(3));
    await vm.refresh();
    expect(vm.draft).toBe(5);
    expect(vm.configured).toBe(3);
    vm.draft = 3;
    vm.$services.sqlExecutionOverview.mockResolvedValue(overview(4));
    await vm.refresh();
    expect(vm.draft).toBe(4);
  });

  it('preserves an unsaved queue capacity and detects queue config not yet applied', async () => {
    const vm = managementContext();
    vm.$services.sqlExecutionOverview.mockResolvedValue(overview(2));
    await vm.refresh();
    vm.queueDraft = 500;
    vm.$services.sqlExecutionOverview.mockResolvedValue(overview(2, 300));
    await vm.refresh();
    expect(vm.queueDraft).toBe(500);
    expect(vm.configuredQueue).toBe(300);
    expect(SqlExecutionManagement.computed.validDraft.call(vm)).toBe(true);
    expect(SqlExecutionManagement.computed.dirty.call(vm)).toBe(true);
    vm.workers = [{ available: true, stats: { concurrency: 2, queueCapacity: 200, configSyncedAt: Date.now() } }];
    expect(SqlExecutionManagement.computed.workerRows.call(vm)[0].status).toBe('sql-exec-pending-config');
    vm.queueDraft = 10001;
    expect(SqlExecutionManagement.computed.validDraft.call(vm)).toBe(false);
  });

  it('accepts thirty threads and larger values returned by the configuration API', async () => {
    const vm = managementContext();
    vm.$services.sqlExecutionOverview.mockResolvedValue(overview(15));
    await vm.refresh();
    for (const limit of [21, 30, 100, 2147483647]) {
      vm.draft = limit;
      expect(SqlExecutionManagement.computed.validDraft.call(vm)).toBe(true);
    }
    for (const limit of [0, -1, null, 1.5, 2147483648]) {
      vm.draft = limit;
      expect(SqlExecutionManagement.computed.validDraft.call(vm)).toBe(false);
    }
  });

  it('retains last successful metrics and marks them stale after request failure', async () => {
    const vm = managementContext();
    vm.$services.sqlExecutionOverview.mockResolvedValue(overview(2));
    await vm.refresh();
    const sampledAt = vm.updatedAt;
    vm.$services.sqlExecutionOverview.mockRejectedValue(new Error('offline'));
    await vm.refresh();
    expect(vm.overviewFailed).toBe(true);
    expect(vm.configured).toBe(2);
    expect(vm.updatedAt).toBe(sampledAt);
    expect(vm.loading).toBe(false);
  });

  it('preserves a gh-ost concurrency draft during polling and validates its independent bounds', async () => {
    const vm = managementContext();
    vm.$services.sqlExecutionOverview.mockResolvedValue(overview(15));
    await vm.refresh();
    vm.ghostDraft = 5;
    const next = overview(15);
    next.data.ghostConcurrency = 3;
    vm.$services.sqlExecutionOverview.mockResolvedValue(next);
    await vm.refresh();
    expect(vm.ghostDraft).toBe(5);
    expect(vm.configuredGhost).toBe(3);
    expect(SqlExecutionManagement.computed.dirty.call(vm)).toBe(true);
    for (const limit of [0, 201, null, 1.5]) {
      vm.ghostDraft = limit;
      expect(SqlExecutionManagement.computed.validDraft.call(vm)).toBe(false);
    }
    for (const limit of [1, 2, 200]) {
      vm.ghostDraft = limit;
      expect(SqlExecutionManagement.computed.validDraft.call(vm)).toBe(true);
    }
  });

  it('ignores an old datasource response after another datasource is selected', async () => {
    const vm = managementContext();
    vm.dsId = 1;
    let resolveOld;
    vm.$services.sqlExecutionDatabaseLoad.mockReturnValueOnce(
      new Promise((resolve) => {
        resolveOld = resolve;
      })
    );
    const pending = vm.fetchDatabaseLoad();
    vm.dsId = 2;
    vm.$services.sqlExecutionDatabaseLoad.mockResolvedValue({ success: true, data: { status: 'AVAILABLE', connections: 20 } });
    vm.selectDatasource();
    await Promise.resolve();
    resolveOld({ success: true, data: { status: 'AVAILABLE', connections: 1 } });
    await pending;
    expect(vm.databaseLoad.connections).toBe(20);
  });

  it('does not schedule polling or apply an in-flight response after unmount', async () => {
    const vm = managementContext();
    let resolve;
    vm.$services.sqlExecutionOverview.mockReturnValue(
      new Promise((done) => {
        resolve = done;
      })
    );
    const pending = vm.refresh();
    SqlExecutionManagement.beforeUnmount.call(vm);
    resolve(overview(2));
    await pending;
    expect(vm.loaded).toBe(false);
    expect(jest.getTimerCount()).toBe(0);
  });

  it('never displays unavailable worker metrics as zero', () => {
    const vm = managementContext();
    vm.workers = [{ name: 'offline', available: false }];
    const rows = SqlExecutionManagement.computed.workerRows.call(vm);
    expect(rows[0].running).toBe('—');
    expect(rows[0].queued).toBe('—');
  });
});

function context(execution, canVerify = true) {
  const vm = reactive({
    ...SqlExecutionUnits.data(),
    execution,
    canVerify,
    production: false,
    verifying: false,
    editable: false,
    draftRows: [],
    $emit: jest.fn(),
    $t: (key) => key
  });
  for (const [name, method] of Object.entries(SqlExecutionUnits.methods)) vm[name] = method.bind(vm);
  for (const [name, getter] of Object.entries(SqlExecutionUnits.computed)) Object.defineProperty(vm, name, { get: () => getter.call(vm) });
  return vm;
}

function execution() {
  return {
    planId: 10,
    revision: 2,
    verificationAllowed: true,
    executionUnitProgress: '1/2',
    units: [
      {
        unit: { unitId: 'a', unitOrder: 1, kind: 'STATEMENT', statements: [{ statementOrder: 1, sql: 'UPDATE a SET n=1' }] },
        status: 'SUCCESS',
        result: { statements: [{ statementOrder: 1, status: 'SUCCESS', affectedRows: 0 }] }
      },
      {
        unit: {
          unitId: 'b',
          unitOrder: 2,
          kind: 'TRANSACTION',
          statements: [
            { statementOrder: 2, sql: 'BEGIN', control: 'BEGIN' },
            { statementOrder: 3, sql: 'UPDATE b SET n=1' },
            { statementOrder: 4, sql: 'COMMIT', control: 'COMMIT' }
          ]
        },
        status: 'UNKNOWN',
        result: { statements: [{ statementOrder: 3, status: 'UNKNOWN', message: 'Connection interrupted', affectedRows: null }] }
      }
    ],
    attempts: [{ attemptId: 'attempt-1', status: 'UNKNOWN', revision: 2 }],
    verifications: []
  };
}

describe('SQL execution unit display and verification', () => {
  it('keeps successful SQL visible, locks it and maps transaction inner results by global statement order', () => {
    const vm = context(execution());
    expect(vm.unitRows[0].unit.statements[0].sql).toBe('UPDATE a SET n=1');
    expect(vm.isLocked(vm.unitRows[0].status)).toBe(true);
    expect(vm.isLocked('SKIPPED_VERIFIED')).toBe(true);
    expect(vm.isLocked('ROLLED_BACK')).toBe(false);
    expect(vm.statementResult(vm.unitRows[0], { statementOrder: 1 }).affectedRows).toBe(0);
    expect(vm.statementResult(vm.unitRows[1], { statementOrder: 3 }).message).toBe('Connection interrupted');
    expect(vm.statementResult(vm.unitRows[1], { statementOrder: 4 }).status).toBe('PENDING');

    expect(vm.hasWarning).toBe(true);
  });

  it('edits, inserts and deletes whole draft units including the last remaining row', () => {
    const vm = context(execution());
    vm.editable = true;
    vm.draftRows = [{ key: 'b', unitId: 'b', sql: 'BEGIN;\nUPDATE b SET n=1;\nCOMMIT;' }];
    vm.removeDraft(0);
    expect(vm.$emit.mock.calls[0][1]).toEqual([]);
    vm.draftRows = [{ key: 'b', unitId: 'b', sql: 'BEGIN;\nUPDATE b SET n=1;\nCOMMIT;' }];
    vm.$emit.mockClear();
    vm.addDraft(0);
    let rows = vm.$emit.mock.calls[0][1];
    expect(rows).toHaveLength(2);
    expect(rows[0].sql).toContain('COMMIT;');
    expect(rows[1].sql).toBe('');
    vm.draftRows = rows;
    vm.updateDraft(1, 'DELETE FROM c;');
    rows = vm.$emit.mock.calls[1][1];
    expect(rows[1].sql).toBe('DELETE FROM c;');
    vm.draftRows = rows;
    vm.removeDraft(0);
    expect(vm.$emit.mock.calls[2][1].map((row) => row.sql)).toEqual(['DELETE FROM c;']);
    expect(vm.unitRows[0].status).toBe('SUCCESS');
  });

  it('preserves six-digit captured time precision and uses only three digits for old milliseconds', () => {
    const vm = context(execution());
    expect(vm.formatTime(1793937600123456)).toMatch(/\.123456$/);
    expect(vm.formatTime(1793937600123)).toMatch(/\.123$/);
    expect(vm.formatTime(0)).toBe('—');
  });
});

describe('Executed and pending SQL tables', () => {
  it('moves only whole successful or manually verified units into executed while retaining the suffix', () => {
    const vm = context(execution());
    vm.execution.units.push({
      unit: { unitId: 'c', kind: 'STATEMENT', statements: [{ statementOrder: 5, sql: 'DELETE FROM c' }] },
      status: 'PENDING'
    });
    expect(vm.executionSections[0].rows.map((row) => row.unit.unitId)).toEqual(['a']);
    expect(vm.executionSections[1].rows.map((row) => row.unit.unitId)).toEqual(['b', 'c']);
    vm.execution.units[1].status = 'SUCCESS';
    expect(vm.executionSections[0].rows.map((row) => row.unit.unitId)).toEqual(['a', 'b']);
    expect(vm.executionSections[1].rows.map((row) => row.unit.unitId)).toEqual(['c']);
    vm.execution.units[2].status = 'SKIPPED_VERIFIED';
    expect(vm.executionSections[1].rows).toHaveLength(0);
    expect(vm.executionSections[0].rows).toHaveLength(3);
  });

  it('keeps an entire rolled back transaction pending even if an inner statement ran successfully', () => {
    const vm = context(execution());
    const transaction = vm.execution.units[1];
    transaction.status = 'ROLLED_BACK';
    transaction.result.rollbackConfirmed = true;
    transaction.result.statements = [
      { statementOrder: 3, status: 'SUCCESS', affectedRows: 2 },
      { statementOrder: 4, status: 'FAILED', message: 'database error' }
    ];
    expect(vm.executionSections[0].rows.map((row) => row.unit.unitId)).toEqual(['a']);
    expect(vm.executionSections[1].rows[0].unit.statements).toHaveLength(3);
    expect(vm.statementResult(transaction, transaction.unit.statements[1]).affectedRows).toBe(2);
    transaction.status = 'UNKNOWN';
    expect(vm.executionSections[1].rows[0].unit.unitId).toBe('b');
    transaction.status = 'RUNNING';
    expect(vm.executionSections[1].rows[0].unit.unitId).toBe('b');
  });

  it('renders two flat tables with SQL, timing, error details and an explicit empty pending section', () => {
    const vm = context(execution(), false);
    vm.execution.units[1].result.startedAt = 1000;
    vm.execution.units[1].result.finishedAt = 2000;
    vm.$slots = { 'pending-editor': jest.fn(() => []) };
    const render = () => {
      const warning = jest.spyOn(console, 'warn').mockImplementation(() => {});
      let tree;
      const host = document.createElement('div');
      const app = createApp({
        render() {
          tree = SqlExecutionUnits.render.call(vm, vm, [], {}, {}, vm, vm);
          return h('div');
        }
      });
      app.mount(host);
      app.unmount();
      warning.mockRestore();
      const nodes = [];
      const visit = (node) => {
        if (!node || typeof node !== 'object') return;
        nodes.push(node);
        if (Array.isArray(node.children)) node.children.forEach(visit);
      };
      visit(tree);
      return nodes;
    };
    let nodes = render();
    expect(nodes.filter((node) => node.type === 'table')).toHaveLength(2);
    expect(nodes.filter((node) => node.type === 'th').map((node) => node.children)).toEqual([
      'sqlExecution.unitColumn',
      'sqlExecution.resultColumn',
      'sqlExecution.startedColumn',
      'sqlExecution.finishedColumn',
      'sqlExecution.unitColumn',
      'sqlExecution.resultColumn',
      'sqlExecution.startedColumn',
      'sqlExecution.finishedColumn'
    ]);
    expect(nodes.filter((node) => node.props?.['data-execution-section']).map((node) => node.props['data-execution-section'])).toEqual([
      'applied',
      'pending'
    ]);
    expect(nodes.some((node) => typeof node.children === 'string' && node.children.includes('Connection interrupted'))).toBe(true);
    expect(nodes.some((node) => node.children === vm.formatTime(1000))).toBe(true);
    expect(nodes.some((node) => node.type === 'details')).toBe(false);
    expect(nodes.some((node) => node.children === 'sqlExecution.history')).toBe(false);
    expect(nodes.some((node) => node.children === 'sqlExecution.verify')).toBe(false);
    expect(nodes.filter((node) => node.props?.['data-unit-id'])).toHaveLength(2);
    const toggles = nodes.filter((node) => node.type === 'button');
    expect(toggles).toHaveLength(2);
    toggles[0].props.onClick();
    expect(vm.expanded.applied).toBe(false);
    expect(vm.expanded.pending).toBe(true);
    vm.execution.units[1].status = 'SUCCESS';
    nodes = render();
    expect(nodes.some((node) => node.children === 'sqlExecution.pendingEmpty')).toBe(true);
  });
});

describe('SQL revision editor', () => {
  it('emits multiline SQL exactly as typed, including clearing the whole editable suffix', async () => {
    let value = '';
    let changed;
    const editor = {
      onDidChangeModelContent: jest.fn((callback) => {
        changed = callback;
      }),
      onDidScrollChange: jest.fn(),
      getValue: jest.fn(() => value),
      updateOptions: jest.fn()
    };
    monaco.editor.create.mockReturnValue(editor);
    const vm = {
      text: '',
      readOnly: false,
      language: 'sql',
      dsType: 'MySQL',
      contentPadding: 0,
      $refs: { readOnlyEditor: {} },
      $emit: jest.fn(),
      $nextTick: jest.fn(),
      resolveLanguage: jest.fn().mockResolvedValue('sql'),
      lineNumberOption: jest.fn(() => 'on')
    };
    await ReadOnlyEditor.methods.createEditor.call(vm);
    expect(monaco.editor.create).toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ readOnly: false, domReadOnly: false, value: '' }));
    value = 'UPDATE a\n  SET n = 2\nWHERE id = 1;\n';
    changed();
    expect(vm.$emit).toHaveBeenLastCalledWith('update:text', value);
    value = '';
    changed();
    expect(vm.$emit).toHaveBeenLastCalledWith('update:text', '');
    vm.createEditor = jest.fn();
    ReadOnlyEditor.watch.text.call(vm, '', 'previous SQL');
    expect(vm.createEditor).not.toHaveBeenCalled();
    ReadOnlyEditor.watch.text.call(vm, 'new server suffix', '');
    expect(vm.createEditor).toHaveBeenCalledTimes(1);
    ReadOnlyEditor.watch.readOnly.call(vm, true);
    expect(editor.updateOptions).toHaveBeenCalledWith({ readOnly: true, domReadOnly: true, contextmenu: false });
  });

  it('creates one editor with the latest SQL when props change during asynchronous initialization', async () => {
    let resolveLanguage;
    const editor = { onDidChangeModelContent: jest.fn(), onDidScrollChange: jest.fn() };
    monaco.editor.create.mockClear().mockReturnValue(editor);
    const vm = {
      text: '',
      readOnly: false,
      contentPadding: 0,
      autoHeight: true,
      $refs: { readOnlyEditor: {} },
      $emit: jest.fn(),
      $nextTick: jest.fn(),
      resolveLanguage: () =>
        new Promise((resolve) => {
          resolveLanguage = resolve;
        }),
      lineNumberOption: () => 'on'
    };
    const initializing = ReadOnlyEditor.methods.createEditor.call(vm);
    vm.text = 'UPDATE t SET n=1;';
    await ReadOnlyEditor.methods.createEditor.call(vm);
    resolveLanguage('sql');
    await initializing;
    expect(monaco.editor.create).toHaveBeenCalledTimes(1);
    expect(monaco.editor.create).toHaveBeenCalledWith(
      expect.anything(),
      expect.objectContaining({
        value: vm.text,
        scrollbar: expect.objectContaining({ alwaysConsumeMouseWheel: false })
      })
    );
  });

  it('does not emit programmatic SQL synchronization back into an editable draft', async () => {
    let changed;
    const model = { setValue: jest.fn(() => changed()) };
    const editor = {
      onDidChangeModelContent: (callback) => {
        changed = callback;
      },
      onDidScrollChange: jest.fn(),
      getValue: () => 'server SQL',
      getModel: () => model,
      saveViewState: jest.fn(),
      restoreViewState: jest.fn()
    };
    monaco.editor.create.mockReturnValue(editor);
    const vm = {
      text: 'original SQL',
      readOnly: false,
      contentPadding: 0,
      $refs: { readOnlyEditor: {} },
      $emit: jest.fn(),
      $nextTick: jest.fn(),
      resolveLanguage: async () => 'sql',
      lineNumberOption: () => 'on',
      applyLanguage: jest.fn()
    };
    await ReadOnlyEditor.methods.createEditor.call(vm);
    vm.text = 'server SQL';
    await ReadOnlyEditor.methods.createEditor.call(vm);
    expect(vm.$emit).not.toHaveBeenCalled();
    changed();
    expect(vm.$emit).toHaveBeenCalledWith('update:text', 'server SQL');
  });

  it('sizes compact SQL by content up to the configured limit', () => {
    const vm = { autoHeight: true, maxHeight: 240, text: 'one line' };
    expect(ReadOnlyEditor.computed.height.call(vm)).toBe(110);
    vm.text = Array(50).fill('SQL').join('\n');
    expect(ReadOnlyEditor.computed.height.call(vm)).toBe(240);
    vm.autoHeight = false;
    expect(ReadOnlyEditor.computed.height.call(vm)).toBe(240);
  });

  it('does not emit edits from a read-only success panel and clears obsolete displayed SQL', async () => {
    let changed;
    const model = { setValue: jest.fn() };
    const editor = {
      onDidChangeModelContent: jest.fn((callback) => {
        changed = callback;
      }),
      onDidScrollChange: jest.fn(),
      getValue: jest.fn(() => 'successful SQL'),
      saveViewState: jest.fn(() => ({ cursor: 1 })),
      getModel: jest.fn(() => model),
      restoreViewState: jest.fn()
    };
    monaco.editor.create.mockReturnValue(editor);
    const vm = {
      text: 'successful SQL',
      readOnly: true,
      contentPadding: 0,
      $refs: { readOnlyEditor: {} },
      $emit: jest.fn(),
      $nextTick: jest.fn(),
      resolveLanguage: jest.fn().mockResolvedValue('sql'),
      lineNumberOption: jest.fn(() => 'on'),
      applyLanguage: jest.fn()
    };
    await ReadOnlyEditor.methods.createEditor.call(vm);
    changed();
    expect(vm.$emit).not.toHaveBeenCalled();
    vm.text = '';
    await ReadOnlyEditor.methods.createEditor.call(vm);
    expect(model.setValue).toHaveBeenCalledWith('');
    expect(editor.restoreViewState).toHaveBeenCalledWith({ cursor: 1 });
  });
});

describe('Anonymous release presentation', () => {
  it('groups each ticket separately even when tickets target the same database', () => {
    const detail = {
      includedTickets: [
        { ticketId: 1, ticketTitle: 'DDL', executionUnitCount: 4, preEnvironmentVerified: true },
        { ticketId: 2, ticketTitle: 'DML', executionUnitCount: 2, preEnvironmentVerified: false }
      ],
      stmtGroups: [
        {
          prodDsId: 10,
          prodDbName: 'db',
          stmts: [
            { id: 11, sourceTicketId: 1 },
            { id: 12, sourceTicketId: 2 }
          ]
        },
        { prodDsId: 10, prodDbName: 'other', stmts: [{ id: 13, sourceTicketId: 1 }] }
      ]
    };
    const rows = PublicReleaseDetail.computed.sourceTickets.call({ detail });
    expect(rows[0].databases.map((db) => db.stmts.map((stmt) => stmt.id))).toEqual([[11], [13]]);
    expect(rows[1].databases[0].stmts.map((stmt) => stmt.id)).toEqual([12]);
    expect(rows[0].preEnvironmentVerified).toBe(true);
    expect(rows[1].executionUnitCount).toBe(2);
  });

  it('uses the backend phase while other databases are still executing', () => {
    const vm = { detail: { status: 'EXECUTING', stmtGroups: [{ stmts: [{ execStatus: 'REVISION' }] }] } };
    expect(PublicReleaseDetail.computed.displayStatus.call(vm)).toBe('EXECUTING');
    vm.detail.stmtGroups[0].stmts[0].execStatus = 'FAILED';
    expect(PublicReleaseDetail.computed.displayStatus.call(vm)).toBe('EXECUTING');
    vm.detail.status = 'REVISING';
    expect(PublicReleaseDetail.computed.displayStatus.call(vm)).toBe('REVISING');
    vm.detail.status = 'EXECUTING';
    vm.detail.stmtGroups[0].stmts[0].execStatus = 'EXECUTING';
    expect(PublicReleaseDetail.computed.displayStatus.call(vm)).toBe('EXECUTING');
  });

  it('keeps malformed historical JSON visible without crashing the page', () => {
    expect(PublicReleaseDetail.methods.formatJson('legacy text')).toBe('legacy text');
  });
});

describe('Production SQL isolation', () => {
  it('separates successful, failed and unexecuted units and only edits the failed table', () => {
    const vm = context(execution());
    vm.production = true;
    vm.editable = true;
    vm.execution.units[1].status = 'FAILED';
    vm.execution.units.push({ unit: { unitId: 'c', statements: [{ sql: 'DELETE FROM c' }] }, status: 'PENDING' });
    vm.draftRows = [{ key: 'b', unitId: 'b', sql: 'UPDATE b SET n=2;' }];
    const sections = vm.executionSections;
    expect(sections.map((section) => section.rows.map((row) => row.unit.unitId))).toEqual([['a'], ['b'], ['c']]);
    expect(sections.map((section) => vm.isEditableSection(section))).toEqual([false, true, false]);
    expect(vm.displayRows(sections[0])[0].sql).toBe('UPDATE a SET n=1\n;');
    expect(vm.displayRows(sections[1])[0].sql).toBe('UPDATE b SET n=2;');
    expect(vm.displayRows(sections[2])[0].sql).toBe('DELETE FROM c\n;');
    vm.addDraft(0);
    expect(vm.$emit).not.toHaveBeenCalled();
    vm.removeDraft(0);
    expect(vm.$emit).toHaveBeenCalledWith('update:draftRows', []);
    expect(vm.execution.units[2].unit.statements[0].sql).toBe('DELETE FROM c');
  });
});

describe('Production table rendering', () => {
  // 真实只读编辑器会创建 monaco 实例，测试里用 textarea 代替
  const component = {
    ...SqlExecutionUnits,
    components: {
      ReadOnlyEditor: {
        props: ['text'],
        render() {
          return h('textarea', { value: this.text });
        }
      }
    }
  };

  it('renders editors only in the failure table and keeps the other two tables read-only', () => {
    const data = execution();
    data.units[1].status = 'FAILED';
    data.units.push({ unit: { unitId: 'c', statements: [{ sql: 'DELETE FROM pending_table;' }] }, status: 'PENDING' });
    const host = document.createElement('div');
    const app = createApp({
      render: () =>
        h(component, {
          production: true,
          editable: true,
          execution: data,
          draftRows: [{ unitId: 'b', key: 'b', sql: 'UPDATE failed_table SET n=2;' }]
        })
    });
    app.config.globalProperties.$t = (key) => key;
    app.component('Icon', { render: () => h('span') });
    const buttonComponentName = 'Button';
    app.component(buttonComponentName, {
      render() {
        return h('button', this.$slots.default?.());
      }
    });
    app.mount(host);
    expect(host.querySelectorAll('table')).toHaveLength(3);
    expect(host.querySelectorAll('textarea')).toHaveLength(1);
    expect(host.querySelector('[data-execution-section="failed"] textarea').value).toBe('UPDATE failed_table SET n=2;');
    expect(host.querySelector('[data-execution-section="applied"] textarea')).toBeNull();
    expect(host.querySelector('[data-execution-section="pending"] textarea')).toBeNull();
    expect(host.querySelector('[data-execution-section="pending"]').textContent).toContain('DELETE FROM pending_table;');
    app.unmount();
  });

  it('mounts the release correction entry directly under the failure table', () => {
    const data = execution();
    data.units[1].status = 'FAILED';
    data.units.push({ unit: { unitId: 'c', statements: [{ sql: 'DELETE FROM pending_table;' }] }, status: 'PENDING' });
    const host = document.createElement('div');
    const app = createApp({
      render: () =>
        h(
          SqlExecutionUnits,
          { production: true, execution: data },
          {
            failedActions: () => h('div', { class: 'stmt-actions' }, 'RETURN')
          }
        )
    });
    app.config.globalProperties.$t = (key) => key;
    app.component('Icon', { render: () => h('span') });
    app.mount(host);
    const failed = host.querySelector('[data-execution-section="failed"]');
    expect(failed.querySelector('.stmt-actions')).not.toBeNull();
    expect(failed.lastElementChild).toBe(failed.querySelector('.stmt-actions'));
    expect(host.querySelector('[data-execution-section="pending"] .stmt-actions')).toBeNull();
    expect(host.querySelector('[data-execution-section="applied"] .stmt-actions')).toBeNull();
    app.unmount();
  });

  it('lists only the failure table in the revision dialog', () => {
    const data = execution();
    data.units[1].status = 'FAILED';
    data.units.push({ unit: { unitId: 'c', statements: [{ sql: 'DELETE FROM pending_table;' }] }, status: 'PENDING' });
    const host = document.createElement('div');
    const app = createApp({
      render: () =>
        h(component, {
          production: true,
          revisableOnly: true,
          editable: true,
          execution: data,
          draftRows: [{ unitId: 'b', key: 'b', sql: 'UPDATE failed_table SET n=2;' }]
        })
    });
    app.config.globalProperties.$t = (key) => key;
    app.component('Icon', { render: () => h('span') });
    app.mount(host);
    expect(host.querySelectorAll('table')).toHaveLength(1);
    expect(host.querySelector('[data-execution-section="applied"]')).toBeNull();
    expect(host.querySelector('[data-execution-section="pending"]')).toBeNull();
    expect(host.querySelector('[data-execution-section="failed"] textarea').value).toBe('UPDATE failed_table SET n=2;');
    app.unmount();
  });
});
