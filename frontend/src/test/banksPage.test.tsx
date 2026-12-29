import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { BankAccountLinkStatus, BankCatalogItem, Transaction } from '../types/domain';

const { apiRequestMock, listCatalogMock, listTransactionsMock, showToastMock } = vi.hoisted(() => ({
  apiRequestMock: vi.fn(),
  listCatalogMock: vi.fn(),
  listTransactionsMock: vi.fn(),
  showToastMock: vi.fn(),
}));

vi.mock('../services/api/httpClient', () => ({
  apiRequest: apiRequestMock,
}));

vi.mock('../services', () => ({
  services: {
    isMockMode: false,
    banks: { listCatalog: listCatalogMock },
    transactions: { list: listTransactionsMock },
  },
}));

vi.mock('../context/AppContext', () => ({
  useApp: () => ({ dataVersion: 0, bumpDataVersion: vi.fn(), showToast: showToastMock }),
}));

import { BanksPage } from '../pages/banks/BanksPage';

const CATALOG: BankCatalogItem[] = [
  { code: 'KAKAOBANK', name: '카카오뱅크', shortLabel: '카뱅', brandColor: '#FEE500', status: 'MOCK_READY', connectedAccountCount: 0, connectionId: null, lastSyncedAt: null, statusNote: '' },
  { code: 'IBK', name: 'IBK기업은행', shortLabel: 'IBK', brandColor: '#004EA2', status: 'MOCK_READY', connectedAccountCount: 0, connectionId: null, lastSyncedAt: null, statusNote: '' },
  { code: 'WOORI', name: '우리은행', shortLabel: '우리', brandColor: '#0067AC', status: 'MOCK_READY', connectedAccountCount: 0, connectionId: null, lastSyncedAt: null, statusNote: '' },
  { code: 'HANA', name: '하나은행', shortLabel: '하나', brandColor: '#008485', status: 'MOCK_READY', connectedAccountCount: 0, connectionId: null, lastSyncedAt: null, statusNote: '' },
];

const LINKS: BankAccountLinkStatus[] = [
  {
    bankCode: 'KAKAOBANK',
    bankName: '카카오뱅크',
    accountCount: 1,
    matchReadyAccountCount: 1,
    accounts: [{ id: 'acc-k', name: '카카오 주거래', maskedAccountNumber: '3333-**-1234', isActive: true, matchReady: true }],
  },
  {
    bankCode: 'IBK',
    bankName: 'IBK기업은행',
    accountCount: 0,
    matchReadyAccountCount: 0,
    accounts: [],
  },
  {
    bankCode: 'WOORI',
    bankName: '우리은행',
    accountCount: 1,
    matchReadyAccountCount: 1,
    accounts: [{ id: 'acc-w', name: '우리 생활비', maskedAccountNumber: '1002-***-5678', isActive: true, matchReady: true }],
  },
];

const TXS: Transaction[] = [
  {
    id: 'tx-1',
    txType: 'INCOME',
    amount: 1000,
    txDate: '2026-12-29',
    categoryId: null,
    accountId: 'acc-k',
    fromAccountId: null,
    toAccountId: null,
    recurringRuleId: null,
    title: '입금',
    memo: '',
    sourceType: 'ANDROID_NOTIFICATION',
    externalTxId: 'ext-1',
    importHash: null,
    txStatus: 'NORMAL',
    createdAt: '2026-12-29T11:50:00Z',
    updatedAt: '2026-12-29T11:50:00Z',
  },
  {
    id: 'tx-2',
    txType: 'EXPENSE',
    amount: 2000,
    txDate: '2026-12-29',
    categoryId: null,
    accountId: null,
    fromAccountId: null,
    toAccountId: null,
    recurringRuleId: null,
    title: '출금',
    memo: '',
    sourceType: 'ANDROID_NOTIFICATION',
    externalTxId: 'ext-2',
    importHash: null,
    txStatus: 'NORMAL',
    createdAt: '2026-12-29T11:30:00Z',
    updatedAt: '2026-12-29T11:30:00Z',
  },
];

describe('BanksPage redesign', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('shows summary KPIs, 3 supported banks with linked accounts, HANA as unsupported, and honest read-only auto-send labels', async () => {
    listCatalogMock.mockResolvedValue(CATALOG);
    listTransactionsMock.mockResolvedValue(TXS);
    apiRequestMock.mockImplementation((path: string) => {
      if (path === '/notification-ingest/status') {
        return Promise.resolve({
          enabled: true,
          activeDeviceCount: 1,
          ingestedTransactionCount: 2,
          lastDeviceSeenAt: '2026-12-29T11:50:00Z',
        });
      }
      if (path === '/notification-ingest/account-links') return Promise.resolve(LINKS);
      return Promise.reject(new Error(`Unexpected: ${path}`));
    });

    render(
      <MemoryRouter>
        <BanksPage />
      </MemoryRouter>
    );

    expect(await screen.findByText('지원 은행별 관리')).toBeInTheDocument();
    expect(screen.getByText('등록 1대')).toBeInTheDocument();
    expect(screen.getByText('3개 · 2건')).toBeInTheDocument();
    expect(screen.getByText('1건')).toBeInTheDocument();
    expect(screen.getByText('입금 1 · 출금 0')).toBeInTheDocument();
    expect(screen.getByText('카카오뱅크')).toBeInTheDocument();
    expect(screen.getByText('IBK기업은행')).toBeInTheDocument();
    expect(screen.getByText('우리은행')).toBeInTheDocument();
    expect(screen.getByText('하나은행')).toBeInTheDocument();
    expect(screen.getByText('미지원 · 차단')).toBeInTheDocument();
    expect(screen.getAllByText('확인 불가 (앱 설정)').length).toBe(3);
    expect(screen.getAllByText('계좌 미연결').length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText('연결하러 가기')).toBeInTheDocument();
  });

  it('shows 확인 불가 honestly when status and link APIs fail without inventing zeros', async () => {
    listCatalogMock.mockResolvedValue(CATALOG);
    listTransactionsMock.mockRejectedValue(new Error('TX failed'));
    apiRequestMock.mockRejectedValue(new Error('API failed'));

    render(
      <MemoryRouter>
        <BanksPage />
      </MemoryRouter>
    );

    expect(await screen.findByRole('status')).toHaveTextContent('확인 불가');
    expect(screen.getAllByText('확인 불가').length).toBeGreaterThanOrEqual(3);
  });
});
