import { beforeEach, describe, expect, it } from 'vitest';
import { services } from '../services';
import { createInitialMockDatabase, mockDb } from '../services/mock/store';
import { getCurrentYearMonth, shiftYearMonth } from '../utils/format';

function resetMock() {
  Object.assign(mockDb, createInitialMockDatabase());
}

describe('Service Layer Verification (All 11 Interfaces)', () => {
  beforeEach(() => {
    resetMock();
  });

  // Transactions & Account balance accuracy
  it('supports income, expense, transfer CRUD and calculates exact account balances', async () => {
    const beforeCash = (await services.accounts.getById('acc_cash'))!.balance;
    const beforeSave = (await services.accounts.getById('acc_save'))!.balance;

    const inc = await services.transactions.create({
      txType: 'INCOME',
      amount: 100000,
      txDate: `${getCurrentYearMonth()}-10`,
      categoryId: 'cat_in_1',
      accountId: 'acc_cash',
      fromAccountId: null,
      toAccountId: null,
      recurringRuleId: null,
      title: '현금 수입 테스트',
      memo: '',
      sourceType: 'MANUAL',
      externalTxId: null,
      importHash: null,
    });

    const exp = await services.transactions.create({
      txType: 'EXPENSE',
      amount: 25000,
      txDate: `${getCurrentYearMonth()}-11`,
      categoryId: 'cat_ex_1',
      accountId: 'acc_cash',
      fromAccountId: null,
      toAccountId: null,
      recurringRuleId: null,
      title: '현금 지출 테스트',
      memo: '',
      sourceType: 'MANUAL',
      externalTxId: null,
      importHash: null,
    });

    const trf = await services.transactions.create({
      txType: 'TRANSFER',
      amount: 30000,
      txDate: `${getCurrentYearMonth()}-12`,
      categoryId: null,
      accountId: null,
      fromAccountId: 'acc_cash',
      toAccountId: 'acc_save',
      recurringRuleId: null,
      title: '계좌 이체 테스트',
      memo: '',
      sourceType: 'MANUAL',
      externalTxId: null,
      importHash: null,
    });

    const afterCash = (await services.accounts.getById('acc_cash'))!.balance;
    const afterSave = (await services.accounts.getById('acc_save'))!.balance;

    expect(afterCash).toBe(beforeCash + 100000 - 25000 - 30000);
    expect(afterSave).toBe(beforeSave + 30000);

    await services.transactions.remove(inc.id);
    await services.transactions.remove(exp.id);
    await services.transactions.remove(trf.id);

    expect((await services.accounts.getById('acc_cash'))!.balance).toBe(beforeCash);
    expect((await services.accounts.getById('acc_save'))!.balance).toBe(beforeSave);
  });

  it('rejects transfer when fromAccountId equals toAccountId', async () => {
    await expect(
      services.transactions.create({
        txType: 'TRANSFER',
        amount: 10000,
        txDate: `${getCurrentYearMonth()}-12`,
        categoryId: null,
        accountId: null,
        fromAccountId: 'acc_cash',
        toAccountId: 'acc_cash',
        recurringRuleId: null,
        title: '잘못된 이체',
        memo: '',
        sourceType: 'MANUAL',
        externalTxId: null,
        importHash: null,
      })
    ).rejects.toThrow('출금 계좌와 입금 계좌가 같을 수 없습니다.');
  });

  it('preserves sourceType, importHash, and externalTxId on transaction update', async () => {
    mockDb.transactions[0].sourceType = 'BANK_API';
    mockDb.transactions[0].importHash = 'sha256_keep_me';
    mockDb.transactions[0].externalTxId = 'ext_tx_999';

    const updated = await services.transactions.update(mockDb.transactions[0].id, {
      title: '수정된 제목',
      amount: 3500000,
    });

    expect(updated.sourceType).toBe('BANK_API');
    expect(updated.importHash).toBe('sha256_keep_me');
    expect(updated.externalTxId).toBe('ext_tx_999');
  });

  it('supports combined filters (type + category + account + date range + query)', async () => {
    const ym = getCurrentYearMonth();
    const list = await services.transactions.list({
      from: `${ym}-01`,
      to: `${ym}-10`,
      txType: 'EXPENSE',
      categoryId: 'cat_ex_2',
      accountId: 'acc_bank',
      query: '아메리카노',
    });
    expect(list).toHaveLength(1);
    expect(list[0].title).toBe('아메리카노');
  });

  // Recurring transactions
  it('prevents duplicate occurrence confirmation and supports skip + rule delete', async () => {
    const due = await services.recurring.listDueOccurrences();
    expect(due.length).toBeGreaterThanOrEqual(1);
    const first = due[0];

    const createdTx = await services.recurring.confirmOccurrence(first.id);
    expect(createdTx.sourceType).toBe('RECURRING');

    // Second confirm on same occurrence must fail (duplicate prevention)
    await expect(services.recurring.confirmOccurrence(first.id)).rejects.toThrow('이미 처리된 예정 거래입니다.');

    const rule = await services.recurring.createRule({
      txType: 'EXPENSE',
      title: '테스트 구독',
      amount: 9900,
      categoryId: 'cat_ex_8',
      accountId: 'acc_bank',
      frequency: 'MONTHLY',
      startDate: `${getCurrentYearMonth()}-01`,
      endDate: null,
    });
    const dueAfter = await services.recurring.listDueOccurrences();
    const subOcc = dueAfter.find((o) => o.recurringRuleId === rule.id);
    expect(subOcc).toBeDefined();

    await services.recurring.skipOccurrence(subOcc!.id);
    const dueAfterSkip = await services.recurring.listDueOccurrences();
    expect(dueAfterSkip.find((o) => o.id === subOcc!.id)).toBeUndefined();

    await services.recurring.removeRule(rule.id);
    const rules = await services.recurring.listRules();
    expect(rules.find((r) => r.id === rule.id)).toBeUndefined();
  });

  // Data Export & Safe JSON Import
  it('exports JSON and imports safely without overwriting existing records or duplicating hashes', async () => {
    const initialCount = mockDb.transactions.length;
    const exported = await services.auth.exportUserJson();
    const parsed = JSON.parse(exported);
    expect(parsed.schemaVersion).toBe('1.0-public-mock');

    const importPayload = JSON.stringify({
      transactions: [
        {
          txType: 'EXPENSE',
          amount: 52000,
          txDate: `${getCurrentYearMonth()}-05`,
          title: '중복 거래',
          importHash: 'sha256_mock_sample_004', // already exists
        },
        {
          txType: 'EXPENSE',
          amount: 12000,
          txDate: `${getCurrentYearMonth()}-14`,
          title: '신규 JSON 거래',
          importHash: 'sha256_brand_new_json_001',
        },
      ],
    });

    const res = await services.auth.importUserJsonSafely(importPayload);
    expect(res.insertedCount).toBe(1);
    expect(res.skippedCount).toBe(1);
    expect(mockDb.transactions.length).toBe(initialCount + 1);
  });

  // Dashboard, Budget, Statistics, Categories, Savings consistency
  it('keeps dashboard and statistics monthly totals consistent', async () => {
    const ym = getCurrentYearMonth();
    const dash = await services.dashboard.getDashboard(ym);
    const stats = await services.statistics.getSummary(ym);
    expect(dash.monthIncome).toBe(stats.monthIncome);
    expect(dash.monthExpense).toBe(stats.monthExpense);
    expect(dash.monthNet).toBe(stats.monthNet);

    const prevStats = await services.statistics.getSummary(shiftYearMonth(ym, -1));
    expect(prevStats.monthIncome).toBe(3450000);
  });

  it('supports Category and Savings CRUD safely', async () => {
    const cat = await services.categories.create({ name: '반려동물', txType: 'EXPENSE', color: '#0F8A5F' });
    expect((await services.categories.list()).some((c) => c.id === cat.id)).toBe(true);
    await services.categories.update(cat.id, { name: '반려동물·케어', color: '#14B8A6' });
    expect((await services.categories.list()).find((c) => c.id === cat.id)?.name).toBe('반려동물·케어');
    await services.categories.remove(cat.id);
    expect((await services.categories.list()).some((c) => c.id === cat.id)).toBe(false);

    const goal = await services.savings.create({ name: '테스트 목표', targetAmount: 1000000, currentAmount: 500000, targetDate: null });
    expect(goal.isCompleted).toBe(false);
    const done = await services.savings.update(goal.id, { name: '테스트 목표', targetAmount: 1000000, currentAmount: 1000000, targetDate: null });
    expect(done.isCompleted).toBe(true);
    await services.savings.remove(goal.id);
    expect((await services.savings.list()).some((g) => g.id === goal.id)).toBe(false);
  });

  // Auth & Bank Sync states
  it('handles expired bank sync failure honestly and supports mock logout/login', async () => {
    const failLog = await services.sync.runManualSync('conn_mock_toss');
    expect(failLog.status).toBe('FAILED');
    expect(failLog.isMock).toBe(true);
    expect(failLog.errorMessage).toContain('인증 만료');

    const reconnected = await services.banks.reconnectMock('conn_mock_toss');
    expect(reconnected.status).toBe('CONNECTED');

    await services.auth.logout();
    expect(await services.auth.getCurrentUser()).toBeNull();
    const user = await services.auth.login('verify@example.com', 'password123');
    expect(user.isMockSession).toBe(true);
  });
});
