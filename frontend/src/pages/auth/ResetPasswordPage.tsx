import React, { useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { AuthLayout } from '../../components/layout/AuthLayout';
import { Button } from '../../components/ui';
import { services } from '../../services';

export const ResetPasswordPage: React.FC = () => {
  const [params] = useSearchParams();
  const token = params.get('token') || '';
  const [newPassword, setNewPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [error, setError] = useState('');
  const [done, setDone] = useState('');
  const [loading, setLoading] = useState(false);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    if (newPassword.length < 8) {
      setError('새 비밀번호는 8자 이상이어야 합니다.');
      return;
    }
    if (newPassword !== confirm) {
      setError('비밀번호 확인이 일치하지 않습니다.');
      return;
    }
    setLoading(true);
    try {
      const res = await services.auth.resetPassword(token, newPassword);
      setDone(res.message);
    } catch (err) {
      setError(err instanceof Error ? err.message : '비밀번호 변경에 실패했습니다.');
    } finally {
      setLoading(false);
    }
  };

  return (
    <AuthLayout
      title="비밀번호 재설정"
      subtitle="새로운 비밀번호를 설정하면 기존 로그인 세션은 모두 만료됩니다."
    >
      {done ? (
        <div className="stack-md">
          <div className="banner banner-success">{done}</div>
          <Link to="/login" className="btn btn-primary btn-full">
            새 비밀번호로 로그인
          </Link>
        </div>
      ) : (
        <form className="stack-md" onSubmit={handleSubmit} noValidate>
          {error && <div className="banner banner-danger" role="alert">{error}</div>}
          <div className="field">
            <label className="field-label" htmlFor="reset-pw">새 비밀번호</label>
            <input
              id="reset-pw"
              type="password"
              className="input"
              placeholder="8자 이상 입력"
              value={newPassword}
              onChange={(e) => setNewPassword(e.target.value)}
            />
          </div>
          <div className="field">
            <label className="field-label" htmlFor="reset-pw2">새 비밀번호 확인</label>
            <input
              id="reset-pw2"
              type="password"
              className="input"
              placeholder="비밀번호 재입력"
              value={confirm}
              onChange={(e) => setConfirm(e.target.value)}
            />
          </div>
          <Button type="submit" variant="primary" fullWidth loading={loading}>
            비밀번호 변경
          </Button>
          <Link to="/login" className="btn btn-ghost btn-full">
            로그인으로 돌아가기
          </Link>
        </form>
      )}
    </AuthLayout>
  );
};
