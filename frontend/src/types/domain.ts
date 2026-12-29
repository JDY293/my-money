export type TxType = 'INCOME' | 'EXPENSE' | 'TRANSFER';
export type BuiltInPaymentMethod = 'CASH' | 'TRANSFER' | 'DEBIT_CARD' | 'CREDIT_CARD' | 'OTHER';
export type PaymentMethod = BuiltInPaymentMethod | (string & {});
export type PaymentMethodBankCode = 'KAKAOBANK' | 'IBK' | 'WOORI';
export type SourceType = 'MANUAL' | 'EXCEL_IMPORT' | 'BANK_API' | 'RECURRING' | 'ANDROID_NOTIFICATION';
export type Frequency = 'DAILY' | 'WEEKLY' | 'MONTHLY' | 'YEARLY';
export type OccurrenceStatus = 'PENDING' | 'CONFIRMED' | 'SKIPPED';

export type BankConnectionStatus =
  | 'PREPARING'
  | 'MOCK_READY'
  | 'NOT_CONNECTED'
  | 'CONNECTING'
  | 'CONNECTED'
  | 'SYNCING'
  | 'EXPIRED'
  | 'ERROR';

export interface UserProfile {
  id: string;
  email: string;
  displayName: string;
  emailVerified: boolean;
  currency: string;
  theme: 'light';
  createdAt: string;
  isMockSession: boolean;
}

export interface UserSession {
  id: string;
  deviceLabel: string;
  lastActiveAt: string;
  isCurrent: boolean;
}

export interface ConsentItem {
  id: string;
  code: string;
  title: string;
  version: string;
  required: boolean;
  agreed: boolean;
  agreedAt: string | null;
  summary: string;
  source?: string | null;
  path?: string;
}

export interface PolicyDocumentInfo {
  code: string;
  title: string;
  version: string;
  effectiveDate: string;
  required: boolean;
  summary: string;
  path: string;
}

export interface CurrentPoliciesInfo {
  operatorType: string;
  operatorName: string;
  serviceScope: string;
  privacyContactEmail: string;
  privacyContactConfigured: boolean;
  emailSendLogRetentionDays: number;
  trashRetentionDays: number;
  policies: PolicyDocumentInfo[];
}

export interface ConsentEventItem {
  id: string;
  consentCode: string;
  policyVersion: string;
  action: 'AGREED' | 'WITHDRAWN';
  source: 'SIGNUP' | 'SETTINGS' | 'RECONSENT';
  occurredAt: string;
}

export interface ConsentSubmission {
  consentCode: string;
  policyVersion: string;
  action: 'AGREED' | 'WITHDRAWN';
}

export interface UserConsentsInfo {
  requiresReconsent: boolean;
  privacyContactEmail: string;
  privacyContactConfigured: boolean;
  current: Array<{
    code: string;
    title: string;
    version: string;
    required: boolean;
    agreed: boolean;
    agreedAt: string | null;
    source: string | null;
    summary: string;
    path: string;
  }>;
  history: ConsentEventItem[];
}

export interface Account {
  id: string;
  name: string;
  accountType: string;
  initialBalance: number;
  balance: number;
  isActive: boolean;
  isHidden?: boolean;
  bankConnectionId: string | null;
  bankCode?: PaymentMethodBankCode | null;
  bankName: string | null;
  maskedAccountNumber: string | null;
  lastSyncedAt: string | null;
  createdAt: string;
}

export interface Category {
  id: string;
  name: string;
  txType: 'INCOME' | 'EXPENSE';
  color: string;
  isDefault: boolean;
  transactionCount: number;
}

