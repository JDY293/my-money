import { describe, expect, it, beforeEach, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { AppProvider } from '../context/AppContext';
import { LoginPage } from '../pages/auth/LoginPage';
import { SignupPage } from '../pages/auth/SignupPage';
import { DashboardPage } from '../pages/ledger/DashboardPage';
import { TransactionsPage } from '../pages/ledger/TransactionsPage';
import { BudgetsPage } from '../pages/ledger/BudgetsPage';
import { BanksPage } from '../pages/banks/BanksPage';
import { services } from '../services';
import { createInitialMockDatabase, mockDb } from '../services/mock/store';

function resetMock() {
  Object.assign(mockDb, createInitialMockDatabase());
}

function renderWithApp(ui: React.ReactElement, initialEntry = '/') {
  return render(
    <MemoryRouter initialEntries={[initialEntry]}>
      <AppProvider>{ui}</AppProvider>
    </MemoryRouter>
  );
}

describe('MY-MONEY Phase 1 Frontend', () => {
  beforeEach(() => {
    resetMock();
  });

  it('validates login email format', async () => {
    vi.spyOn(services.auth, 'getCurrentUser').mockResolvedValueOnce(null);
    const user = userEvent.setup();
    renderWithApp(<LoginPage />, '/login');
    const emailInput = screen.getByLabelText('이메일');
    await user.clear(emailInput);
    await user.type(emailInput, 'not-an-email');
    await user.click(screen.getByRole('button', { name: '로그인' }));
    expect(await screen.findByText('올바른 이메일 형식을 입력해 주세요.')).toBeInTheDocument();
  });

  it('validates signup password confirmation and required terms', async () => {
    const user = userEvent.setup();
    renderWithApp(<SignupPage />, '/signup');
    await user.type(screen.getByLabelText('이름 (닉네임)'), '테스트');
    await user.type(screen.getByLabelText('이메일'), 'test@example.com');
    await user.type(screen.getByLabelText('비밀번호'), '12345678');
    await user.type(screen.getByLabelText('비밀번호 확인'), '87654321');
    await user.click(screen.getByRole('button', { name: '가입하기' }));
    expect(await screen.findByText('비밀번호가 일치하지 않습니다.')).toBeInTheDocument();
    expect(screen.getByText('필수 약관에 모두 동의해 주세요.')).toBeInTheDocument();
  });

  it('renders dashboard with net worth and mock disclaimer', async () => {
    renderWithApp(<DashboardPage />, '/dashboard');
    expect(await screen.findByText(/개발 환경 Mock 데이터/)).toBeInTheDocument();
    expect(screen.getByText(/총 순자산/)).toBeInTheDocument();
    expect(screen.getByText('월간 예산 사용률')).toBeInTheDocument();
    expect(screen.getByText('저축 목표 진행률')).toBeInTheDocument();
  });

  it('preserves sourceType and importHash when updating an imported transaction', async () => {
    const original = await services.transactions.getById('tx_4');
    expect(original?.sourceType).toBe('EXCEL_IMPORT');
    expect(original?.importHash).toBe('sha256_mock_sample_004');
    const updated = await services.transactions.update('tx_4', { title: '마트 장보기 수정됨', amount: 55000 });
    expect(updated.title).toBe('마트 장보기 수정됨');
    expect(updated.sourceType).toBe('EXCEL_IMPORT');
    expect(updated.importHash).toBe('sha256_mock_sample_004');
  });

  it('filters transactions on TransactionsPage', async () => {
    const user = userEvent.setup();
    renderWithApp(<TransactionsPage />, '/transactions');
    expect((await screen.findAllByText('아메리카노')).length).toBeGreaterThan(0);
    await user.type(screen.getByLabelText('거래 내용 및 메모 검색'), '정기권');
    await waitFor(() => {
      expect(screen.queryByText('아메리카노')).not.toBeInTheDocument();
    });
    expect(screen.getAllByText('대중교통 정기권').length).toBeGreaterThan(0);
  });

  it('saves monthly budget in BudgetsPage', async () => {
    const user = userEvent.setup();
    renderWithApp(<BudgetsPage />, '/budgets');
    const input = await screen.findByLabelText('월간 예산 금액 (원)');
    await user.clear(input);
    await user.type(input, '2000000');
    await user.click(screen.getByRole('button', { name: '예산 저장하기' }));
    expect(await screen.findByText('₩2,000,000')).toBeInTheDocument();
  });

  it('displays all 8 required banks with honest mock/preparing notice', async () => {
    renderWithApp(
      <Routes>
        <Route path="/banks" element={<BanksPage />} />
      </Routes>,
      '/banks'
    );
    const banks = ['카카오뱅크', '토스뱅크', '우리은행', 'IBK기업은행', '하나은행', 'NH농협은행', '신한은행', 'KB국민은행'];
    for (const name of banks) {
      expect(await screen.findByText(name)).toBeInTheDocument();
    }
    expect(screen.getAllByText(/우선 검증 대상/).length).toBeGreaterThan(0);
    expect(screen.getByText(/기존 KFTC Open Banking/)).toBeInTheDocument();
  });

  it('redirects removed legacy bank sync routes cleanly via fallback', async () => {
    const appModule = await import('../App');
    render(
      <MemoryRouter initialEntries={['/banks/sync']}>
        <AppProvider>
          <Routes>
            <Route path="/dashboard" element={<div>DASHBOARD_HOME</div>} />
            <Route path="/login" element={<div>LOGIN_HOME</div>} />
            <Route path="*" element={<appModule.AuthRedirect />} />
          </Routes>
        </AppProvider>
      </MemoryRouter>
    );
    await waitFor(() => {
      expect(
        screen.queryByText('DASHBOARD_HOME') || screen.queryByText('LOGIN_HOME')
      ).toBeInTheDocument();
    });
  });

  it('exports UTF-8 BOM CSV cleanly', async () => {
    const csv = await services.transactions.exportCsv();
    expect(csv.startsWith('\uFEFF')).toBe(true);
    expect(csv).toContain('"날짜","유형","카테고리"');
  });
});
