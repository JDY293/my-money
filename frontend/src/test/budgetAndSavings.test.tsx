import { afterEach, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { AppProvider } from '../context/AppContext';
import { DashboardPage } from '../pages/ledger/DashboardPage';
import { SavingsPage } from '../pages/ledger/SavingsPage';
import { services } from '../services';

afterEach(() => {
  vi.restoreAllMocks();
});

describe('SavingsPage net worth auto-sync', () => {
  it('syncs current amount with active accounts sum, caps rate at 100%, and preserves manual amount', async () => {
    vi.spyOn(services.savings, 'list').mockResolvedValue([
      { id: 'g1', name: '비상금 목표', targetAmount: 400000, currentAmount: 10000, targetDate: null, isCompleted: false },
    ]);
    vi.spyOn(services.accounts, 'list').mockResolvedValue([
      { id: 'a1', name: '카카오', accountType: '입출금 통장', initialBalance: 300000, balance: 300000, isActive: true, isHidden: false, bankConnectionId: null, bankName: null, maskedAccountNumber: null, lastSyncedAt: null, createdAt: '2026-12-31T00:00:00Z' },
      { id: 'a2', name: '우리', accountType: '입출금 통장', initialBalance: 200000, balance: 200000, isActive: true, isHidden: false, bankConnectionId: null, bankName: null, maskedAccountNumber: null, lastSyncedAt: null, createdAt: '2026-12-31T00:00:00Z' },
      { id: 'a3', name: '비활성계좌', accountType: '예금', initialBalance: 900000, balance: 900000, isActive: false, isHidden: false, bankConnectionId: null, bankName: null, maskedAccountNumber: null, lastSyncedAt: null, createdAt: '2026-12-31T00:00:00Z' },
    ]);

    render(
      <MemoryRouter>
        <AppProvider>
          <SavingsPage />
        </AppProvider>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('비상금 목표')).toBeInTheDocument();
    });
    // Active sum = 500,000 (inactive 900,000 excluded), target = 400,000 -> capped at 100%
    expect(screen.getAllByText('100%').length).toBeGreaterThanOrEqual(2);
    expect(screen.getAllByText(/₩500,000/).length).toBeGreaterThanOrEqual(1);
    // Stored manual amount preserved and displayed separately
    expect(screen.getByText(/저장된 수동 적립액: ₩10,000/)).toBeInTheDocument();
  });
});

