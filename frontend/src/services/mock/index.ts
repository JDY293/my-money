import type {
  Account,
  BankCatalogItem,
  Budget,
  CategoryBreakdownItem,
  MonthlyPoint,
  Transaction,
  TransactionFilter,
} from '../../types/domain';
import { escapeCsvCell, getTodayKST, shiftYearMonth } from '../../utils/format';
import type { ServiceContainer } from '../interfaces';
import { makeId, mockDb } from './store';

function computeBalances(): Account[] {
  const map: Record<string, number> = {};
  mockDb.accounts.forEach((a) => {
    map[a.id] = Math.round(Number(a.initialBalance) || 0);
  });
  mockDb.transactions.forEach((tx) => {
    if (tx.deletedAt) return;
    const amt = Math.round(Number(tx.amount) || 0);
    if (tx.txType === 'INCOME' && tx.accountId && map[tx.accountId] !== undefined) {
      map[tx.accountId] += amt;
    } else if (tx.txType === 'EXPENSE' && tx.accountId && map[tx.accountId] !== undefined) {
      map[tx.accountId] -= amt;
    } else if (tx.txType === 'TRANSFER') {
      if (tx.fromAccountId && map[tx.fromAccountId] !== undefined) map[tx.fromAccountId] -= amt;
      if (tx.toAccountId && map[tx.toAccountId] !== undefined) map[tx.toAccountId] += amt;
    }
  });
  return mockDb.accounts.map((a) => ({ ...a, balance: map[a.id] ?? 0 }));
}

function advanceDate(dateStr: string, frequency: string): string {
  const [y, m, d] = dateStr.split('-').map(Number);
  const dt = new Date(y, m - 1, d);
  if (frequency === 'DAILY') dt.setDate(dt.getDate() + 1);
  else if (frequency === 'WEEKLY') dt.setDate(dt.getDate() + 7);
  else if (frequency === 'MONTHLY') dt.setMonth(dt.getMonth() + 1);
  else if (frequency === 'YEARLY') dt.setFullYear(dt.getFullYear() + 1);
  return `${dt.getFullYear()}-${String(dt.getMonth() + 1).padStart(2, '0')}-${String(dt.getDate()).padStart(2, '0')}`;
}

function filterTransactions(filter?: TransactionFilter): Transaction[] {
  let list = mockDb.transactions.filter((t) => !t.deletedAt);
  if (filter) {
    if (!filter.from && !filter.to && filter.yearMonth) {
      list = list.filter((t) => t.txDate.startsWith(filter.yearMonth!));
    }
    if (filter.from) list = list.filter((t) => t.txDate >= filter.from!);
    if (filter.to) list = list.filter((t) => t.txDate <= filter.to!);
    if (filter.txType && filter.txType !== 'ALL') list = list.filter((t) => t.txType === filter.txType);
    if (filter.categoryId && filter.categoryId !== 'ALL') list = list.filter((t) => t.categoryId === filter.categoryId);
    if (filter.accountId && filter.accountId !== 'ALL') {
      list = list.filter(
        (t) =>
          t.accountId === filter.accountId ||
          t.fromAccountId === filter.accountId ||
          t.toAccountId === filter.accountId
      );
    }
    if (filter.query?.trim()) {
      const q = filter.query.trim().toLowerCase();
      list = list.filter((t) => `${t.title} ${t.memo}`.toLowerCase().includes(q));
    }
  }
  return list.sort((a, b) => (b.txDate + b.createdAt).localeCompare(a.txDate + a.createdAt));
}

function computeBudget(yearMonth: string): Budget | null {
  const b = mockDb.budgets.find((item) => item.yearMonth === yearMonth && item.categoryId === null);
  if (!b) return null;
  const spent = mockDb.transactions
    .filter((t) => t.txType === 'EXPENSE' && t.txDate.startsWith(yearMonth))
    .reduce((s, t) => s + t.amount, 0);
  const usageRate = b.amount > 0 ? Math.round((spent / b.amount) * 100) : 0;
  return {
    id: b.id,
    yearMonth,
    categoryId: null,
    amount: b.amount,
    spent,
    remaining: b.amount - spent,
    usageRate,
  };
}

