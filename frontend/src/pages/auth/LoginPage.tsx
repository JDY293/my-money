import React, { useState } from 'react';
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router-dom';
import { Eye, EyeOff } from 'lucide-react';
import { AuthLayout } from '../../components/layout/AuthLayout';
import { Button } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import { ApiError } from '../../services/api/httpClient';
import { isValidEmail } from '../../utils/format';

export const LoginPage: React.FC = () => {
  const { user: currentUser, authLoading, setUser, showToast } = useApp();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const nextParam = params.get('next');
  const safeNext =
    nextParam && nextParam.startsWith('/') && !nextParam.startsWith('//')
      ? nextParam
      : '/dashboard';
  const [email, setEmail] = useState(services.isMockMode ? 'demo@mymoney.local' : '');
  const [password, setPassword] = useState(services.isMockMode ? 'password123' : '');
  const [showPw, setShowPw] = useState(false);
  const [rememberMe, setRememberMe] = useState(true);
  const [error, setError] = useState('');
  const [unverifiedEmail, setUnverifiedEmail] = useState('');
  const [loading, setLoading] = useState(false);

  if (!authLoading && currentUser) {
    return <Navigate to={safeNext} replace />;
  }

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    setUnverifiedEmail('');
    if (!isValidEmail(email)) {
      setError('올바른 이메일 형식을 입력해 주세요.');
      return;
    }
    if (!password) {
      setError('비밀번호를 입력해 주세요.');
      return;
    }
    setLoading(true);
    try {
      const user = await services.auth.login(email, password);
      setUser(user);
      showToast(
        services.isMockMode ? '로그인되었습니다. (개발 Mock 세션)' : '로그인되었습니다.',
        'success'
      );
      navigate(safeNext, { replace: true });
    } catch (err) {
      if (err instanceof ApiError && err.code === 'EMAIL_NOT_VERIFIED') {
        setUnverifiedEmail(email.trim());
      }
      setError(err instanceof Error ? err.message : '로그인에 실패했습니다.');
    } finally {
      setLoading(false);
    }
  };

  return (
    <AuthLayout
      title="로그인"
      subtitle={
        services.isMockMode
          ? '개발 환경 Mock 인증입니다. 실제 서버 인증은 아직 연결되지 않았습니다.'
          : 'MY-MONEY 계정으로 로그인하세요.'
      }
    >
      <form className="stack-md" onSubmit={handleSubmit} noValidate>
        {error && (
          <div className="banner banner-danger" role="alert">
            <div>{error}</div>
            {unverifiedEmail && (
              <div style={{ marginTop: 6 }}>
                <Link
                  to={`/verify-email?email=${encodeURIComponent(unverifiedEmail)}`}
                  className="font-semibold"
                  style={{ color: 'inherit', textDecoration: 'underline' }}
                >
                  인증 메일 재발송 화면으로 이동
                </Link>
              </div>
            )}
          </div>
        )}
        <div className="field">
          <label className="field-label" htmlFor="login-email">이메일</label>
          <input
            id="login-email"
            type="email"
            className="input"
            placeholder="name@example.com"
            autoComplete="email"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            required
          />
        </div>
        <div className="field">
          <label className="field-label" htmlFor="login-password">비밀번호</label>
          <div style={{ position: 'relative' }}>
            <input
              id="login-password"
              type={showPw ? 'text' : 'password'}
              className="input"
              placeholder="비밀번호 입력"
              autoComplete="current-password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              style={{ paddingRight: 44 }}
              required
            />
            <button
              type="button"
              className="icon-btn"
              aria-label={showPw ? '비밀번호 숨기기' : '비밀번호 보기'}
              onClick={() => setShowPw((v) => !v)}
              style={{ position: 'absolute', right: 4, top: '50%', transform: 'translateY(-50%)' }}
            >
              {showPw ? <EyeOff size={18} /> : <Eye size={18} />}
            </button>
          </div>
        </div>
        <div className="row-between">
          <label className="checkbox-row">
            <input type="checkbox" checked={rememberMe} onChange={(e) => setRememberMe(e.target.checked)} />
            <span>로그인 유지</span>
          </label>
          <Link to="/forgot-password" className="btn-link font-semibold">
            비밀번호 찾기
          </Link>
        </div>
        <Button type="submit" variant="primary" fullWidth loading={loading}>
          로그인
        </Button>
        <p className="text-center text-muted" style={{ margin: 0, fontSize: 13, textAlign: 'center' }}>
          계정이 없으신가요?{' '}
          <Link to="/signup" className="text-primary-color font-semibold">
            회원가입
          </Link>
        </p>
      </form>
    </AuthLayout>
  );
};
