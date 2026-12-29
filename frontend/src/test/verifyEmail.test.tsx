import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { describe, expect, it, vi, beforeEach } from 'vitest';
import { VerifyEmailPage } from '../pages/auth/VerifyEmailPage';
import { AppProvider } from '../context/AppContext';
import { services } from '../services';

function renderVerify(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppProvider>
        <Routes>
          <Route path="/verify-email" element={<VerifyEmailPage />} />
          <Route path="/login" element={<div>LOGIN_PAGE</div>} />
        </Routes>
      </AppProvider>
    </MemoryRouter>
  );
}

describe('VerifyEmailPage', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('shows waiting screen with target email and resend button', () => {
    renderVerify('/verify-email?email=test%40example.com&status=SENT');
    expect(screen.getByText('test@example.com')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /재발송 대기/ })).toBeDisabled();
  });

  it('shows verified screen when token is valid', async () => {
    vi.spyOn(services.auth, 'verifyEmail').mockResolvedValue({
      verified: true,
      status: 'VERIFIED',
      message: '이메일 인증이 완료되었습니다.',
    });
    renderVerify('/verify-email?token=valid-token');
    await waitFor(() => {
      expect(screen.getByText('이메일 인증이 완료되었습니다.')).toBeInTheDocument();
    });
    expect(screen.getByRole('link', { name: '로그인하러 가기' })).toHaveAttribute('href', '/login');
  });

  it('shows already verified message', async () => {
    vi.spyOn(services.auth, 'verifyEmail').mockResolvedValue({
      verified: true,
      status: 'ALREADY_VERIFIED',
      message: '이미 인증된 이메일입니다. 바로 로그인할 수 있습니다.',
    });
    renderVerify('/verify-email?token=already');
    await waitFor(() => {
      expect(screen.getByText('이미 인증된 이메일입니다. 바로 로그인할 수 있습니다.')).toBeInTheDocument();
    });
  });

  it('shows expired link message and resend button', async () => {
    vi.spyOn(services.auth, 'verifyEmail').mockResolvedValue({
      verified: false,
      status: 'TOKEN_EXPIRED',
      message: '만료된 토큰입니다.',
    });
    renderVerify('/verify-email?token=expired');
    await waitFor(() => {
      expect(screen.getByText('인증 링크가 만료되었습니다.')).toBeInTheDocument();
    });
    expect(screen.getByRole('button', { name: '인증 메일 재발송' })).toBeInTheDocument();
  });

  it('shows invalid link message', async () => {
    vi.spyOn(services.auth, 'verifyEmail').mockResolvedValue({
      verified: false,
      status: 'INVALID_TOKEN',
      message: '유효하지 않은 토큰입니다.',
    });
    renderVerify('/verify-email?token=bad');
    await waitFor(() => {
      expect(screen.getByText('잘못된 인증 링크입니다.')).toBeInTheDocument();
    });
  });
});