export interface Transaction {
  id: string;
  txType: TxType;
  amount: number;
  txDate: string;
  categoryId: string | null;
  accountId: string | null;
  fromAccountId: string | null;
  toAccountId: string | null;
  recurringRuleId: string | null;
  title: string;
  memo: string;
  sourceType: SourceType;
  externalTxId: string | null;
  importHash: string | null;
  txStatus?: 'NORMAL' | 'CANCELED' | 'CORRECTED';
  originalTxId?: string | null;
  categorySource?: 'AUTO' | 'USER';
  categoryConfidence?: number;
  paymentMethod?: PaymentMethod;
  paymentMethodName?: string;
  deletedAt?: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface LinkedAccountSummary {
  id: string;
  name: string;
  maskedAccountNumber: string | null;
  isActive: boolean;
  matchReady: boolean;
}

export interface BankAccountLinkStatus {
  bankCode: PaymentMethodBankCode;
  bankName: string;
  accountCount: number;
  matchReadyAccountCount: number;
  accounts: LinkedAccountSummary[];
}

export interface CustomPaymentMethod {
  id: string;
  code: string;
  name: string;
  createdAt: string;
  updatedAt: string;
}

export interface BankPaymentMethodSetting {
  bankCode: PaymentMethodBankCode;
  bankName: string;
  paymentMethod: PaymentMethod;
  paymentMethodName?: string;
  updatedAt: string | null;
}

export interface TransactionFilter {
  yearMonth?: string;
  from?: string;
  to?: string;
  txType?: TxType | 'ALL';
  categoryId?: string | 'ALL';
  accountId?: string | 'ALL';
  query?: string;
}

export interface Budget {
  id: string;
  yearMonth: string;
  categoryId: string | null;
  amount: number;
  spent: number;
  remaining: number;
  usageRate: number;
}

export interface RecurringRule {
  id: string;
  txType: 'INCOME' | 'EXPENSE';
  title: string;
  amount: number;
  categoryId: string;
  accountId: string;
  frequency: Frequency;
  startDate: string;
  endDate: string | null;
  nextDate: string;
  isActive: boolean;
}

export interface RecurringOccurrence {
  id: string;
  recurringRuleId: string;
  title: string;
  txType: 'INCOME' | 'EXPENSE';
  amount: number;
  scheduledDate: string;
  status: OccurrenceStatus;
  transactionId: string | null;
}

export interface SavingsGoal {
  id: string;
  name: string;
  targetAmount: number;
  currentAmount: number;
  targetDate: string | null;
  isCompleted: boolean;
}

export interface BankCatalogItem {
  code: string;
  name: string;
  shortLabel: string;
  brandColor: string;
  status: BankConnectionStatus;
  connectedAccountCount: number;
  connectionId: string | null;
  lastSyncedAt: string | null;
  statusNote: string;
}

export interface BankConnection {
  id: string;
  bankCode: string;
  bankName: string;
  status: BankConnectionStatus;
  autoSyncEnabled: boolean;
  connectedAccountCount: number;
  lastSyncedAt: string | null;
  lastSyncStatus: 'SUCCESS' | 'PARTIAL' | 'FAILED' | null;
  lastInsertedCount: number;
  lastSkippedDuplicateCount: number;
  failureReason: string | null;
  isMock: boolean;
}

export interface SyncLog {
  id: string;
  bankConnectionId: string;
  bankName: string;
  triggerType: 'AUTO' | 'MANUAL';
  status: 'SUCCESS' | 'PARTIAL' | 'FAILED';
  fetchedCount: number;
  insertedCount: number;
  skippedDuplicateCount: number;
  errorMessage: string | null;
  startedAt: string;
  finishedAt: string;
  isMock: boolean;
}

export interface MonthlyPoint {
  yearMonth: string;
  label: string;
  income: number;
  expense: number;
  net: number;
  assets: number;
}

export interface CategoryBreakdownItem {
  categoryId: string | null;
  name: string;
  color: string;
  amount: number;
  percentage: number;
}

export interface DashboardSummary {
  yearMonth: string;
  totalNetWorth: number;
  totalAccountBalance: number;
  monthIncome: number;
  monthExpense: number;
  monthNet: number;
  budget: Budget | null;
  savingsTotalTarget: number;
  savingsTotalCurrent: number;
  savingsRate: number;
  recentTransactions: Transaction[];
  accountBalances: Account[];
  assetTrend: MonthlyPoint[];
  categorySummary: CategoryBreakdownItem[];
  bankSummary: {
    totalSupported: number;
    connectedCount: number;
    issueCount: number;
    lastSyncedAt: string | null;
    isMockMode: boolean;
  };
}

export interface StatisticsSummary {
  yearMonth: string;
  monthIncome: number;
  monthExpense: number;
  monthNet: number;
  savingRate: number;
  momExpenseDiff: number;
  yearIncome: number;
  yearExpense: number;
  expenseCategories: CategoryBreakdownItem[];
  incomeCategories: CategoryBreakdownItem[];
  last6Months: MonthlyPoint[];
  last12Months: MonthlyPoint[];
}

export interface ImportCandidateRow {
  tempId: string;
  selected: boolean;
  isDuplicate: boolean;
  importHash: string;
  sourceType: 'EXCEL_IMPORT';
  dateTime: string;
  txDate: string;
  txType: 'INCOME' | 'EXPENSE';
  amount: number;
  title: string;
  memo: string;
  txKind: string;
  accountId: string;
  categoryId: string | null;
}

export interface ImportCommitResult {
  insertedCount: number;
  skippedDuplicateCount: number;
}
