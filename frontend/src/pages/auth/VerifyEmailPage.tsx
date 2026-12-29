import React, { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { AlertTriangle, CheckCircle2, Clock, Mail, XCircle } from 'lucide-react';
import { AuthLayout } from '../../components/layout/AuthLayout';
import { Button } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import { isValidEmail } from '../../utils/format';

type VerifyViewState =
  | 'waiting'
  | 'loading'
  | 'verified'
  | 'already_verified'
  | 'expired'
  | 'used'
  | 'invalid';

export const VerifyEmailPage: React.FC = () => {
  const [params] = useSearchParams();
  const { showToast } = useApp();
  const initialEmail = params.get('email') || '';
  const initialStatus = params.get('status') || '';
  const [token] = useState<string | null>(() => params.get('token'));

  const [targetEmail, setTargetEmail] = useState(initialEmail);
  const [state, setState] = useState<VerifyViewState>(token ? 'loading' : 'waiting');
  const [message, setMessage] = useState('');
  const [resendMessage, setResendMessage] = useState('');
  const [resendError, setResendError] = useState('');
  const [resending, setResending] = useState(false);
  const [cooldown, setCooldown] = useState(initialStatus === 'SENT' ? 60 : 0);

  // Security hardening: apply no-referrer while viewing verification page
  useEffect(() => {
    const existing = document.querySelector('meta[name="referrer"]') as HTMLMetaElement | null;
    const prevContent = existing?.getAttribute('content') ?? null;
    const meta = existing ?? document.createElement('meta');
    meta.name = 'referrer';
    meta.content = 'no-referrer';
    if (!existing) {
      document.head.appendChild(meta);
    }
    return () => {
      if (existing) {
        if (prevContent !== null) existing.setAttribute('content', prevContent);
        else existing.removeAttribute('content');
      } else {
        meta.remove();
      }
    };
  }, []);

  // Security hardening: strip token query parameter from browser URL immediately after reading
  useEffect(() => {
    if (!token) return;
    try {
      const nextUrl = new URL(window.location.href);
      if (nextUrl.searchParams.has('token')) {
        nextUrl.searchParams.delete('token');
        window.history.replaceState(null, '', nextUrl.pathname + nextUrl.search + nextUrl.hash);
      }
    } catch {
      // Ignore URL manipulation errors in restricted environments
    }
  }, [token]);

  useEffect(() => {
    if (!token) return;
    let active = true;
    setState('loading');
    services.auth.verifyEmail(token).then((res) => {
      if (!active) return;
      setMessage(res.message);
      if (res.status === 'VERIFIED') {
        setState('verified');
      } else if (res.status === 'ALREADY_VERIFIED') {
        setState('already_verified');
      } else if (res.status === 'TOKEN_EXPIRED') {
        setState('expired');
      } else if (res.status === 'TOKEN_USED') {
        setState('used');
      } else {
        setState('invalid');
      }
    });
    return () => {
      active = false;
    };
  }, [token]);

  useEffect(() => {
    if (cooldown <= 0) return;
    const t = window.setTimeout(() => setCooldown((c) => Math.max(0, c - 1)), 1000);
    return () => window.clearTimeout(t);
  }, [cooldown]);

  const handleResend = async () => {
    setResendError('');
    setResendMessage('');
    const normalized = targetEmail.trim();
    if (!isValidEmail(normalized)) {
      setResendError('인증 메일을 받을 올바른 이메일 주소를 입력해 주세요.');
      return;
    }
    setResending(true);
    try {
      const res = await services.auth.resendVerification(normalized);
      if (res.status === 'ALREADY_VERIFIED') {
        setState('already_verified');
        setMessage(res.message);
        return;
      }
      setResendMessage(res.message);
      if (res.retryAfterSeconds > 0) {
        setCooldown(Math.ceil(res.retryAfterSeconds));
      }
      showToast(res.message, res.emailSent ? 'success' : 'default');
    } catch (err) {
      const msg = err instanceof Error ? err.message : '인증 메일 재발송에 실패했습니다.';
      setResendError(msg);
      const match = msg.match(/(\d+)초/);
      if (match) {
        setCooldown(Number(match[1]));
      }
    } finally {
      setResending(false);
    }
  };

  const renderResendBox = () => (
    <div className="stack-sm" style={{ width: '100%', textAlign: 'left' }}>
      {!initialEmail && (
        <div className="field">
          <label className="field-label" htmlFor="resend-email">이메일</label>
          <input
            id="resend-email"
            type="email"
            className="input"
            placeholder="name@example.com"
            value={targetEmail}
            onChange={(e) => setTargetEmail(e.target.value)}
          />
        </div>
      )}
      {resendError && (
        <div className="banner banner-danger" role="alert">
          {resendError}
        </div>
      )}
      {resendMessage && (
        <div className="banner banner-info" role="status">
          {resendMessage}
        </div>
      )}
      <Button
        variant="secondary"
        fullWidth
        loading={resending}
        disabled={cooldown > 0}
        onClick={handleResend}
      >
        {cooldown > 0 ? `재발송 대기 (${cooldown}초)` : '인증 메일 재발송'}
      </Button>
    </div>
  );

  return (
    <AuthLayout
      title="이메일 인증"
      subtitle="계정 보안을 위해 이메일 소유권을 확인합니다."
    >
      <div className="stack-md" style={{ textAlign: 'center', alignItems: 'center' }}>
        {state === 'loading' && (
          <p className="text-muted">인증 링크를 확인하는 중입니다...</p>
        )}

        {state === 'waiting' && (
          <>
            <Mail size={40} color="var(--color-primary)" aria-hidden="true" />
            <p style={{ margin: 0, fontSize: 14 }}>
              {targetEmail ? <strong>{targetEmail}</strong> : '가입하신 이메일'}
              로 인증 안내를 확인해 주세요.
            </p>
            <div className="banner banner-info" style={{ textAlign: 'left', width: '100%' }}>
              {initialStatus === 'SENT'
                ? '인증 메일이 발송되었습니다. 받은 편지함(또는 스팸함)의 링크를 24시간 내에 클릭해 주세요.'
                : initialStatus === 'EMAIL_SEND_FAILED'
                  ? '인증 메일 발송에 일시적으로 실패했습니다. 잠시 후 아래 버튼으로 재발송해 주세요.'
                  : services.isMockMode
                    ? '개발 환경 Mock 모드에서는 실제 이메일이 발송되지 않습니다.'
                    : '이메일 발송 서버(SMTP) 설정 완료 후 인증 메일을 수신할 수 있습니다.'}
            </div>
            {renderResendBox()}
          </>
        )}

        {state === 'verified' && (
          <>
            <CheckCircle2 size={40} color="var(--income)" aria-hidden="true" />
            <p className="font-semibold" style={{ margin: 0 }}>
              {message || '이메일 인증이 완료되었습니다.'}
            </p>
            <p className="text-muted" style={{ margin: 0, fontSize: 13 }}>
              이제 MY-MONEY 계정으로 로그인할 수 있습니다.
            </p>
          </>
        )}

        {state === 'already_verified' && (
          <>
            <CheckCircle2 size={40} color="var(--income)" aria-hidden="true" />
            <p className="font-semibold" style={{ margin: 0 }}>
              {message || '이미 인증된 이메일입니다.'}
            </p>
            <p className="text-muted" style={{ margin: 0, fontSize: 13 }}>
              추가 인증 없이 바로 로그인할 수 있습니다.
            </p>
          </>
        )}

        {state === 'expired' && (
          <>
            <Clock size={40} color="var(--warning)" aria-hidden="true" />
            <p className="font-semibold" style={{ margin: 0 }}>
              인증 링크가 만료되었습니다.
            </p>
            <p className="text-muted" style={{ margin: 0, fontSize: 13 }}>
              {message || '인증 링크 유효기간(24시간)이 지났습니다. 새 인증 메일을 요청해 주세요.'}
            </p>
            {renderResendBox()}
          </>
        )}

        {state === 'used' && (
          <>
            <AlertTriangle size={40} color="var(--warning)" aria-hidden="true" />
            <p className="font-semibold" style={{ margin: 0 }}>
              이미 사용된 인증 링크입니다.
            </p>
            <p className="text-muted" style={{ margin: 0, fontSize: 13 }}>
              {message || '이미 인증을 마쳤다면 로그인하시고, 필요하다면 새 인증 메일을 요청해 주세요.'}
            </p>
            {renderResendBox()}
          </>
        )}

        {state === 'invalid' && (
          <>
            <XCircle size={40} color="var(--expense)" aria-hidden="true" />
            <p className="font-semibold" style={{ margin: 0 }}>
              잘못된 인증 링크입니다.
            </p>
            <p className="text-muted" style={{ margin: 0, fontSize: 13 }}>
              {message || '링크가 올바르지 않거나 손상되었습니다. 새 인증 메일을 요청해 주세요.'}
            </p>
            {renderResendBox()}
          </>
        )}

        <Link to="/login" className="btn btn-primary btn-full">
          로그인하러 가기
        </Link>
      </div>
    </AuthLayout>
  );
};
