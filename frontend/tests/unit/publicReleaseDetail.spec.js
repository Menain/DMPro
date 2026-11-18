import PublicReleaseDetail from '../../src/views/dbChange/publicReleaseDetail.vue';
import PublicTicketSelection from '../../src/views/dbChange/publicTicketSelection.vue';
import ReleaseList from '../../src/views/dbChange/release.vue';
import zh from '../../src/locales/zh.json';
import en from '../../src/locales/en.json';

jest.mock('@/components/function/SqlExecutionUnits.vue', () => ({}));

describe('Anonymous selected ticket preview', () => {
  const token = 'a'.repeat(43);
  let previousFetch;
  beforeEach(() => {
    previousFetch = global.fetch;
  });
  afterEach(() => {
    global.fetch = previousFetch;
  });
  const vm = (value = token) => ({ ...PublicTicketSelection.data(), $route: { query: { token: value } } });

  it('requests only the token without credentials and renders the selected collection', async () => {
    const detail = {
      riskLevel: '高',
      tickets: [
        { ticketId: '51', groups: [] },
        { ticketId: '12', groups: [] }
      ]
    };
    global.fetch = jest.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true, data: detail }) });
    const page = vm();
    await PublicTicketSelection.methods.load.call(page);
    expect(global.fetch).toHaveBeenCalledWith(
      '/api/entry/public/tickets/detail?token=' + token,
      expect.objectContaining({ credentials: 'omit', cache: 'no-store', referrerPolicy: 'no-referrer' })
    );
    expect(page.detail).toEqual(detail);
    expect(page.loading).toBe(false);
  });

  it('rejects missing tokens locally and expired tokens from the server', async () => {
    global.fetch = jest.fn().mockResolvedValue({ ok: true, json: async () => ({ success: false }) });
    const missing = vm('');
    await PublicTicketSelection.methods.load.call(missing);
    expect(global.fetch).not.toHaveBeenCalled();
    expect(missing.error).toBe(true);
    const expired = vm();
    await PublicTicketSelection.methods.load.call(expired);
    expect(expired.error).toBe(true);
    expect(expired.detail).toBeNull();
  });

  it('can recover from a network failure and ignores a stale response after changing token', async () => {
    global.fetch = jest
      .fn()
      .mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: { tickets: [] } }) });
    const page = vm();
    await PublicTicketSelection.methods.load.call(page);
    expect(page.requestFailed).toBe(true);
    await PublicTicketSelection.methods.load.call(page);
    expect(page.requestFailed).toBe(false);
    let resolveFirst;
    global.fetch = jest
      .fn()
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            resolveFirst = resolve;
          })
      )
      .mockResolvedValueOnce({ ok: true, json: async () => ({ success: true, data: { tickets: [{ ticketId: '12' }] } }) });
    const oldLoad = PublicTicketSelection.methods.load.call(page);
    page.$route.query.token = 'b'.repeat(43);
    await PublicTicketSelection.methods.load.call(page);
    resolveFirst({ ok: true, json: async () => ({ success: true, data: { tickets: [{ ticketId: '51' }] } }) });
    await oldLoad;
    expect(page.detail.tickets[0].ticketId).toBe('12');
  });
});

describe('Anonymous public release token URLs', () => {
  const token = 'aB1234567890cDef';
  let originalFetch;

  beforeEach(() => {
    originalFetch = global.fetch;
    global.fetch = jest.fn().mockResolvedValue({ ok: true, json: async () => ({ success: true, data: { id: 16 } }) });
  });

  afterEach(() => {
    global.fetch = originalFetch;
  });

  async function load(params, query) {
    const vm = { ...PublicReleaseDetail.data(), $route: { params, query } };
    await PublicReleaseDetail.methods.load.call(vm);
    return vm;
  }

  it('loads a fixed URL using only the token with no login credentials', async () => {
    const vm = await load({}, { token });
    expect(global.fetch).toHaveBeenCalledWith(
      '/api/entry/public/release/detail?token=' + token,
      expect.objectContaining({ credentials: 'omit', cache: 'no-store' })
    );
    expect(vm.detail.id).toBe(16);
    expect(vm.loading).toBe(false);
  });

  it('accepts existing pending token URLs', async () => {
    await load({ releaseId: 'pending' }, { token });
    expect(global.fetch.mock.calls[0][0]).toBe('/api/entry/public/release/detail?token=' + token);
  });

  it('preserves existing approval-round signatures on old links', async () => {
    await load({ releaseId: '16' }, { token: 'legacy-signature', approvalId: '44', round: '1', expiresAt: '1794215728000' });
    const query = new URL('https://example.com' + global.fetch.mock.calls[0][0]).searchParams;
    expect(Object.fromEntries(query)).toEqual({
      releaseId: '16',
      approvalId: '44',
      round: '1',
      expiresAt: '1794215728000',
      token: 'legacy-signature'
    });
  });

  it('does not request details without a token', async () => {
    const vm = await load({}, {});
    expect(global.fetch).not.toHaveBeenCalled();
    expect(vm.error).toBe(true);
  });
});

describe('Release status labels and filters', () => {
  function translate(locale, key) {
    if (key in locale) return locale[key];
    return key.split('.').reduce((value, part) => value[part], locale);
  }
  it.each([
    ['zh', zh],
    ['en', en]
  ])('uses distinct labels for every release status in %s', (language, locale) => {
    const statuses = ReleaseList.computed.statusOptions();
    const vm = { $t: (key) => translate(locale, key) };
    const labels = statuses.map((status) => ReleaseList.methods.releaseStatusText.call(vm, status));
    expect(new Set(labels).size).toBe(statuses.length);
    for (const status of statuses) {
      expect(PublicReleaseDetail.methods.releaseStatusText.call(vm, status)).toBe(ReleaseList.methods.releaseStatusText.call(vm, status));
    }
  });
  it('preserves each distinct status value when filtering', async () => {
    const vm = { ...ReleaseList.data(), $services: { govReleaseList: jest.fn().mockResolvedValue({ success: true, data: [] }) } };
    for (const status of ['RETURNED', 'REVISING', 'EXECUTING', 'PAUSING', 'APPROVED', 'PAUSED']) {
      vm.statusFilter = status;
      await ReleaseList.methods.loadReleases.call(vm);
      expect(vm.$services.govReleaseList).toHaveBeenLastCalledWith({ data: { status, days: 7, page: 1, size: 100 } });
    }
  });
  it('labels a returned SQL group as execution correction rather than whole-release return', () => {
    const releaseStatusText = jest.fn((status) => status);
    expect(PublicReleaseDetail.methods.executionStatusText.call({ releaseStatusText }, 'REVISION')).toBe('REVISING');
  });
});

describe('Per-ticket release confirmation read-only view', () => {
  it('keeps source tickets in the persisted order even when database groups arrive differently', () => {
    const detail = {
      executionMode: 'PER_TICKET_CONFIRM',
      executionTicketOrder: [22, 11],
      includedTickets: [{ ticketId: 11 }, { ticketId: 22 }],
      stmtGroups: [{ prodDsId: 1, prodDbName: 'db', stmts: [{ sourceTicketId: 11 }, { sourceTicketId: 22 }] }]
    };
    expect(PublicReleaseDetail.computed.sourceTickets.call({ detail }).map((t) => t.ticketId)).toEqual([22, 11]);
  });
});
