import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppProvider } from '../context/AppContext';
import { ReconsentPage } from '../pages/auth/ReconsentPage';
import { SignupPage } from '../pages/auth/SignupPage';
import { VerifyEmailPage } from '../pages/auth/VerifyEmailPage';
import { PrivacyPolicyPage } from '../pages/legal/PrivacyPolicyPage';
import { TermsPage } from '../pages/legal/TermsPage';
import { PrivacyPage } from '../pages/settings/PrivacyPage';
import { services } from '../services';

function renderAt(path: string, element: React.ReactElement) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppProvider>
        <Routes>
          <Route path={path.split('?')[0]} element={element} />
          <Route path="/privacy" element={<PrivacyPolicyPage />} />
          <Route path="/terms" element={<TermsPage />} />
          <Route path="/dashboard" element={<div>DASHBOARD</div>} />
          <Route path="/reconsent" element={<ReconsentPage />} />
          <Route path="/login" element={<div>LOGIN</div>} />
        </Routes>
      </AppProvider>
    </MemoryRouter>
  );
}

describe('Legal pages, consent UI, and token hardening', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('renders /privacy directly without login and shows v1.0, contact email, and unconfirmed items', async () => {
    renderAt('/privacy', <PrivacyPolicyPage />);
    expect(screen.getByText('MY-MONEY 개인정보 처리방침')).toBeInTheDocument();
    expect(screen.getByText('v1.0')).toBeInTheDocument();
    expect(screen.getByText(/정동윤/)).toBeInTheDocument();
    expect(screen.getByText('iamjdy12@gmail.com')).toBeInTheDocument();
    expect(screen.getAllByText(/미확정/).length).toBeGreaterThan(0);
    expect(screen.getAllByText(/운영 스케줄러 비활성화/).length).toBeGreaterThan(0);
  });

  it('renders /terms directly without login and reflects non-API collection, liability, and dispute clauses', async () => {
    renderAt('/terms', <TermsPage />);
    expect(screen.getByText('MY-MONEY 서비스 이용약관')).toBeInTheDocument();
    expect(screen.getByText('v1.0')).toBeInTheDocument();
    expect(screen.getByText(/Open Banking API 기반 계좌 조회 서비스가 아닙니다/)).toBeInTheDocument();
    expect(screen.getByText(/공식 거래 원장을 대체하지 않습니다/)).toBeInTheDocument();
    expect(screen.getByText(/재동의 대기 중에도/)).toBeInTheDocument();
    expect(screen.getByText(/고의 또는 과실에 따른 법적 책임은 유지/)).toBeInTheDocument();
    expect(screen.getByText(/대한민국 법률을 적용/)).toBeInTheDocument();
    expect(screen.getByText(/관할 대한민국 법원/)).toBeInTheDocument();
    expect(screen.queryByText(/미확정/)).not.toBeInTheDocument();
  });

  it('removes optional marketing checkbox on SignupPage and links to /terms and /privacy', () => {
    renderAt('/signup', <SignupPage />);
    expect(screen.queryByText(/마케팅|혜택 알림/)).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: '서비스 이용약관 (v1.0)' })).toHaveAttribute('href', '/terms');
    expect(screen.getByRole('link', { name: '개인정보 처리방침 (v1.0)' })).toHaveAttribute('href', '/privacy');
  });

  it('renders ReconsentPage and submits required v1.0 consents', async () => {
    const spy = vi.spyOn(services.auth, 'submitConsents').mockResolvedValue({
      requiresReconsent: false,
      privacyContactEmail: '',
      privacyContactConfigured: false,
      current: [],
      history: [],
    });
    renderAt('/reconsent', <ReconsentPage />);
    const submitBtn = screen.getByRole('button', { name: '동의하고 계속 이용하기' });
    expect(submitBtn).toBeDisabled();

    const boxes = screen.getAllByRole('checkbox');
    fireEvent.click(boxes[0]);
    fireEvent.click(boxes[1]);
    expect(submitBtn).toBeEnabled();
    fireEvent.click(submitBtn);

    await waitFor(() => {
      expect(spy).toHaveBeenCalledWith('RECONSENT', [
        { consentCode: 'TERMS_OF_SERVICE', policyVersion: '1.0', action: 'AGREED' },
        { consentCode: 'PRIVACY_POLICY_ACKNOWLEDGEMENT', policyVersion: '1.0', action: 'AGREED' },
      ]);
    });
  });

  it('renders real consent history on /settings/privacy', async () => {
    vi.spyOn(services.auth, 'getUserConsents').mockResolvedValue({
      requiresReconsent: false,
      privacyContactEmail: '',
      privacyContactConfigured: false,
      current: [
        {
          code: 'TERMS_OF_SERVICE',
          title: '서비스 이용약관',
          version: '1.0',
          required: true,
          agreed: true,
          agreedAt: '2026-12-29T14:00:00Z',
          source: 'RECONSENT',
          summary: '이용 조건',
          path: '/terms',
        },
      ],
      history: [
        {
          id: 'evt-1',
          consentCode: 'TERMS_OF_SERVICE',
          policyVersion: '1.0',
          action: 'AGREED',
          source: 'RECONSENT',
          occurredAt: '2026-12-29T14:00:00Z',
        },
      ],
    });
    renderAt('/settings/privacy', <PrivacyPage />);
    await waitFor(() => {
      expect(screen.getByText('동의 이력 (Append-Only)')).toBeInTheDocument();
      expect(screen.getByText('동의 완료')).toBeInTheDocument();
    });
  });

  it('strips token from URL and sets no-referrer meta on VerifyEmailPage', async () => {
    window.history.replaceState(null, '', '/verify-email?token=secret-test-tok');
    const replaceSpy = vi.spyOn(window.history, 'replaceState');
    vi.spyOn(services.auth, 'verifyEmail').mockResolvedValue({
      verified: true,
      status: 'VERIFIED',
      message: '이메일 인증이 완료되었습니다.',
    });
    renderAt('/verify-email?token=secret-test-tok', <VerifyEmailPage />);
    await waitFor(() => {
      expect(screen.getByText('이메일 인증이 완료되었습니다.')).toBeInTheDocument();
    });
    const meta = document.querySelector('meta[name="referrer"]');
    expect(meta?.getAttribute('content')).toBe('no-referrer');
    expect(replaceSpy).toHaveBeenCalled();
    expect(window.location.search).not.toContain('token=');
  });
});
