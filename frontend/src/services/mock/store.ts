import type {
  BankCatalogItem,
  BankConnection,
  Category,
  ConsentItem,
  RecurringOccurrence,
  RecurringRule,
  SavingsGoal,
  SyncLog,
  Transaction,
  UserProfile,
  UserSession,
} from '../../types/domain';
import { getCurrentYearMonth, shiftYearMonth } from '../../utils/format';

export interface RawAccount {
  id: string;
  name: string;
  accountType: string;
  initialBalance: number;
  isActive: boolean;
  isHidden?: boolean;
  bankConnectionId: string | null;
  bankCode?: 'KAKAOBANK' | 'IBK' | 'WOORI' | null;
  bankName: string | null;
  maskedAccountNumber: string | null;
  lastSyncedAt: string | null;
  createdAt: string;
}

export interface RawBudget {
  id: string;
  yearMonth: string;
  categoryId: string | null;
  amount: number;
}

export interface MockDatabase {
  currentUser: UserProfile | null;
  sessions: UserSession[];
  consents: ConsentItem[];
  accounts: RawAccount[];
  categories: Category[];
  transactions: Transaction[];
  budgets: RawBudget[];
  recurringRules: RecurringRule[];
  recurringOccurrences: RecurringOccurrence[];
  savingsGoals: SavingsGoal[];
  bankCatalog: Omit<BankCatalogItem, 'status' | 'connectedAccountCount' | 'connectionId' | 'lastSyncedAt' | 'statusNote'>[];
  bankConnections: BankConnection[];
  syncLogs: SyncLog[];
}

export const BANK_CATALOG_BASE = [
  { code: 'KAKAOBANK', name: '카카오뱅크', shortLabel: '카뱅', brandColor: '#E5B800' },
  { code: 'TOSSBANK', name: '토스뱅크', shortLabel: '토스', brandColor: '#1B64DA' },
  { code: 'WOORI', name: '우리은행', shortLabel: '우리', brandColor: '#0067AC' },
  { code: 'IBK', name: 'IBK기업은행', shortLabel: 'IBK', brandColor: '#0E4E96' },
  { code: 'HANA', name: '하나은행', shortLabel: '하나', brandColor: '#008485' },
  { code: 'NH', name: 'NH농협은행', shortLabel: '농협', brandColor: '#0B8A3D' },
  { code: 'SHINHAN', name: '신한은행', shortLabel: '신한', brandColor: '#0046FF' },
  { code: 'KB', name: 'KB국민은행', shortLabel: 'KB', brandColor: '#B58900' },
];

export function makeId(prefix: string): string {
  return `${prefix}_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`;
}

