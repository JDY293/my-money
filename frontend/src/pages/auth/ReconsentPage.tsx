import React, { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { AuthLayout } from '../../components/layout/AuthLayout';
import { Button } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';

export const ReconsentPage: React.FC = () => {
  const navigate = useNavigate();
  const { logout, refreshConsents, showToast } = useApp();
  const [agreeTos, setAgreeTos] = useState(false);
  const [agreePrivacy, setAgreePrivacy] = useState(false);
  const [error, setError] = useState('');
  const [submitting, setSubmitting] = useState(false);

  const canSubmit = agreeTos && agreePrivacy;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSubmit) {
      setError('필수 이용약관과 개인정보 처리방침을 모두 확인·동의해 주세요.');
      return;
    }
    setError('');
    setSubmitting(true);
    try {
      await services.auth.submitConsents('RECONSENT', [
        { consentCode: 'TERMS_OF_SERVICE', policyVersion: '1.0', action: 'AGREED' },
        { consentCode: 'PRIVACY_POLICY_ACKNOWLEDGEMENT', policyVersion: '1.0', action: 'AGREED' },
      ]);
      await refreshConsents();
      showToast('약관 및 개인정보 처리방침 동의가 완료되었습니다.', 'success');
      navigate('/dashboard', { replace: true });
    } catch (err) {
      setError(err instanceof Error ? err.message : '동의 저장 중 오류가 발생했습니다.');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <AuthLayout
      title="약관 재동의 안내"
      subtitle="MY-MONEY v1.0 서비스 이용약관 및 개인정보 처리방침이 시행되었습니다."
    >
      <form className="stack-md" onSubmit={handleSubmit}>
        <div className="banner banner-info" style={{ fontSize: 13 }}>
          기존 계정과 거래·계좌·카테고리 데이터는 그대로 보존됩니다. 아래 필수 항목 확인 후 계속 이용하실 수 있습니다.
        </div>

        {error && (
          <div className="banner banner-danger" role="alert">
            {error}
          </div>
        )}

        <div className="stack-sm">
          <label className="checkbox-row">
            <input type="checkbox" checked={agreeTos} onChange={(e) => setAgreeTos(e.target.checked)} />
            <span>
              [필수]{' '}
              <Link to="/terms" className="text-primary-color font-semibold" style={{ textDecoration: 'underline' }}>
                서비스 이용약관 (v1.0)
              </Link>
              {' '}동의
            </span>
          </label>
          <label className="checkbox-row">
            <input type="checkbox" checked={agreePrivacy} onChange={(e) => setAgreePrivacy(e.target.checked)} />
            <span>
              [필수]{' '}
              <Link to="/privacy" className="text-primary-color font-semibold" style={{ textDecoration: 'underline' }}>
                개인정보 처리방침 (v1.0)
              </Link>
              {' '}확인 및 동의
            </span>
          </label>
        </div>

        <Button type="submit" variant="primary" fullWidth loading={submitting} disabled={!canSubmit}>
          동의하고 계속 이용하기
        </Button>

        <Button type="button" variant="secondary" fullWidth onClick={logout}>
          로그아웃
        </Button>
      </form>
    </AuthLayout>
  );
};
