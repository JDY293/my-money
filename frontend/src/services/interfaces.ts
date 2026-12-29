import type {
  Account,
  BankCatalogItem,
  BankConnection,
  Budget,
  Category,
  ConsentItem,
  ConsentSubmission,
  CurrentPoliciesInfo,
  DashboardSummary,
  Frequency,
  RecurringOccurrence,
  RecurringRule,
  SavingsGoal,
  StatisticsSummary,
  SyncLog,
  Transaction,
  TransactionFilter,
  TxType,
  UserConsentsInfo,
  UserProfile,
  UserSession,
} from '../types/domain';

export interface AuthService {
  getCurrentUser(): Promise<UserProfile | null>;
  login(email: string, password: string): Promise<UserProfile>;
  signup(input: {
    displayName: string;
    email: string;
    password: string;
    consents?: ConsentSubmission[];
  }): Promise<{
    email: string;
    emailSent?: boolean;
    emailStatus?: string;
    message?: string;
  }>;
  verifyEmail(token: string): Promise<{ verified: boolean; status: string; message: string }>;
  resendVerification(email: string): Promise<{
    emailSent: boolean;
    status: string;
    message: string;
    retryAfterSeconds: number;
  }>;
  requestPasswordReset(email: string): Promise<{ message: string }>;
  resetPassword(token: string, newPassword: string): Promise<{ message: string }>;
  logout(): Promise<void>;
  updateProfile(displayName: string): Promise<UserProfile>;
  changePassword(currentPassword: string, newPassword: string): Promise<void>;
  getSessions(): Promise<UserSession[]>;
  revokeSession(sessionId: string): Promise<void>;
  revokeOtherSessions(): Promise<void>;
  getConsents(): Promise<ConsentItem[]>;
  updateConsent(consentId: string, agreed: boolean): Promise<ConsentItem[]>;
  getCurrentPolicies(): Promise<CurrentPoliciesInfo>;
  getUserConsents(): Promise<UserConsentsInfo>;
  submitConsents(source: 'SETTINGS' | 'RECONSENT', consents: ConsentSubmission[]): Promise<UserConsentsInfo>;
  exportUserJson(): Promise<string>;
  importUserJsonSafely(jsonText: string): Promise<{ insertedCount: number; skippedCount: number }>;
  withdrawAccount(password: string): Promise<void>;
}

export interface DashboardService {
  getDashboard(yearMonth: string): Promise<DashboardSummary>;
}

export interface TransactionService {
  list(filter?: TransactionFilter): Promise<Transaction[]>;
  getById(id: string): Promise<Transaction | null>;
  create(input: Omit<Transaction, 'id' | 'createdAt' | 'updatedAt'>): Promise<Transaction>;
  update(
    id: string,
    input: Partial<Pick<Transaction, 'txType' | 'amount' | 'txDate' | 'categoryId' | 'accountId' | 'fromAccountId' | 'toAccountId' | 'title' | 'memo'>>
  ): Promise<Transaction>;
  remove(id: string): Promise<void>;
  listTrash(): Promise<Transaction[]>;
  restore(id: string): Promise<Transaction>;
  permanentDelete(id: string): Promise<void>;
  listOriginalCandidates(id: string): Promise<Transaction[]>;
  linkOriginalTransaction(id: string, originalTxId: string): Promise<Transaction>;
  unlinkOriginalTransaction(id: string): Promise<Transaction>;
  linkAccount(id: string, accountId: string): Promise<Transaction>;
  exportCsv(filter?: TransactionFilter): Promise<string>;
}

export interface AccountService {
  list(): Promise<Account[]>;
  getById(id: string): Promise<Account | null>;
  create(input: { name: string; accountType: string; initialBalance: number; bankCode?: string | null; maskedAccountNumber?: string | null }): Promise<Account>;
  update(id: string, input: { name: string; accountType: string; initialBalance: number; bankCode?: string | null; maskedAccountNumber?: string | null }): Promise<Account>;
  setActive(id: string, isActive: boolean): Promise<Account>;
  setHidden(id: string, isHidden: boolean): Promise<Account>;
}

export interface CategoryService {
  list(): Promise<Category[]>;
  create(input: { name: string; txType: 'INCOME' | 'EXPENSE'; color: string }): Promise<Category>;
  update(id: string, input: { name: string; color: string }): Promise<Category>;
  remove(id: string): Promise<void>;
}

export interface BudgetService {
  getMonthBudget(yearMonth: string): Promise<Budget | null>;
  saveMonthBudget(yearMonth: string, amount: number): Promise<Budget>;
}

export interface StatisticsService {
  getSummary(yearMonth: string): Promise<StatisticsSummary>;
}

export interface RecurringService {
  listRules(): Promise<RecurringRule[]>;
  listDueOccurrences(): Promise<RecurringOccurrence[]>;
  createRule(input: {
    txType: 'INCOME' | 'EXPENSE';
    title: string;
    amount: number;
    categoryId: string;
    accountId: string;
    frequency: Frequency;
    startDate: string;
    endDate: string | null;
  }): Promise<RecurringRule>;
  setRuleActive(id: string, isActive: boolean): Promise<RecurringRule>;
  removeRule(id: string): Promise<void>;
  confirmOccurrence(occurrenceId: string): Promise<Transaction>;
  skipOccurrence(occurrenceId: string): Promise<void>;
}

export interface SavingsService {
  list(): Promise<SavingsGoal[]>;
  create(input: { name: string; targetAmount: number; currentAmount: number; targetDate: string | null }): Promise<SavingsGoal>;
  update(id: string, input: { name: string; targetAmount: number; currentAmount: number; targetDate: string | null }): Promise<SavingsGoal>;
  remove(id: string): Promise<void>;
}

export interface BankConnectionService {
  listCatalog(): Promise<BankCatalogItem[]>;
  listConnections(): Promise<BankConnection[]>;
  connectMockBank(bankCode: string): Promise<BankConnection>;
  disconnect(connectionId: string): Promise<void>;
  reconnectMock(connectionId: string): Promise<BankConnection>;
  setAutoSync(connectionId: string, enabled: boolean): Promise<BankConnection>;
}

export interface SyncService {
  listLogs(filter?: { bankConnectionId?: string; status?: 'ALL' | 'SUCCESS' | 'PARTIAL' | 'FAILED' }): Promise<SyncLog[]>;
  runManualSync(connectionId: string): Promise<SyncLog>;
}

export interface ServiceContainer {
  auth: AuthService;
  dashboard: DashboardService;
  transactions: TransactionService;
  accounts: AccountService;
  categories: CategoryService;
  budgets: BudgetService;
  statistics: StatisticsService;
  recurring: RecurringService;
  savings: SavingsService;
  banks: BankConnectionService;
  sync: SyncService;
  isMockMode: boolean;
}

export type TxTypeFilter = TxType | 'ALL';