export function createInitialMockDatabase(): MockDatabase {
  const ym = getCurrentYearMonth();
  const m1 = shiftYearMonth(ym, -1);
  const m2 = shiftYearMonth(ym, -2);
  const m3 = shiftYearMonth(ym, -3);
  const m4 = shiftYearMonth(ym, -4);
  const m5 = shiftYearMonth(ym, -5);
  const nowIso = new Date().toISOString();

  const categories: Category[] = [
    { id: 'cat_in_1', name: '월급', txType: 'INCOME', color: '#0F8A5F', isDefault: true, transactionCount: 0 },
    { id: 'cat_in_2', name: '부수입', txType: 'INCOME', color: '#16A36E', isDefault: true, transactionCount: 0 },
    { id: 'cat_in_3', name: '용돈', txType: 'INCOME', color: '#2AB382', isDefault: true, transactionCount: 0 },
    { id: 'cat_in_4', name: '금융수익', txType: 'INCOME', color: '#0D9488', isDefault: true, transactionCount: 0 },
    { id: 'cat_in_5', name: '기타', txType: 'INCOME', color: '#6F7C75', isDefault: true, transactionCount: 0 },
    { id: 'cat_ex_1', name: '식비', txType: 'EXPENSE', color: '#D9383A', isDefault: true, transactionCount: 0 },
    { id: 'cat_ex_2', name: '카페·간식', txType: 'EXPENSE', color: '#E09F3E', isDefault: true, transactionCount: 0 },
    { id: 'cat_ex_3', name: '교통', txType: 'EXPENSE', color: '#4F7CAC', isDefault: true, transactionCount: 0 },
    { id: 'cat_ex_4', name: '쇼핑', txType: 'EXPENSE', color: '#8B5CF6', isDefault: true, transactionCount: 0 },
    { id: 'cat_ex_5', name: '주거·통신', txType: 'EXPENSE', color: '#0EA5E9', isDefault: true, transactionCount: 0 },
    { id: 'cat_ex_6', name: '생활용품', txType: 'EXPENSE', color: '#14B8A6', isDefault: true, transactionCount: 0 },
    { id: 'cat_ex_7', name: '의료·건강', txType: 'EXPENSE', color: '#EC4899', isDefault: true, transactionCount: 0 },
    { id: 'cat_ex_8', name: '문화·여가', txType: 'EXPENSE', color: '#6366F1', isDefault: true, transactionCount: 0 },
    { id: 'cat_ex_9', name: '경조사', txType: 'EXPENSE', color: '#F97316', isDefault: true, transactionCount: 0 },
    { id: 'cat_ex_10', name: '기타', txType: 'EXPENSE', color: '#6F7C75', isDefault: true, transactionCount: 0 },
  ];

  const accounts: RawAccount[] = [
    {
      id: 'acc_cash',
      name: '현금',
      accountType: '현금',
      initialBalance: 150000,
      isActive: true,
      bankConnectionId: null,
      bankName: null,
      maskedAccountNumber: null,
      lastSyncedAt: null,
      createdAt: `${m5}-01T09:00:00Z`,
    },
    {
      id: 'acc_bank',
      name: '입출금 통장',
      accountType: '입출금 통장',
      initialBalance: 4200000,
      isActive: true,
      bankConnectionId: 'conn_mock_kb',
      bankName: '카카오뱅크',
      maskedAccountNumber: '3333-**-****-8192',
      lastSyncedAt: new Date(Date.now() - 1000 * 60 * 45).toISOString(),
      createdAt: `${m5}-01T09:00:00Z`,
    },
    {
      id: 'acc_save',
      name: '저축·예금',
      accountType: '저축·예금',
      initialBalance: 8500000,
      isActive: true,
      bankConnectionId: null,
      bankName: null,
      maskedAccountNumber: null,
      lastSyncedAt: null,
      createdAt: `${m5}-01T09:00:00Z`,
    },
  ];

  const txSeeds: Array<{
    id: string;
    txType: 'INCOME' | 'EXPENSE' | 'TRANSFER';
    amount: number;
    txDate: string;
    categoryId: string | null;
    accountId: string | null;
    fromAccountId: string | null;
    toAccountId: string | null;
    title: string;
    memo: string;
    sourceType: 'MANUAL' | 'EXCEL_IMPORT' | 'BANK_API' | 'RECURRING';
    importHash: string | null;
  }> = [
    { id: 'tx_1', txType: 'INCOME', amount: 3450000, txDate: `${ym}-01`, categoryId: 'cat_in_1', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '12월 급여 (Mock)', memo: '테스트 샘플 데이터', sourceType: 'MANUAL', importHash: null },
    { id: 'tx_2', txType: 'EXPENSE', amount: 650000, txDate: `${ym}-02`, categoryId: 'cat_ex_5', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '월세', memo: '자동이체 예정 반영', sourceType: 'RECURRING', importHash: null },
    { id: 'tx_3', txType: 'TRANSFER', amount: 800000, txDate: `${ym}-03`, categoryId: null, accountId: null, fromAccountId: 'acc_bank', toAccountId: 'acc_save', title: '비상금 적립 이체', memo: '', sourceType: 'MANUAL', importHash: null },
    { id: 'tx_4', txType: 'EXPENSE', amount: 52000, txDate: `${ym}-05`, categoryId: 'cat_ex_1', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '마트 장보기', memo: '', sourceType: 'EXCEL_IMPORT', importHash: 'sha256_mock_sample_004' },
    { id: 'tx_5', txType: 'EXPENSE', amount: 5800, txDate: `${ym}-06`, categoryId: 'cat_ex_2', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '아메리카노', memo: '오전 커피', sourceType: 'MANUAL', importHash: null },
    { id: 'tx_6', txType: 'EXPENSE', amount: 64000, txDate: `${ym}-08`, categoryId: 'cat_ex_3', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '대중교통 정기권', memo: '', sourceType: 'MANUAL', importHash: null },
    { id: 'tx_7', txType: 'EXPENSE', amount: 118000, txDate: `${ym}-10`, categoryId: 'cat_ex_4', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '겨울 니트 구매', memo: '', sourceType: 'MANUAL', importHash: null },
    { id: 'tx_8', txType: 'INCOME', amount: 3450000, txDate: `${m1}-01`, categoryId: 'cat_in_1', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '급여', memo: '', sourceType: 'MANUAL', importHash: null },
    { id: 'tx_9', txType: 'EXPENSE', amount: 1940000, txDate: `${m1}-15`, categoryId: 'cat_ex_1', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '전월 생활비 합계', memo: '', sourceType: 'MANUAL', importHash: null },
    { id: 'tx_10', txType: 'INCOME', amount: 3400000, txDate: `${m2}-01`, categoryId: 'cat_in_1', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '급여', memo: '', sourceType: 'MANUAL', importHash: null },
    { id: 'tx_11', txType: 'EXPENSE', amount: 1750000, txDate: `${m2}-15`, categoryId: 'cat_ex_5', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '월 생활비', memo: '', sourceType: 'MANUAL', importHash: null },
    { id: 'tx_12', txType: 'INCOME', amount: 3400000, txDate: `${m3}-01`, categoryId: 'cat_in_1', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '급여', memo: '', sourceType: 'MANUAL', importHash: null },
    { id: 'tx_13', txType: 'EXPENSE', amount: 2120000, txDate: `${m3}-15`, categoryId: 'cat_ex_4', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '월 생활비', memo: '', sourceType: 'MANUAL', importHash: null },
    { id: 'tx_14', txType: 'INCOME', amount: 3350000, txDate: `${m4}-01`, categoryId: 'cat_in_1', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '급여', memo: '', sourceType: 'MANUAL', importHash: null },
    { id: 'tx_15', txType: 'EXPENSE', amount: 1680000, txDate: `${m4}-15`, categoryId: 'cat_ex_1', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '월 생활비', memo: '', sourceType: 'MANUAL', importHash: null },
    { id: 'tx_16', txType: 'INCOME', amount: 3350000, txDate: `${m5}-01`, categoryId: 'cat_in_1', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '급여', memo: '', sourceType: 'MANUAL', importHash: null },
    { id: 'tx_17', txType: 'EXPENSE', amount: 1810000, txDate: `${m5}-15`, categoryId: 'cat_ex_3', accountId: 'acc_bank', fromAccountId: null, toAccountId: null, title: '월 생활비', memo: '', sourceType: 'MANUAL', importHash: null },
  ];

  const transactions: Transaction[] = txSeeds.map((t) => ({
    ...t,
    recurringRuleId: t.sourceType === 'RECURRING' ? 'rec_1' : null,
    externalTxId: null,
    createdAt: `${t.txDate}T09:00:00Z`,
    updatedAt: `${t.txDate}T09:00:00Z`,
  }));

  return {
    currentUser: {
      id: 'user_demo_mock',
      email: 'demo@mymoney.local',
      displayName: '홍길동 (Mock)',
      emailVerified: true,
      currency: 'KRW',
      theme: 'light',
      createdAt: `${m5}-01T00:00:00Z`,
      isMockSession: true,
    },
    sessions: [
      { id: 'sess_1', deviceLabel: 'Windows · Chrome (현재 기기)', lastActiveAt: nowIso, isCurrent: true },
      { id: 'sess_2', deviceLabel: 'iPhone · Safari (개발 테스트)', lastActiveAt: new Date(Date.now() - 86400000 * 2).toISOString(), isCurrent: false },
    ],
    consents: [
      { id: 'con_tos', code: 'TERMS_OF_SERVICE', title: '서비스 이용약관', version: 'v1.0', required: true, agreed: true, agreedAt: `${m5}-01T00:00:00Z`, summary: 'MY-MONEY 가계부 및 자산 관리 서비스 이용 조건' },
      { id: 'con_priv', code: 'PRIVACY_POLICY', title: '개인정보 수집 및 이용 동의', version: 'v1.0', required: true, agreed: true, agreedAt: `${m5}-01T00:00:00Z`, summary: '회원 식별 및 가계부 데이터 저장을 위한 최소 정보 처리' },
      { id: 'con_mkt', code: 'MARKETING_OPT_IN', title: '혜택 및 서비스 소식 알림', version: 'v1.0', required: false, agreed: false, agreedAt: null, summary: '신규 기능 안내 및 이벤트 알림 수신(선택)' },
    ],
    accounts,
    categories,
    transactions,
    budgets: [{ id: `budget_${ym}_ALL`, yearMonth: ym, categoryId: null, amount: 1500000 }],
    recurringRules: [
      { id: 'rec_1', txType: 'EXPENSE', title: '월세', amount: 650000, categoryId: 'cat_ex_5', accountId: 'acc_bank', frequency: 'MONTHLY', startDate: `${m5}-02`, endDate: null, nextDate: `${shiftYearMonth(ym, 1)}-02`, isActive: true },
      { id: 'rec_2', txType: 'EXPENSE', title: '넷플릭스', amount: 17000, categoryId: 'cat_ex_8', accountId: 'acc_bank', frequency: 'MONTHLY', startDate: `${m2}-15`, endDate: null, nextDate: `${ym}-15`, isActive: true },
    ],
    recurringOccurrences: [
      { id: `occ_rec_2_${ym}-15`, recurringRuleId: 'rec_2', title: '넷플릭스', txType: 'EXPENSE', amount: 17000, scheduledDate: `${ym}-15`, status: 'PENDING', transactionId: null },
    ],
    savingsGoals: [
      { id: 'sav_1', name: '비상금 1,000만원', targetAmount: 10000000, currentAmount: 6400000, targetDate: `${shiftYearMonth(ym, 6)}-30`, isCompleted: false },
      { id: 'sav_2', name: '일본 여행 자금', targetAmount: 2500000, currentAmount: 1850000, targetDate: `${shiftYearMonth(ym, 4)}-15`, isCompleted: false },
    ],
    bankCatalog: BANK_CATALOG_BASE,
    bankConnections: [
      {
        id: 'conn_mock_kb',
        bankCode: 'KAKAOBANK',
        bankName: '카카오뱅크',
        status: 'CONNECTED',
        autoSyncEnabled: true,
        connectedAccountCount: 1,
        lastSyncedAt: new Date(Date.now() - 1000 * 60 * 45).toISOString(),
        lastSyncStatus: 'SUCCESS',
        lastInsertedCount: 3,
        lastSkippedDuplicateCount: 1,
        failureReason: null,
        isMock: true,
      },
      {
        id: 'conn_mock_toss',
        bankCode: 'TOSSBANK',
        bankName: '토스뱅크',
        status: 'EXPIRED',
        autoSyncEnabled: true,
        connectedAccountCount: 0,
        lastSyncedAt: new Date(Date.now() - 1000 * 60 * 60 * 72).toISOString(),
        lastSyncStatus: 'FAILED',
        lastInsertedCount: 0,
        lastSkippedDuplicateCount: 0,
        failureReason: '[Mock] 인증서 유효기간이 만료되어 재연결이 필요합니다.',
        isMock: true,
      },
    ],
    syncLogs: [
      {
        id: 'log_1',
        bankConnectionId: 'conn_mock_kb',
        bankName: '카카오뱅크',
        triggerType: 'MANUAL',
        status: 'SUCCESS',
        fetchedCount: 4,
        insertedCount: 3,
        skippedDuplicateCount: 1,
        errorMessage: null,
        startedAt: new Date(Date.now() - 1000 * 60 * 46).toISOString(),
        finishedAt: new Date(Date.now() - 1000 * 60 * 45).toISOString(),
        isMock: true,
      },
      {
        id: 'log_2',
        bankConnectionId: 'conn_mock_toss',
        bankName: '토스뱅크',
        triggerType: 'AUTO',
        status: 'FAILED',
        fetchedCount: 0,
        insertedCount: 0,
        skippedDuplicateCount: 0,
        errorMessage: '[Mock] 인증 만료(TOKEN_EXPIRED) — 재인증이 필요합니다.',
        startedAt: new Date(Date.now() - 1000 * 60 * 60 * 72).toISOString(),
        finishedAt: new Date(Date.now() - 1000 * 60 * 60 * 72 + 4000).toISOString(),
        isMock: true,
      },
    ],
  };
}

export const mockDb: MockDatabase = createInitialMockDatabase();
