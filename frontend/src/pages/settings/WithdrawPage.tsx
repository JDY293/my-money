import React, { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Button, Card, PageHeader } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import { SettingsLayout } from './SettingsNav';

export const WithdrawPage: React.FC = () => {
  const navigate = useNavigate();
  const { setUser, showToast } = useApp();
  const [understood, setUnderstood] = useState(false);
  const [password, setPassword] = useState('');
  const [confirmText, setConfirmText] = useState('');
  const [error, setError] = useState('');
  const [submitting, setSubmitting] = useState(false);

  const canSubmit = understood && password.length > 0 && confirmText.trim() === '탈퇴합니다';

  const handleWithdraw = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSubmit) return;
    setError('');
    setSubmitting(true);
    try {
      await services.auth.withdrawAccount(password);
      setUser(null);
      showToast(
        services.isMockMode
          ? '[Mock] 회원 탈퇴 절차 테스트가 완료되었습니다.'
          : '회원 탈퇴가 완료되었습니다.',
        'default'
      );
      navigate('/login', { replace: true });
    } catch (err) {
      setError(err instanceof Error ? err.message : '탈퇴 처리에 실패했습니다.');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="stack-md">
      <PageHeader title="회원 탈퇴" description="계정 삭제 전 반드시 안내 사항을 확인해 주세요." />
      <SettingsLayout>
        <Card className="stack-md">
          <div className="banner banner-danger">
            탈퇴 시 계좌, 거래내역, 예산, 저축 목표, 반복 거래 규칙 및 금융기관 연동 정보가 파기되며 복구할 수 없습니다.
          </div>
          <div style={{ fontSize: 13 }}>
            탈퇴 전 필요한 자료가 있다면{' '}
            <Link to="/settings/data" className="text-primary-color font-semibold">
              데이터 관리
            </Link>
            에서 CSV 또는 JSON으로 백업하세요.
          </div>
          <form className="stack-md" onSubmit={handleWithdraw}>
            {error && <div className="banner banner-danger" role="alert">{error}</div>}
            <label className="checkbox-row">
              <input type="checkbox" checked={understood} onChange={(e) => setUnderstood(e.target.checked)} />
              <span>모든 데이터가 파기되며 복구할 수 없음을 이해했습니다.</span>
            </label>
            <div className="field">
              <label className="field-label" htmlFor="wd-pw">비밀번호 확인</label>
              <input id="wd-pw" type="password" className="input" value={password} onChange={(e) => setPassword(e.target.value)} />
            </div>
            <div className="field">
              <label className="field-label" htmlFor="wd-text">확인 문구 입력 ("탈퇴합니다")</label>
              <input
                id="wd-text"
                className="input"
                placeholder="탈퇴합니다"
                value={confirmText}
                onChange={(e) => setConfirmText(e.target.value)}
              />
            </div>
            <Button type="submit" variant="danger" disabled={!canSubmit} loading={submitting} fullWidth>
              회원 탈퇴 진행
            </Button>
          </form>
        </Card>
      </SettingsLayout>
    </div>
  );
};