function buildCategoryBreakdown(txs: Transaction[], txType: 'INCOME' | 'EXPENSE'): CategoryBreakdownItem[] {
  const filtered = txs.filter((t) => t.txType === txType);
  const total = filtered.reduce((s, t) => s + t.amount, 0);
  if (total <= 0) return [];
  const catMap = Object.fromEntries(mockDb.categories.map((c) => [c.id, c]));
  const sums: Record<string, number> = {};
  filtered.forEach((t) => {
    const key = t.categoryId ?? '__uncategorized';
    sums[key] = (sums[key] ?? 0) + t.amount;
  });
  return Object.entries(sums)
    .map(([key, amount]) => {
      const cat = key === '__uncategorized' ? null : catMap[key];
      return {
        categoryId: key === '__uncategorized' ? null : key,
        name: cat?.name ?? '미분류',
        color: cat?.color ?? '#6F7C75',
        amount,
        percentage: Math.round((amount / total) * 100),
      };
    })
    .sort((a, b) => b.amount - a.amount);
}

function buildMonthlySeries(endYearMonth: string, count: number): MonthlyPoint[] {
  const accounts = computeBalances();
  const currentTotalAssets = accounts.filter((a) => a.isActive).reduce((s, a) => s + a.balance, 0);
  const months: string[] = [];
  for (let i = count - 1; i >= 0; i -= 1) {
    months.push(shiftYearMonth(endYearMonth, -i));
  }
  const points = months.map((ym) => {
    const txs = mockDb.transactions.filter((t) => t.txDate.startsWith(ym));
    const income = txs.filter((t) => t.txType === 'INCOME').reduce((s, t) => s + t.amount, 0);
    const expense = txs.filter((t) => t.txType === 'EXPENSE').reduce((s, t) => s + t.amount, 0);
    return { yearMonth: ym, label: `${Number(ym.slice(5))}월`, income, expense, net: income - expense, assets: 0 };
  });

  // Back-calculate consistent cumulative asset curve ending at currentTotalAssets
  let running = currentTotalAssets;
  for (let i = points.length - 1; i >= 0; i -= 1) {
    points[i].assets = Math.max(0, running);
    running -= points[i].net;
  }
  return points;
}

