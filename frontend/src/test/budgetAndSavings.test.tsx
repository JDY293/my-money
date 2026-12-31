import { describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { AppProvider } from '../context/AppContext';
import { SavingsPage } from '../pages/ledger/SavingsPage';
import { services } from '../services';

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