describe('Dashboard budget usage rate and individual savings goals', () => {
  const baseDashboard = {
    yearMonth: '2026-12',
    totalNetWorth: 5000000,
    totalAccountBalance: 5000000,
    monthIncome: 3000000,
    monthExpense: 1200000,
    monthNet: 1800000,
    budget: {
      id: 'b1',
      yearMonth: '2026-12',
      categoryId: null,
      amount: 1000000,
      spent: 400000,
      remaining: 600000,
      usageRate: 40,
    },
    savingsTotalTarget: 1000000,
    savingsTotalCurrent: 5000000,
    savingsRate: 100,
    recentTransactions: [],
    accountBalances: [],
    assetTrend: [],
    categorySummary: [],
    bankSummary: { totalSupported: 3, connectedCount: 0, issueCount: 0, lastSyncedAt: null, isMockMode: false },
  };

  it('restores monthly budget usage rate and keeps individual goals synced to totalNetWorth', async () => {
    vi.spyOn(services.dashboard, 'getDashboard').mockResolvedValue({
      ...baseDashboard,
      totalNetWorth: 190000,
      totalAccountBalance: 190000,
      savingsTotalCurrent: 190000,
    });
    vi.spyOn(services.categories, 'list').mockResolvedValue([]);
    vi.spyOn(services.savings, 'list').mockResolvedValue([
      { id: 'g1', name: '장기 저축', targetAmount: 1000000, currentAmount: 0, targetDate: null, isCompleted: false },
      { id: 'g2', name: '비상금', targetAmount: 100000, currentAmount: 50000, targetDate: null, isCompleted: false },
      { id: 'g3', name: '목표0원', targetAmount: 0, currentAmount: 0, targetDate: null, isCompleted: false },
    ]);

    render(
      <MemoryRouter>
        <AppProvider>
          <DashboardPage />
        </AppProvider>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('월간 예산 사용률')).toBeInTheDocument();
    });
    expect(screen.getByText('40%')).toBeInTheDocument();
    expect(screen.getByText(/남음 ₩600,000/)).toBeInTheDocument();
    expect(screen.getByText('장기 저축')).toBeInTheDocument();
    expect(screen.getByText('19%')).toBeInTheDocument(); // 190,000 / 1,000,000 even when DB currentAmount is 0
    expect(screen.getByText('비상금')).toBeInTheDocument();
    expect(screen.getByText('100%')).toBeInTheDocument(); // 190,000 / 100,000 capped at 100%
    expect(screen.getByText('목표0원')).toBeInTheDocument();
    expect(screen.getByText('0%')).toBeInTheDocument(); // targetAmount <= 0 safe guard
    expect(screen.getAllByText(/₩190,000/).length).toBeGreaterThanOrEqual(3);
    expect(screen.queryByText('월간 예상 사용률')).not.toBeInTheDocument();
    expect(screen.queryByText('저축 목표 진행률')).not.toBeInTheDocument();
  });

  it('matches SavingsPage 19% calculation for 190,000 active net worth and 1,000,000 target', async () => {
    vi.spyOn(services.savings, 'list').mockResolvedValue([
      { id: 'g1', name: '장기 저축', targetAmount: 1000000, currentAmount: 0, targetDate: null, isCompleted: false },
    ]);
    vi.spyOn(services.accounts, 'list').mockResolvedValue([
      { id: 'a1', name: '카카오', accountType: '입출금 통장', initialBalance: 190000, balance: 190000, isActive: true, isHidden: false, bankConnectionId: null, bankName: null, maskedAccountNumber: null, lastSyncedAt: null, createdAt: '2026-12-31T00:00:00Z' },
      { id: 'a2', name: '비활성', accountType: '예금', initialBalance: 500000, balance: 500000, isActive: false, isHidden: false, bankConnectionId: null, bankName: null, maskedAccountNumber: null, lastSyncedAt: null, createdAt: '2026-12-31T00:00:00Z' },
    ]);

    render(
      <MemoryRouter>
        <AppProvider>
          <SavingsPage />
        </AppProvider>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('장기 저축')).toBeInTheDocument();
    });
    expect(screen.getAllByText('19%').length).toBeGreaterThanOrEqual(2);
    expect(screen.getAllByText(/₩190,000/).length).toBeGreaterThanOrEqual(2);
    expect(screen.getByText(/저장된 수동 적립액: ₩0/)).toBeInTheDocument();
  });

  it('shows unset budget state when budget is null and empty state when no goals exist', async () => {
    vi.spyOn(services.dashboard, 'getDashboard').mockResolvedValue({
      ...baseDashboard,
      budget: null,
    });
    vi.spyOn(services.categories, 'list').mockResolvedValue([]);
    vi.spyOn(services.savings, 'list').mockResolvedValue([]);

    render(
      <MemoryRouter>
        <AppProvider>
          <DashboardPage />
        </AppProvider>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('이번 달 예산이 설정되지 않았습니다.')).toBeInTheDocument();
    });
    expect(screen.getByText('미설정')).toBeInTheDocument();
    expect(screen.getByText('등록된 저축 목표가 없습니다.')).toBeInTheDocument();
  });

  it('hides hidden and inactive accounts in account balances card while keeping totals unchanged', async () => {
    vi.spyOn(services.dashboard, 'getDashboard').mockResolvedValue({
      ...baseDashboard,
      totalNetWorth: 300000,
      totalAccountBalance: 300000,
      accountBalances: [
        { id: 'a1', name: '활성 기본통장', accountType: '입출금 통장', initialBalance: 200000, balance: 200000, isActive: true, isHidden: false, bankConnectionId: null, bankName: '카카오뱅크', maskedAccountNumber: null, lastSyncedAt: null, createdAt: '2026-12-31T00:00:00Z' },
        { id: 'a2', name: '숨김 통장', accountType: '입출금 통장', initialBalance: 100000, balance: 100000, isActive: true, isHidden: true, bankConnectionId: null, bankName: '우리은행', maskedAccountNumber: null, lastSyncedAt: null, createdAt: '2026-12-31T00:00:00Z' },
        { id: 'a3', name: '비활성 통장', accountType: '저축·예금', initialBalance: 900000, balance: 900000, isActive: false, isHidden: false, bankConnectionId: null, bankName: 'IBK기업은행', maskedAccountNumber: null, lastSyncedAt: null, createdAt: '2026-12-31T00:00:00Z' },
        { id: 'a4', name: '숨김+비활성 통장', accountType: '현금', initialBalance: 50000, balance: 50000, isActive: false, isHidden: true, bankConnectionId: null, bankName: null, maskedAccountNumber: null, lastSyncedAt: null, createdAt: '2026-12-31T00:00:00Z' },
      ],
    });
    vi.spyOn(services.categories, 'list').mockResolvedValue([]);
    vi.spyOn(services.savings, 'list').mockResolvedValue([]);

    render(
      <MemoryRouter>
        <AppProvider>
          <DashboardPage />
        </AppProvider>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('계좌 잔액 & 금융기관 상태')).toBeInTheDocument();
    });
    expect(screen.getByText('활성 기본통장')).toBeInTheDocument();
    expect(screen.queryByText('숨김 통장')).not.toBeInTheDocument();
    expect(screen.queryByText('비활성 통장')).not.toBeInTheDocument();
    expect(screen.queryByText('숨김+비활성 통장')).not.toBeInTheDocument();
    expect(screen.getByText('₩300,000')).toBeInTheDocument();
    expect(screen.getByText(/전체 계좌 잔액 ₩300,000/)).toBeInTheDocument();
  });
});
