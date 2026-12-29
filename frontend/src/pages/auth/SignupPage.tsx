import React, { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { AuthLayout } from '../../components/layout/AuthLayout';
import { Button } from '../../components/ui';
import { services } from '../../services';
import { isValidEmail } from '../../utils/format';

export const SignupPage: React.FC = () => {
  const navigate = useNavigate();
  const [displayName, setDisplayName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [passwordConfirm, setPasswordConfirm] = useState('');
  const [agreeTos, setAgreeTos] = useState(false);
  const [agreePrivacy, setAgreePrivacy] = useState(false);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [formError, setFormError] = useState('');
  const [loading, setLoading] = useState(false);

  const validate = () => {
    const next: Record<string, string> = {};
    if (displayName.trim().length < 2) next.displayName = '이름(닉네임)을 2자 이상 입력해 주세요.';
    if (!isValidEmail(email)) next.email = '올바른 이메일 형식을 입력해 주세요.';
    if (password.length < 8) next.password = '비밀번호는 8자 이상으로 입력해 주세요.';
    if (password !== passwordConfirm) next.passwordConfirm = '비밀번호가 일치하지 않습니다.';
    if (!agreeTos || !agreePrivacy) next.terms = '필수 약관에 모두 동의해 주세요.';
    setErrors(next);
    return Object.keys(next).length === 0;
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setFormError('');
    if (!validate()) return;
    setLoading(true);
    try {
      const res = await services.auth.signup({
        displayName,
        email,
        password,
        consents: [
          { consentCode: 'TERMS_OF_SERVICE', policyVersion: '1.0', action: 'AGREED' },
          { consentCode: 'PRIVACY_POLICY_ACKNOWLEDGEMENT', policyVersion: '1.0', action: 'AGREED' },
        ],
      });
      const qs = new URLSearchParams({ email: res.email });
      if (res.emailStatus) qs.set('status', res.emailStatus);
      navigate(`/verify-email?${qs.toString()}`);
    } catch (err) {
      setFormError(err instanceof Error ? err.message : '회원가입 처리 중 오류가 발생했습니다.');
    } finally {
      setLoading(false);
    }
  };

  return (
    <AuthLayout
      title="회원가입"
      subtitle="필수 정보를 입력하고 계정을 생성하세요."
    >
      <form className="stack-md" onSubmit={handleSubmit} noValidate>
        {formError && (
          <div className="banner banner-danger" role="alert">
            {formError}
          </div>
        )}
        <div className="field">
          <label className="field-label" htmlFor="signup-name">이름 (닉네임)</label>
          <input
            id="signup-name"
            className={`input ${errors.displayName ? 'input-error' : ''}`}
            placeholder="예: 홍길동"
            value={displayName}
            onChange={(e) => setDisplayName(e.target.value)}
          />
          {errors.displayName && <span className="field-error">{errors.displayName}</span>}
        </div>
        <div className="field">
          <label className="field-label" htmlFor="signup-email">이메일</label>
          <input
            id="signup-email"
            type="email"
            className={`input ${errors.email ? 'input-error' : ''}`}
            placeholder="name@example.com"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
          />
          {errors.email && <span className="field-error">{errors.email}</span>}
        </div>
        <div className="field">
          <label className="field-label" htmlFor="signup-pw">비밀번호</label>
          <input
            id="signup-pw"
            type="password"
            className={`input ${errors.password ? 'input-error' : ''}`}
            placeholder="8자 이상 입력"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
          />
          {errors.password ? (
            <span className="field-error">{errors.password}</span>
          ) : (
            <span className="field-hint">영문, 숫자 조합 8자 이상을 권장합니다.</span>
          )}
        </div>
        <div className="field">
          <label className="field-label" htmlFor="signup-pw2">비밀번호 확인</label>
          <input
            id="signup-pw2"
            type="password"
            className={`input ${errors.passwordConfirm ? 'input-error' : ''}`}
            placeholder="비밀번호 재입력"
            value={passwordConfirm}
            onChange={(e) => setPasswordConfirm(e.target.value)}
          />
          {errors.passwordConfirm && <span className="field-error">{errors.passwordConfirm}</span>}
        </div>
        <div className="stack-sm" style={{ paddingTop: 4 }}>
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
          {errors.terms && <span className="field-error">{errors.terms}</span>}
        </div>
        <Button type="submit" variant="primary" fullWidth loading={loading}>
          가입하기
        </Button>
        <p className="text-muted" style={{ margin: 0, fontSize: 13, textAlign: 'center' }}>
          이미 계정이 있으신가요?{' '}
          <Link to="/login" className="text-primary-color font-semibold">
            로그인
          </Link>
        </p>
      </form>
    </AuthLayout>
  );
};
