import type {
  Account,
  BankCatalogItem,
  BankConnection,
  Budget,
  Category,
  CurrentPoliciesInfo,
  DashboardSummary,
  ImportCandidateRow,
  ImportCommitResult,
  RecurringOccurrence,
  RecurringRule,
  SavingsGoal,
  StatisticsSummary,
  SyncLog,
  Transaction,
  TransactionFilter,
  UserConsentsInfo,
  UserProfile,
} from '../../types/domain';
import type { ServiceContainer } from '../interfaces';
import { ApiError, apiRequest, getAccessToken, setAccessToken, tryRefreshToken } from './httpClient';

function buildTxQuery(filter?: TransactionFilter): string {
  const qs = new URLSearchParams();
  if (filter?.yearMonth) qs.set('yearMonth', filter.yearMonth);
  if (filter?.from) qs.set('from', filter.from);
  if (filter?.to) qs.set('to', filter.to);
  if (filter?.txType && filter.txType !== 'ALL') qs.set('txType', filter.txType);
  if (filter?.categoryId && filter.categoryId !== 'ALL') qs.set('categoryId', filter.categoryId);
  if (filter?.accountId && filter.accountId !== 'ALL') qs.set('accountId', filter.accountId);
  if (filter?.query?.trim()) qs.set('query', filter.query.trim());
  const str = qs.toString();
  return str ? `?${str}` : '';
}

interface AuthTokenResponse {
  accessToken: string;
  expiresInSeconds: number;
  user: UserProfile;
}