export function createMockServices(): ServiceContainer {
  return {
    isMockMode: true,
    auth: {
      async getCurrentUser() {
        return mockDb.currentUser ? { ...mockDb.currentUser } : null;
      },
      async login(email, password) {
        if (!email.trim() || !password) throw new Error('이메일과 비밀번호를 입력해 주세요.');
        if (password.length < 6) throw new Error('이메일 또는 비밀번호가 올바르지 않습니다.');
        mockDb.currentUser = {
          id: 'user_demo_mock',
          email: email.trim(),
          displayName: email.split('@')[0] || '사용자 (Mock)',
          emailVerified: true,
          currency: 'KRW',
          theme: 'light',
          createdAt: new Date().toISOString(),
          isMockSession: true,
        };
        return { ...mockDb.currentUser };
      },
      async signup({ displayName, email }) {
        if (!displayName.trim() || !email.trim()) throw new Error('필수 항목을 입력해 주세요.');
        return {
          email: email.trim(),
          emailSent: false,
          emailStatus: 'DEV_STUB_NOT_SENT',
          message: '개발 Mock 모드: 실제 이메일은 발송되지 않습니다.',
        };
      },
      async verifyEmail(token) {
        if (!token || token === 'invalid') {
          return { verified: false, status: 'INVALID_TOKEN', message: '유효하지 않은 인증 링크입니다.' };
        }
        if (token === 'expired') {
          return { verified: false, status: 'TOKEN_EXPIRED', message: '인증 링크가 만료되었습니다.' };
        }
        if (token === 'used') {
          return { verified: false, status: 'TOKEN_USED', message: '이미 사용된 인증 링크입니다.' };
        }
        if (token === 'already') {
          return { verified: true, status: 'ALREADY_VERIFIED', message: '이미 인증된 이메일입니다.' };
        }
        return { verified: true, status: 'VERIFIED', message: '[Mock] 이메일 인증 확인 화면 테스트가 완료되었습니다.' };
      },
      async resendVerification(email) {
        if (!email.trim()) throw new Error('이메일을 입력해 주세요.');
        return {
          emailSent: false,
          status: 'DEV_STUB_NOT_SENT',
          message: '개발 Mock 모드: 실제 이메일은 발송되지 않습니다.',
          retryAfterSeconds: 60,
        };
      },
      async requestPasswordReset() {
        return { message: '입력하신 이메일로 계정 확인 시 재설정 안내가 발송됩니다. (개발 환경 Mock)' };
      },
      async resetPassword(token, newPassword) {
        if (token === 'expired') throw new Error('재설정 링크가 만료되었습니다.');
        if (newPassword.length < 8) throw new Error('비밀번호는 8자 이상이어야 합니다.');
        return { message: '[Mock] 비밀번호 변경 흐름 테스트가 완료되었습니다.' };
      },
      async logout() {
        mockDb.currentUser = null;
      },
      async updateProfile(displayName) {
        if (!mockDb.currentUser) throw new Error('로그인이 필요합니다.');
        mockDb.currentUser = { ...mockDb.currentUser, displayName: displayName.trim() };
        return { ...mockDb.currentUser };
      },
      async changePassword(currentPassword, newPassword) {
        if (!currentPassword) throw new Error('현재 비밀번호를 입력해 주세요.');
        if (newPassword.length < 8) throw new Error('새 비밀번호는 8자 이상이어야 합니다.');
      },
      async getSessions() {
        return [...mockDb.sessions];
      },
      async revokeSession(sessionId) {
        mockDb.sessions = mockDb.sessions.filter((s) => s.id !== sessionId);
      },
      async revokeOtherSessions() {
        mockDb.sessions = mockDb.sessions.filter((s) => s.isCurrent);
      },
      async getConsents() {
        return [...mockDb.consents];
      },
      async updateConsent(consentId, agreed) {
        mockDb.consents = mockDb.consents.map((c) =>
          c.id === consentId && !c.required
            ? { ...c, agreed, agreedAt: agreed ? new Date().toISOString() : null }
            : c
        );
        return [...mockDb.consents];
      },
      async getCurrentPolicies() {
        return {
          operatorType: 'INDIVIDUAL',
          operatorName: '정동윤',
          serviceScope: '본인 및 초대 사용자 대상 제한적 베타',
          privacyContactEmail: '',
          privacyContactConfigured: false,
          emailSendLogRetentionDays: 90,
          trashRetentionDays: 30,
          policies: [
            {
              code: 'TERMS_OF_SERVICE',
              title: '서비스 이용약관',
              version: '1.0',
              effectiveDate: '2026-12-29',
              required: true,
              summary: 'MY-MONEY 제한적 베타 서비스 이용 조건 및 책임 범위',
              path: '/terms',
            },
            {
              code: 'PRIVACY_POLICY_ACKNOWLEDGEMENT',
              title: '개인정보 처리방침',
              version: '1.0',
              effectiveDate: '2026-12-29',
              required: true,
              summary: '회원 식별, 이메일 인증, 가계부 및 기기 연동 정보의 처리·보유·파기 기준',
              path: '/privacy',
            },
          ],
        };
      },
      async getUserConsents() {
        const current = mockDb.consents
          .filter((c) => c.required)
          .map((c) => ({
            code: c.code,
            title: c.title,
            version: c.version.replace(/^v/, ''),
            required: c.required,
            agreed: c.agreed,
            agreedAt: c.agreedAt,
            source: 'SIGNUP',
            summary: c.summary,
            path: c.code === 'TERMS_OF_SERVICE' ? '/terms' : '/privacy',
          }));
        return {
          requiresReconsent: current.some((c) => c.required && !c.agreed),
          privacyContactEmail: '',
          privacyContactConfigured: false,
          current,
          history: current
            .filter((c) => c.agreed && c.agreedAt)
            .map((c) => ({
              id: `evt_${c.code}`,
              consentCode: c.code,
              policyVersion: c.version,
              action: 'AGREED' as const,
              source: 'SIGNUP' as const,
              occurredAt: c.agreedAt!,
            })),
        };
      },
      async submitConsents(source, consents) {
        const nowIso = new Date().toISOString();
        mockDb.consents = mockDb.consents.map((c) => {
          const hit = consents.find((item) => item.consentCode === c.code);
          return hit && hit.action === 'AGREED'
            ? { ...c, agreed: true, agreedAt: nowIso, source }
            : c;
        });
        return this.getUserConsents();
      },
      async exportUserJson() {
        return JSON.stringify(
          {
            schemaVersion: '1.0-public-mock',
            exportedAt: new Date().toISOString(),
            accounts: mockDb.accounts,
            categories: mockDb.categories,
            transactions: mockDb.transactions,
            budgets: mockDb.budgets,
            recurringRules: mockDb.recurringRules,
            savingsGoals: mockDb.savingsGoals,
          },
          null,
          2
        );
      },
      async importUserJsonSafely(jsonText) {
        const parsed = JSON.parse(jsonText) as { transactions?: unknown[] };
        if (!parsed || !Array.isArray(parsed.transactions)) {
          throw new Error('올바른 MY-MONEY 공개 서비스 JSON 형식이 아닙니다.');
        }
        const existingHashes = new Set(mockDb.transactions.map((t) => t.importHash).filter(Boolean));
        let insertedCount = 0;
        let skippedCount = 0;
        for (const raw of parsed.transactions) {
          const item = raw as Partial<Transaction>;
          if (!item.txDate || !item.amount || !item.txType) {
            skippedCount += 1;
            continue;
          }
          if (item.importHash && existingHashes.has(item.importHash)) {
            skippedCount += 1;
            continue;
          }
          mockDb.transactions.push({
            id: makeId('tx'),
            txType: item.txType,
            amount: Math.round(Number(item.amount)),
            txDate: item.txDate,
            categoryId: item.categoryId ?? null,
            accountId: item.accountId ?? mockDb.accounts[0]?.id ?? null,
            fromAccountId: item.fromAccountId ?? null,
            toAccountId: item.toAccountId ?? null,
            recurringRuleId: null,
            title: String(item.title ?? '가져온 거래'),
            memo: String(item.memo ?? ''),
            sourceType: item.sourceType ?? 'MANUAL',
            externalTxId: null,
            importHash: item.importHash ?? null,
            createdAt: new Date().toISOString(),
            updatedAt: new Date().toISOString(),
          });
          if (item.importHash) existingHashes.add(item.importHash);
          insertedCount += 1;
        }
        return { insertedCount, skippedCount };
      },
      async withdrawAccount(password) {
        if (!password) throw new Error('비밀번호를 입력해 주세요.');
        mockDb.currentUser = null;
      },
    },
    dashboard: {
      async getDashboard(yearMonth) {
        const accounts = computeBalances();
        const totalAccountBalance = accounts.filter((a) => a.isActive).reduce((s, a) => s + a.balance, 0);
        const monthTxs = mockDb.transactions.filter((t) => t.txDate.startsWith(yearMonth));
        const monthIncome = monthTxs.filter((t) => t.txType === 'INCOME').reduce((s, t) => s + t.amount, 0);
        const monthExpense = monthTxs.filter((t) => t.txType === 'EXPENSE').reduce((s, t) => s + t.amount, 0);
        const savingsTotalTarget = mockDb.savingsGoals.reduce((s, g) => s + g.targetAmount, 0);
        const savingsTotalCurrent = mockDb.savingsGoals.reduce((s, g) => s + g.currentAmount, 0);
        const latestSync = mockDb.bankConnections
          .map((c) => c.lastSyncedAt)
          .filter(Boolean)
          .sort()
          .reverse()[0] ?? null;

        return {
          yearMonth,
          totalNetWorth: totalAccountBalance,
          totalAccountBalance,
          monthIncome,
          monthExpense,
          monthNet: monthIncome - monthExpense,
          budget: computeBudget(yearMonth),
          savingsTotalTarget,
          savingsTotalCurrent,
          savingsRate: savingsTotalTarget > 0 ? Math.round((savingsTotalCurrent / savingsTotalTarget) * 100) : 0,
          recentTransactions: filterTransactions({ yearMonth }).slice(0, 5),
          accountBalances: accounts,
          assetTrend: buildMonthlySeries(yearMonth, 6),
          categorySummary: buildCategoryBreakdown(monthTxs, 'EXPENSE').slice(0, 5),
          bankSummary: {
            totalSupported: mockDb.bankCatalog.length,
            connectedCount: mockDb.bankConnections.filter((c) => c.status === 'CONNECTED').length,
            issueCount: mockDb.bankConnections.filter((c) => c.status === 'EXPIRED' || c.status === 'ERROR').length,
            lastSyncedAt: latestSync,
            isMockMode: true,
          },
        };
      },
    },
    transactions: {
      async list(filter) {
        return filterTransactions(filter);
      },
      async getById(id) {
        return mockDb.transactions.find((t) => t.id === id && !t.deletedAt) ?? null;
      },
      async create(input) {
        if (input.amount <= 0) throw new Error('1원 이상의 금액을 입력해 주세요.');
        if (input.txType === 'TRANSFER' && input.fromAccountId === input.toAccountId) {
          throw new Error('출금 계좌와 입금 계좌가 같을 수 없습니다.');
        }
        const now = new Date().toISOString();
        const record: Transaction = { ...input, id: makeId('tx'), createdAt: now, updatedAt: now };
        mockDb.transactions.unshift(record);
        return record;
      },
      async update(id, input) {
        const idx = mockDb.transactions.findIndex((t) => t.id === id);
        if (idx === -1) throw new Error('거래를 찾을 수 없습니다.');
        const existing = mockDb.transactions[idx];
        const nextType = input.txType ?? existing.txType;
        if (nextType === 'TRANSFER' && (input.fromAccountId ?? existing.fromAccountId) === (input.toAccountId ?? existing.toAccountId)) {
          throw new Error('출금 계좌와 입금 계좌가 같을 수 없습니다.');
        }
        // Preserve sourceType, externalTxId, importHash strictly!
        const updated: Transaction = {
          ...existing,
          ...input,
          sourceType: existing.sourceType,
          externalTxId: existing.externalTxId,
          importHash: existing.importHash,
          updatedAt: new Date().toISOString(),
        };
        mockDb.transactions[idx] = updated;
        return updated;
      },
      async remove(id) {
        const now = new Date().toISOString();
        mockDb.transactions = mockDb.transactions.map((t) =>
          t.id === id && !t.deletedAt ? { ...t, deletedAt: now, updatedAt: now } : t
        );
      },
      async listTrash() {
        return mockDb.transactions.filter((t) => Boolean(t.deletedAt));
      },
      async restore(id) {
        const idx = mockDb.transactions.findIndex((t) => t.id === id && Boolean(t.deletedAt));
        if (idx === -1) throw new Error('복구할 거래를 찾을 수 없습니다.');
        const updated = { ...mockDb.transactions[idx], deletedAt: null, updatedAt: new Date().toISOString() };
        mockDb.transactions[idx] = updated;
        return updated;
      },
      async permanentDelete(id) {
        mockDb.transactions = mockDb.transactions.filter((t) => !(t.id === id && Boolean(t.deletedAt)));
      },
      async listOriginalCandidates(id) {
        const target = mockDb.transactions.find((t) => t.id === id);
        if (!target || (target.txStatus !== 'CANCELED' && target.txStatus !== 'CORRECTED')) return [];
        const superseded = new Set(mockDb.transactions.map((t) => t.originalTxId).filter(Boolean));
        return mockDb.transactions.filter(
          (t) =>
            t.id !== id &&
            t.txType === target.txType &&
            t.txStatus !== 'CANCELED' &&
            !superseded.has(t.id)
        );
      },
      async linkOriginalTransaction(id, originalTxId) {
        const target = mockDb.transactions.find((t) => t.id === id);
        if (!target) throw new Error('거래를 찾을 수 없습니다.');
        if (target.id === originalTxId) throw new Error('자기 자신을 원거래로 연결할 수 없습니다.');
        if (target.originalTxId) throw new Error('이미 원거래와 연결된 거래입니다.');
        target.originalTxId = originalTxId;
        target.updatedAt = new Date().toISOString();
        return { ...target };
      },
      async unlinkOriginalTransaction(id) {
        const target = mockDb.transactions.find((t) => t.id === id);
        if (!target) throw new Error('거래를 찾을 수 없습니다.');
        target.originalTxId = null;
        target.updatedAt = new Date().toISOString();
        return { ...target };
      },
      async linkAccount(id, accountId) {
        const target = mockDb.transactions.find((t) => t.id === id && !t.deletedAt);
        if (!target) throw new Error('거래를 찾을 수 없습니다.');
        if (target.accountId) throw new Error('이미 계좌가 연결된 거래입니다.');
        if (!mockDb.accounts.some((a) => a.id === accountId)) throw new Error('계좌를 찾을 수 없습니다.');
        target.accountId = accountId;
        target.updatedAt = new Date().toISOString();
        return { ...target };
      },
      async exportCsv(filter) {
        const list = filterTransactions(filter);
        const catMap = Object.fromEntries(mockDb.categories.map((c) => [c.id, c.name]));
        const accMap = Object.fromEntries(mockDb.accounts.map((a) => [a.id, a.name]));
        const header = ['날짜', '유형', '카테고리', '거래내용', '금액', '계좌/출금계좌', '입금계좌', '메모', '출처'];
        const rows = list.map((t) =>
          [
            t.txDate,
            t.txType === 'INCOME' ? '수입' : t.txType === 'EXPENSE' ? '지출' : '이체',
            t.categoryId ? catMap[t.categoryId] ?? '미분류' : '',
            t.title,
            t.amount,
            t.txType === 'TRANSFER'
              ? accMap[t.fromAccountId ?? ''] ?? ''
              : accMap[t.accountId ?? ''] ?? '',
            t.txType === 'TRANSFER' ? accMap[t.toAccountId ?? ''] ?? '' : '',
            t.memo,
            t.sourceType,
          ]
            .map(escapeCsvCell)
            .join(',')
        );
        return '\uFEFF' + [header.map(escapeCsvCell).join(','), ...rows].join('\r\n');
      },
    },
    accounts: {
      async list() {
        return computeBalances();
      },
      async getById(id) {
        return computeBalances().find((a) => a.id === id) ?? null;
      },
      async create(input) {
        const raw = {
          id: makeId('acc'),
          name: input.name.trim(),
          accountType: input.accountType,
          initialBalance: Math.round(Number(input.initialBalance) || 0),
          isActive: true,
          bankConnectionId: null,
          bankCode: (input.bankCode as Account['bankCode']) ?? null,
          bankName: null,
          maskedAccountNumber: input.maskedAccountNumber ?? null,
          lastSyncedAt: null,
          createdAt: new Date().toISOString(),
        };
        mockDb.accounts.push(raw);
        return { ...raw, balance: raw.initialBalance };
      },
      async update(id, input) {
        const idx = mockDb.accounts.findIndex((a) => a.id === id);
        if (idx === -1) throw new Error('계좌를 찾을 수 없습니다.');
        mockDb.accounts[idx] = {
          ...mockDb.accounts[idx],
          name: input.name.trim(),
          accountType: input.accountType,
          initialBalance: Math.round(Number(input.initialBalance) || 0),
          bankCode: (input.bankCode as Account['bankCode']) ?? null,
          maskedAccountNumber: input.maskedAccountNumber ?? null,
        };
        return computeBalances().find((a) => a.id === id)!;
      },
      async setActive(id, isActive) {
        const acc = mockDb.accounts.find((a) => a.id === id);
        if (!acc) throw new Error('계좌를 찾을 수 없습니다.');
        acc.isActive = isActive;
        return computeBalances().find((a) => a.id === id)!;
      },
      async setHidden(id, isHidden) {
        const acc = mockDb.accounts.find((a) => a.id === id);
        if (!acc) throw new Error('계좌를 찾을 수 없습니다.');
        acc.isHidden = isHidden;
        return computeBalances().find((a) => a.id === id)!;
      },
    },
    categories: {
      async list() {
        const counts: Record<string, number> = {};
        mockDb.transactions.forEach((t) => {
          if (t.categoryId) counts[t.categoryId] = (counts[t.categoryId] ?? 0) + 1;
        });
        return mockDb.categories.map((c) => ({ ...c, transactionCount: counts[c.id] ?? 0 }));
      },
      async create(input) {
        const cat = {
          id: makeId('cat'),
          name: input.name.trim(),
          txType: input.txType,
          color: input.color,
          isDefault: false,
          transactionCount: 0,
        };
        mockDb.categories.push(cat);
        return cat;
      },
      async update(id, input) {
        const cat = mockDb.categories.find((c) => c.id === id);
        if (!cat) throw new Error('카테고리를 찾을 수 없습니다.');
        cat.name = input.name.trim();
        cat.color = input.color;
        return { ...cat };
      },
      async remove(id) {
        mockDb.categories = mockDb.categories.filter((c) => c.id !== id);
        mockDb.transactions.forEach((t) => {
          if (t.categoryId === id) t.categoryId = null;
        });
      },
    },
    budgets: {
      async getMonthBudget(yearMonth) {
        return computeBudget(yearMonth);
      },
      async saveMonthBudget(yearMonth, amount) {
        const existing = mockDb.budgets.find((b) => b.yearMonth === yearMonth && b.categoryId === null);
        if (existing) {
          existing.amount = Math.round(Number(amount) || 0);
        } else {
          mockDb.budgets.push({
            id: `budget_${yearMonth}_ALL`,
            yearMonth,
            categoryId: null,
            amount: Math.round(Number(amount) || 0),
          });
        }
        return computeBudget(yearMonth)!;
      },
    },
    statistics: {
      async getSummary(yearMonth) {
        const year = yearMonth.slice(0, 4);
        const prevYm = shiftYearMonth(yearMonth, -1);
        const monthTxs = mockDb.transactions.filter((t) => t.txDate.startsWith(yearMonth));
        const monthIncome = monthTxs.filter((t) => t.txType === 'INCOME').reduce((s, t) => s + t.amount, 0);
        const monthExpense = monthTxs.filter((t) => t.txType === 'EXPENSE').reduce((s, t) => s + t.amount, 0);
        const monthNet = monthIncome - monthExpense;
        const prevExpense = mockDb.transactions
          .filter((t) => t.txType === 'EXPENSE' && t.txDate.startsWith(prevYm))
          .reduce((s, t) => s + t.amount, 0);
        const yearTxs = mockDb.transactions.filter((t) => t.txDate.startsWith(year));
        return {
          yearMonth,
          monthIncome,
          monthExpense,
          monthNet,
          savingRate: monthIncome > 0 ? Math.round((monthNet / monthIncome) * 100) : 0,
          momExpenseDiff: monthExpense - prevExpense,
          yearIncome: yearTxs.filter((t) => t.txType === 'INCOME').reduce((s, t) => s + t.amount, 0),
          yearExpense: yearTxs.filter((t) => t.txType === 'EXPENSE').reduce((s, t) => s + t.amount, 0),
          expenseCategories: buildCategoryBreakdown(monthTxs, 'EXPENSE'),
          incomeCategories: buildCategoryBreakdown(monthTxs, 'INCOME'),
          last6Months: buildMonthlySeries(yearMonth, 6),
          last12Months: buildMonthlySeries(yearMonth, 12),
        };
      },
    },
    recurring: {
      async listRules() {
        return [...mockDb.recurringRules];
      },
      async listDueOccurrences() {
        return mockDb.recurringOccurrences.filter((o) => o.status === 'PENDING');
      },
      async createRule(input) {
        const rule = {
          id: makeId('rec'),
          ...input,
          nextDate: input.startDate,
          isActive: true,
        };
        mockDb.recurringRules.push(rule);
        if (input.startDate <= getTodayKST()) {
          mockDb.recurringOccurrences.push({
            id: `occ_${rule.id}_${input.startDate}`,
            recurringRuleId: rule.id,
            title: rule.title,
            txType: rule.txType,
            amount: rule.amount,
            scheduledDate: input.startDate,
            status: 'PENDING',
            transactionId: null,
          });
        }
        return rule;
      },
      async setRuleActive(id, isActive) {
        const rule = mockDb.recurringRules.find((r) => r.id === id);
        if (!rule) throw new Error('반복 규칙을 찾을 수 없습니다.');
        rule.isActive = isActive;
        return { ...rule };
      },
      async removeRule(id) {
        mockDb.recurringRules = mockDb.recurringRules.filter((r) => r.id !== id);
        mockDb.recurringOccurrences = mockDb.recurringOccurrences.filter((o) => o.recurringRuleId !== id);
      },
      async confirmOccurrence(occurrenceId) {
        const occ = mockDb.recurringOccurrences.find((o) => o.id === occurrenceId);
        if (!occ || occ.status !== 'PENDING') throw new Error('이미 처리된 예정 거래입니다.');
        const rule = mockDb.recurringRules.find((r) => r.id === occ.recurringRuleId);
        if (!rule) throw new Error('반복 규칙을 찾을 수 없습니다.');
        const now = new Date().toISOString();
        const tx: Transaction = {
          id: makeId('tx'),
          txType: rule.txType,
          amount: rule.amount,
          txDate: occ.scheduledDate,
          categoryId: rule.categoryId,
          accountId: rule.accountId,
          fromAccountId: null,
          toAccountId: null,
          recurringRuleId: rule.id,
          title: rule.title,
          memo: '반복 거래 반영',
          sourceType: 'RECURRING',
          externalTxId: null,
          importHash: null,
          createdAt: now,
          updatedAt: now,
        };
        mockDb.transactions.unshift(tx);
        occ.status = 'CONFIRMED';
        occ.transactionId = tx.id;
        rule.nextDate = advanceDate(occ.scheduledDate, rule.frequency);
        return tx;
      },
      async skipOccurrence(occurrenceId) {
        const occ = mockDb.recurringOccurrences.find((o) => o.id === occurrenceId);
        if (!occ) return;
        occ.status = 'SKIPPED';
        const rule = mockDb.recurringRules.find((r) => r.id === occ.recurringRuleId);
        if (rule) rule.nextDate = advanceDate(occ.scheduledDate, rule.frequency);
      },
    },
    savings: {
      async list() {
        return [...mockDb.savingsGoals];
      },
      async create(input) {
        const goal = {
          id: makeId('sav'),
          name: input.name.trim(),
          targetAmount: Math.round(input.targetAmount),
          currentAmount: Math.round(input.currentAmount),
          targetDate: input.targetDate,
          isCompleted: input.currentAmount >= input.targetAmount,
        };
        mockDb.savingsGoals.push(goal);
        return goal;
      },
      async update(id, input) {
        const idx = mockDb.savingsGoals.findIndex((g) => g.id === id);
        if (idx === -1) throw new Error('저축 목표를 찾을 수 없습니다.');
        const updated = {
          ...mockDb.savingsGoals[idx],
          name: input.name.trim(),
          targetAmount: Math.round(input.targetAmount),
          currentAmount: Math.round(input.currentAmount),
          targetDate: input.targetDate,
          isCompleted: input.currentAmount >= input.targetAmount,
        };
        mockDb.savingsGoals[idx] = updated;
        return updated;
      },
      async remove(id) {
        mockDb.savingsGoals = mockDb.savingsGoals.filter((g) => g.id !== id);
      },
    },
    banks: {
      async listCatalog(): Promise<BankCatalogItem[]> {
        return mockDb.bankCatalog.map((b) => {
          const conn = mockDb.bankConnections.find((c) => c.bankCode === b.code);
          if (conn) {
            return {
              ...b,
              status: conn.status,
              connectedAccountCount: conn.connectedAccountCount,
              connectionId: conn.id,
              lastSyncedAt: conn.lastSyncedAt,
              statusNote:
                conn.status === 'EXPIRED'
                  ? '인증 만료 (Mock 테스트 데이터)'
                  : '테스트 연동 (Mock)',
            };
          }
          return {
            ...b,
            status: 'MOCK_READY',
            connectedAccountCount: 0,
            connectionId: null,
            lastSyncedAt: null,
            statusNote: '운영 연동 준비 중 · 개발 Mock 테스트 가능',
          };
        });
      },
      async listConnections() {
        return [...mockDb.bankConnections];
      },
      async connectMockBank(bankCode) {
        const bank = mockDb.bankCatalog.find((b) => b.code === bankCode);
        if (!bank) throw new Error('지원 목록에 없는 은행입니다.');
        const existing = mockDb.bankConnections.find((c) => c.bankCode === bankCode);
        if (existing) return existing;
        const conn = {
          id: makeId('conn_mock'),
          bankCode: bank.code,
          bankName: bank.name,
          status: 'CONNECTED' as const,
          autoSyncEnabled: false,
          connectedAccountCount: 1,
          lastSyncedAt: null,
          lastSyncStatus: null,
          lastInsertedCount: 0,
          lastSkippedDuplicateCount: 0,
          failureReason: null,
          isMock: true,
        };
        mockDb.bankConnections.push(conn);
        return conn;
      },
      async disconnect(connectionId) {
        mockDb.bankConnections = mockDb.bankConnections.filter((c) => c.id !== connectionId);
      },
      async reconnectMock(connectionId) {
        const conn = mockDb.bankConnections.find((c) => c.id === connectionId);
        if (!conn) throw new Error('연결 정보를 찾을 수 없습니다.');
        conn.status = 'CONNECTED';
        conn.failureReason = null;
        return { ...conn };
      },
      async setAutoSync(connectionId, enabled) {
        const conn = mockDb.bankConnections.find((c) => c.id === connectionId);
        if (!conn) throw new Error('연결 정보를 찾을 수 없습니다.');
        conn.autoSyncEnabled = enabled;
        return { ...conn };
      },
    },
    sync: {
      async listLogs(filter) {
        let logs = [...mockDb.syncLogs];
        if (filter?.bankConnectionId) {
          logs = logs.filter((l) => l.bankConnectionId === filter.bankConnectionId);
        }
        if (filter?.status && filter.status !== 'ALL') {
          logs = logs.filter((l) => l.status === filter.status);
        }
        return logs.sort((a, b) => b.startedAt.localeCompare(a.startedAt));
      },
      async runManualSync(connectionId) {
        const conn = mockDb.bankConnections.find((c) => c.id === connectionId);
        if (!conn) throw new Error('연결 정보를 찾을 수 없습니다.');
        const now = new Date().toISOString();
        if (conn.status === 'EXPIRED') {
          const log = {
            id: makeId('log'),
            bankConnectionId: conn.id,
            bankName: conn.bankName,
            triggerType: 'MANUAL' as const,
            status: 'FAILED' as const,
            fetchedCount: 0,
            insertedCount: 0,
            skippedDuplicateCount: 0,
            errorMessage: '[Mock] 인증 만료로 동기화할 수 없습니다. 재연결을 진행해 주세요.',
            startedAt: now,
            finishedAt: now,
            isMock: true,
          };
          mockDb.syncLogs.unshift(log);
          return log;
        }
        const insertedCount = 0;
        const skippedDuplicateCount = 2;
        conn.lastSyncedAt = now;
        conn.lastSyncStatus = 'SUCCESS';
        conn.lastInsertedCount = insertedCount;
        conn.lastSkippedDuplicateCount = skippedDuplicateCount;
        conn.failureReason = null;
        const log = {
          id: makeId('log'),
          bankConnectionId: conn.id,
          bankName: conn.bankName,
          triggerType: 'MANUAL' as const,
          status: 'SUCCESS' as const,
          fetchedCount: 2,
          insertedCount,
          skippedDuplicateCount,
          errorMessage: null,
          startedAt: now,
          finishedAt: now,
          isMock: true,
        };
        mockDb.syncLogs.unshift(log);
        return log;
      },
    },
  };
}
