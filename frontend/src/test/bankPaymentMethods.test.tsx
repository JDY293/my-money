import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { getPaymentMethodLabel } from '../utils/paymentMethod';
import type { BankAccountLinkStatus } from '../types/domain';

const { apiRequestMock, showToastMock } = vi.hoisted(() => ({
  apiRequestMock: vi.fn(),
  showToastMock: vi.fn(),
}));

vi.mock('../services/api/httpClient', () => ({
  apiRequest: apiRequestMock,
}));

vi.mock('../services', () => ({
  services: {
    isMockMode: false,
    auth: {
      getSessions: vi.fn().mockResolvedValue([]),
      changePassword: vi.fn(),
      revokeOtherSessions: vi.fn(),
      revokeSession: vi.fn(),
    },
  },
}));

vi.mock('../context/AppContext', () => ({
  useApp: () => ({ showToast: showToastMock }),
}));

import { SecurityPage } from '../pages/settings/SecurityPage';

const ACCOUNT_LINKS: BankAccountLinkStatus[] = [
  {
    bankCode: 'KAKAOBANK',
    bankName: '카카오뱅크',
    accountCount: 1,
    matchReadyAccountCount: 1,
    accounts: [
      { id: 'a-1', name: '카카오 주거래', maskedAccountNumber: '3333-01-1234567', isActive: true, matchReady: true },
    ],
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
    matchReadyAccountCount: 0,
    accounts: [
      { id: 'a-2', name: '우리 생활비', maskedAccountNumber: null, isActive: true, matchReady: false },
    ],
  },
];

describe('auto-collect account link settings', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('preserves historical payment method snapshot label helper', () => {
    expect(getPaymentMethodLabel('CUSTOM:deleted', '삭제된페이')).toBe('삭제된페이');
    expect(getPaymentMethodLabel('CASH', null)).toBe('현금');
    expect(getPaymentMethodLabel(undefined)).toBe('현금');
  });

  it('renders account link status for 3 banks and removes legacy custom payment method UI', async () => {
    apiRequestMock.mockImplementation((path: string) => {
      if (path === '/notification-ingest/devices') return Promise.resolve([]);
      if (path === '/notification-ingest/status') {
        return Promise.resolve({ enabled: true, activeDeviceCount: 1, ingestedTransactionCount: 5, lastDeviceSeenAt: null });
      }
      if (path === '/notification-ingest/account-links') return Promise.resolve(ACCOUNT_LINKS);
      return Promise.reject(new Error(`Unexpected call: ${path}`));
    });

    render(
      <MemoryRouter>
        <SecurityPage />
      </MemoryRouter>
    );

    expect(await screen.findByText('자동 수집 거래 계좌 연결')).toBeInTheDocument();
    expect(screen.getByText('카카오뱅크')).toBeInTheDocument();
    expect(screen.getByText('IBK기업은행')).toBeInTheDocument();
    expect(screen.getByText('우리은행')).toBeInTheDocument();
    expect(screen.queryByText('하나은행')).not.toBeInTheDocument();

    expect(await screen.findByText('카카오 주거래')).toBeInTheDocument();
    expect(screen.getByText('자동 연결 가능 (1개)')).toBeInTheDocument();
    expect(screen.getByText('계좌 미등록')).toBeInTheDocument();
    expect(screen.getAllByText('계좌번호 미입력').length).toBeGreaterThanOrEqual(1);

    // Legacy custom payment method management UI must be completely removed
    expect(screen.queryByLabelText('사용자 지정 결제수단 이름')).not.toBeInTheDocument();
    expect(screen.queryByText('1. 기본 제공 결제수단')).not.toBeInTheDocument();
    expect(screen.queryByText('2. 사용자 지정 결제수단 관리')).not.toBeInTheDocument();
  });
});
