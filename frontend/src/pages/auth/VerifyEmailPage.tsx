import React, { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { AlertTriangle, CheckCircle2, Mail } from 'lucide-react';
import { AuthLayout } from '../../components/layout/AuthLayout';
import { Button } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';

export const VerifyEmailPage: React.FC = () => {
  const [params] = useSearchParams();
  const { showToast } = useApp();
  const email = params.get('email') || '';
  const token = params.get('token');
  const [status, setStatus] = useState<'waiting' | 'loading' | 'verified' | 'failed'>(
    token ? 'loading' : 'waiting'
  );
  const [message, setMessage] = useState('');
  const [cooldown, setCooldown] = useState(0);

  useEffect(() => {
    if (!token) return;
    services.auth.verifyEmail(token).then((res) => {
      setStatus(res.verified ? 'verified' : 'failed');
      setMessage(res.message);
    });
  }, [token]);

  useEffect(() => {
    if (cooldown <= 0) return;
    const t = window.setTimeout(() => setCooldown((c) => c - 1), 1000);
    return () => window.clearTimeout(t);
  }, [cooldown]);

  const handleResend = () => {
    setCooldown(60);
    showToast(
      services.isMockMode
        ? '개발 Mock 모드: 실제 이메일은 발송되지 않습니다.'
        : '현재 이메일 자동 발송 기능은 제공되지 않습니다.',
      'default'
    );
  };

  return (
    <AuthLayout
      title="이메일 인증"
      subtitle="계정 보안을 위해 이메일 소유권을 확인합니다."
    >
      <div className="stack-md" style={{ textAlign: 'center', alignItems: 'center' }}>
        {status === 'loading' && <p className="text-muted">인증 토큰을 확인하는 중입니다...</p>}
        {status === 'waiting' && (
          <>
            <Mail size={40} color="var(--color-primary)" aria-hidden="true" />
            <p style={{ margin: 0, fontSize: 14 }}>
              {email ? <strong>{email}</strong> : '가입하신 이메일'}로 인증 안내가 표시됩니다.
            </p>
            <div className="banner banner-info" style={{ textAlign: 'left', width: '100%' }}>
              {services.isMockMode
                ? '개발 환경 Mock 모드에서는 실제 이메일이 발송되지 않습니다.'
                : '현재 이메일 자동 발송 기능은 제공되지 않습니다. 이메일 인증 기능이 준비되면 이용할 수 있습니다.'}
            </div>
            <Button variant="secondary" fullWidth disabled={cooldown > 0} onClick={handleResend}>
              {cooldown > 0 ? `재발송 대기 (${cooldown}초)` : '인증 메일 재발송'}
            </Button>
          </>
        )}
        {status === 'verified' && (
          <>
            <CheckCircle2 size={40} color="var(--income)" aria-hidden="true" />
            <p className="font-semibold" style={{ margin: 0 }}>{message}</p>
          </>
        )}
        {status === 'failed' && (
          <>
            <AlertTriangle size={40} color="var(--warning)" aria-hidden="true" />
            <p className="font-semibold" style={{ margin: 0 }}>{message}</p>
            <Button variant="secondary" fullWidth onClick={handleResend}>
              인증 메일 재발송
            </Button>
          </>
        )}
        <Link to="/login" className="btn btn-primary btn-full">
          로그인하러 가기
        </Link>
      </div>
    </AuthLayout>
  );
};
