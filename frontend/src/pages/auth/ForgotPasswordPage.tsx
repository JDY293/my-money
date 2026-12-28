import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import { AuthLayout } from '../../components/layout/AuthLayout';
import { Button } from '../../components/ui';
import { services } from '../../services';
import { isValidEmail } from '../../utils/format';

export const ForgotPasswordPage: React.FC = () => {
  const [email, setEmail] = useState('');
  const [error, setError] = useState('');
  const [doneMessage, setDoneMessage] = useState('');
  const [loading, setLoading] = useState(false);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    if (!isValidEmail(email)) {
      setError('올바른 이메일 형식을 입력해 주세요.');
      return;
    }
    setLoading(true);
    try {
      const res = await services.auth.requestPasswordReset(email);
      setDoneMessage(res.message);
    } catch (err) {
      setError(err instanceof Error ? err.message : '요청 처리 중 오류가 발생했습니다.');
    } finally {
      setLoading(false);
    }
  };

  return (
    <AuthLayout
      title="비밀번호 찾기"
      subtitle="가입한 이메일 주소를 입력하면 재설정 안내를 제공합니다."
    >
      {doneMessage ? (
        <div className="stack-md">
          <div className="banner banner-success">{doneMessage}</div>
          {services.isMockMode && (
            <Link to="/reset-password?token=mock-token" className="btn btn-secondary btn-full">
              재설정 화면 미리보기 (Mock)
            </Link>
          )}
          <Link to="/login" className="btn btn-outline btn-full">
            로그인으로 돌아가기
          </Link>
        </div>
      ) : (
        <form className="stack-md" onSubmit={handleSubmit} noValidate>
          {error && <div className="banner banner-danger" role="alert">{error}</div>}
          <div className="field">
            <label className="field-label" htmlFor="forgot-email">이메일</label>
            <input
              id="forgot-email"
              type="email"
              className="input"
              placeholder="name@example.com"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
            />
          </div>
          <Button type="submit" variant="primary" fullWidth loading={loading}>
            재설정 링크 요청
          </Button>
          <Link to="/login" className="btn btn-ghost btn-full">
            로그인으로 돌아가기
          </Link>
        </form>
      )}
    </AuthLayout>
  );
};