export function createApiServices(): ServiceContainer {
  return {
    isMockMode: false,
    auth: {
      async getCurrentUser() {
        try {
          if (!getAccessToken()) {
            const renewed = await tryRefreshToken();
            if (!renewed) return null;
          }
          return await apiRequest<UserProfile>('/users/me');
        } catch {
          return null;
        }
      },
      async login(email, password) {
        const res = await apiRequest<AuthTokenResponse>('/auth/login', {
          method: 'POST',
          body: JSON.stringify({ email, password, deviceLabel: navigator.userAgent.slice(0, 80) }),
        });
        setAccessToken(res.accessToken);
        return res.user;
      },
      async signup(input) {
        const res = await apiRequest<{
          email: string;
          emailSent?: boolean;
          emailStatus?: string;
          message?: string;
        }>('/auth/signup', {
          method: 'POST',
          body: JSON.stringify(input),
        });
        return {
          email: res.email,
          emailSent: res.emailSent,
          emailStatus: res.emailStatus,
          message: res.message,
        };
      },
      async verifyEmail(token) {
        try {
          const res = await apiRequest<{ message: string; status: string }>('/auth/verify-email', {
            method: 'POST',
            body: JSON.stringify({ token }),
          });
          return {
            verified: res.status === 'VERIFIED' || res.status === 'ALREADY_VERIFIED',
            status: res.status,
            message: res.message,
          };
        } catch (err) {
          if (err instanceof ApiError) {
            return { verified: false, status: err.code, message: err.message };
          }
          return {
            verified: false,
            status: 'INVALID_TOKEN',
            message: '인증 링크 확인 중 오류가 발생했습니다.',
          };
        }
      },
      async resendVerification(email) {
        return apiRequest<{
          emailSent: boolean;
          status: string;
          message: string;
          retryAfterSeconds: number;
        }>('/auth/resend-verification', {
          method: 'POST',
          body: JSON.stringify({ email }),
        });
      },
      async requestPasswordReset(email) {
        const res = await apiRequest<{ message: string }>('/auth/forgot-password', {
          method: 'POST',
          body: JSON.stringify({ email }),
        });
        return { message: res.message };
      },
      async resetPassword(token, newPassword) {
        const res = await apiRequest<{ message: string }>('/auth/reset-password', {
          method: 'POST',
          body: JSON.stringify({ token, newPassword }),
        });
        return { message: res.message };
      },
      async logout() {
        try {
          await apiRequest<void>('/auth/logout', { method: 'POST' });
        } finally {
          setAccessToken(null);
        }
      },
      async updateProfile(displayName) {
        return apiRequest<UserProfile>('/users/me', {
          method: 'PATCH',
          body: JSON.stringify({ displayName }),
        });
      },
      async changePassword() {
        throw new Error('비밀번호 변경 API는 다음 단계에서 연결됩니다.');
      },
      async getSessions() {
        return [];
      },
      async revokeSession() {
        throw new Error('세션 해제 API는 다음 단계에서 연결됩니다.');
      },
      async revokeOtherSessions() {
        throw new Error('세션 일괄 해제 API는 다음 단계에서 연결됩니다.');
      },
      async getConsents() {
        const res = await apiRequest<UserConsentsInfo>('/users/me/consents');
        return res.current.map((c) => ({
          id: c.code,
          code: c.code,
          title: c.title,
          version: `v${c.version}`,
          required: c.required,
          agreed: c.agreed,
          agreedAt: c.agreedAt,
          summary: c.summary,
          source: c.source,
          path: c.path,
        }));
      },
      async updateConsent() {
        throw new Error('필수 약관 철회는 회원 탈퇴를 통해 처리됩니다.');
      },
      async getCurrentPolicies() {
        return apiRequest<CurrentPoliciesInfo>('/policies/current');
      },
      async getUserConsents() {
        return apiRequest<UserConsentsInfo>('/users/me/consents');
      },
      async submitConsents(source, consents) {
        return apiRequest<UserConsentsInfo>('/users/me/consents', {
          method: 'POST',
          body: JSON.stringify({ source, consents }),
        });
      },
      async exportUserJson() {
        const [accounts, categories, transactions, savingsGoals] = await Promise.all([
          apiRequest<Account[]>('/accounts'),
          apiRequest<Category[]>('/categories'),
          apiRequest<Transaction[]>('/transactions'),
          apiRequest<SavingsGoal[]>('/savings'),
        ]);
        return JSON.stringify(
          { schemaVersion: '1.0-public', exportedAt: new Date().toISOString(), accounts, categories, transactions, savingsGoals },
          null,
          2
        );
      },
      async importUserJsonSafely(jsonText) {
        const parsed = JSON.parse(jsonText) as { transactions?: ImportCandidateRow[] };
        if (!Array.isArray(parsed.transactions)) {
          throw new Error('올바른 JSON 백업 형식이 아닙니다.');
        }
        const res = await apiRequest<ImportCommitResult>('/transactions/import/commit', {
          method: 'POST',
          body: JSON.stringify(parsed.transactions.map((t) => ({ ...t, selected: true }))),
        });
        return { insertedCount: res.insertedCount, skippedCount: res.skippedDuplicateCount };
      },
      async withdrawAccount(password) {
        await apiRequest<void>('/users/me', {
          method: 'DELETE',
          body: JSON.stringify({ password }),
        });
        setAccessToken(null);
      },
    },
    dashboard: {
      getDashboard: (yearMonth) => apiRequest<DashboardSummary>(`/dashboard?yearMonth=${encodeURIComponent(yearMonth)}`),
    },
    transactions: {
      list: (filter) => apiRequest<Transaction[]>(`/transactions${buildTxQuery(filter)}`),
      getById: async (id) => {
        try {
          return await apiRequest<Transaction>(`/transactions/${id}`);
        } catch {
          return null;
        }
      },
      create: (input) => apiRequest<Transaction>('/transactions', { method: 'POST', body: JSON.stringify(input) }),
      update: (id, input) => apiRequest<Transaction>(`/transactions/${id}`, { method: 'PUT', body: JSON.stringify(input) }),
      remove: (id) => apiRequest<void>(`/transactions/${id}`, { method: 'DELETE' }),
      listTrash: () => apiRequest<Transaction[]>('/transactions/trash'),
      restore: (id) => apiRequest<Transaction>(`/transactions/${id}/restore`, { method: 'POST' }),
      permanentDelete: (id) => apiRequest<void>(`/transactions/${id}/permanent`, { method: 'DELETE' }),
      listOriginalCandidates: (id) => apiRequest<Transaction[]>(`/transactions/${id}/original-candidates`),
      linkOriginalTransaction: (id, originalTxId) =>
        apiRequest<Transaction>(`/transactions/${id}/original-link`, {
          method: 'PUT',
          body: JSON.stringify({ originalTxId }),
        }),
      unlinkOriginalTransaction: (id) =>
        apiRequest<Transaction>(`/transactions/${id}/original-link`, { method: 'DELETE' }),
      linkAccount: (id, accountId) =>
        apiRequest<Transaction>(`/transactions/${id}/account-link`, {
          method: 'PUT',
          body: JSON.stringify({ accountId }),
        }),
      exportCsv: (filter) => apiRequest<string>(`/transactions/export/csv${buildTxQuery(filter)}`),
    },
    accounts: {
      list: () => apiRequest<Account[]>('/accounts'),
      getById: async (id) => {
        try {
          return await apiRequest<Account>(`/accounts/${id}`);
        } catch {
          return null;
        }
      },
      create: (input) => apiRequest<Account>('/accounts', { method: 'POST', body: JSON.stringify(input) }),
      update: (id, input) => apiRequest<Account>(`/accounts/${id}`, { method: 'PUT', body: JSON.stringify(input) }),
      setActive: (id, isActive) =>
        apiRequest<Account>(`/accounts/${id}/active`, { method: 'PATCH', body: JSON.stringify({ isActive }) }),
      setHidden: (id, isHidden) =>
        apiRequest<Account>(`/accounts/${id}/hidden`, { method: 'PATCH', body: JSON.stringify({ isHidden }) }),
    },
    categories: {
      list: () => apiRequest<Category[]>('/categories'),
      create: (input) => apiRequest<Category>('/categories', { method: 'POST', body: JSON.stringify(input) }),
      update: (id, input) => apiRequest<Category>(`/categories/${id}`, { method: 'PUT', body: JSON.stringify(input) }),
      remove: (id) => apiRequest<void>(`/categories/${id}`, { method: 'DELETE' }),
    },
    budgets: {
      getMonthBudget: async (yearMonth) => {
        const data = await apiRequest<Budget | string | null>(
          `/budgets?yearMonth=${encodeURIComponent(yearMonth)}`
        );
        return data && typeof data === 'object' ? data : null;
      },
      saveMonthBudget: (yearMonth, amount) =>
        apiRequest<Budget>('/budgets', { method: 'PUT', body: JSON.stringify({ yearMonth, amount }) }),
    },
    statistics: {
      getSummary: (yearMonth) =>
        apiRequest<StatisticsSummary>(`/statistics?yearMonth=${encodeURIComponent(yearMonth)}`),
    },
    recurring: {
      listRules: () => apiRequest<RecurringRule[]>('/recurring/rules'),
      listDueOccurrences: () => apiRequest<RecurringOccurrence[]>('/recurring/occurrences/due'),
      createRule: (input) => apiRequest<RecurringRule>('/recurring/rules', { method: 'POST', body: JSON.stringify(input) }),
      setRuleActive: (id, isActive) =>
        apiRequest<RecurringRule>(`/recurring/rules/${id}/active`, { method: 'PATCH', body: JSON.stringify({ isActive }) }),
      removeRule: (id) => apiRequest<void>(`/recurring/rules/${id}`, { method: 'DELETE' }),
      confirmOccurrence: (id) => apiRequest<Transaction>(`/recurring/occurrences/${id}/confirm`, { method: 'POST' }),
      skipOccurrence: (id) => apiRequest<void>(`/recurring/occurrences/${id}/skip`, { method: 'POST' }),
    },
    savings: {
      list: () => apiRequest<SavingsGoal[]>('/savings'),
      create: (input) => apiRequest<SavingsGoal>('/savings', { method: 'POST', body: JSON.stringify(input) }),
      update: (id, input) => apiRequest<SavingsGoal>(`/savings/${id}`, { method: 'PUT', body: JSON.stringify(input) }),
      remove: (id) => apiRequest<void>(`/savings/${id}`, { method: 'DELETE' }),
    },
    banks: {
      listCatalog: () => apiRequest<BankCatalogItem[]>('/banks'),
      listConnections: () => apiRequest<BankConnection[]>('/bank-connections'),
      connectMockBank: (bankCode) =>
        apiRequest<BankConnection>(`/bank-connections/mock/${encodeURIComponent(bankCode)}`, { method: 'POST' }),
      disconnect: (id) => apiRequest<void>(`/bank-connections/${id}`, { method: 'DELETE' }),
      reconnectMock: async () => {
        throw new Error('실제 금융 인증 재연결 API는 계약 확정 후 구현됩니다.');
      },
      setAutoSync: (id, enabled) =>
        apiRequest<BankConnection>(`/bank-connections/${id}/auto-sync`, {
          method: 'PATCH',
          body: JSON.stringify({ autoSyncEnabled: enabled }),
        }),
    },
    sync: {
      listLogs: (filter) => {
        const qs = new URLSearchParams();
        if (filter?.bankConnectionId) qs.set('bankConnectionId', filter.bankConnectionId);
        if (filter?.status && filter.status !== 'ALL') qs.set('status', filter.status);
        const s = qs.toString();
        return apiRequest<SyncLog[]>(`/sync/logs${s ? `?${s}` : ''}`);
      },
      runManualSync: (connectionId) =>
        apiRequest<SyncLog>(`/sync/${encodeURIComponent(connectionId)}`, { method: 'POST' }),
    },
  };
}
