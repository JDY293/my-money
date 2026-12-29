import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Badge, Card, PageHeader } from '../../components/ui';
import { services } from '../../services';
import type { UserConsentsInfo } from '../../types/domain';
import { formatDateTime } from '../../utils/format';
import { SettingsLayout } from './SettingsNav';

const SOURCE_LABELS: Record<string, string> = {
  SIGNUP: '회원가입',
  SETTINGS: '설정',
  RECONSENT: '재동의',
};

const CODE_LABELS: Record<string, string> = {
  TERMS_OF_SERVICE: '서비스 이용약관',
  PRIVACY_POLICY_ACKNOWLEDGEMENT: '개인정보 처리방침',
};

export const PrivacyPage: React.FC = () => {
  const [info, setInfo] = useState<UserConsentsInfo | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  useEffect(() => {
    let active = true;
    setLoading(true);
    services.auth
      .getUserConsents()
      .then((res) => {
        if (active) setInfo(res);
      })
      .catch((err) => {
        if (active) setError(err instanceof Error ? err.message : '동의 이력을 불러오지 못했습니다.');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const contactLabel = info?.privacyContactConfigured
    ? info.privacyContactEmail
    : '[공개 전 확인 필요 — 전용 이메일 주소 미확정]';

  return (
    <div className="stack-md">
      <PageHeader
        title="개인정보 및 약관"
        description="현재 적용 중인 정책 버전, 동의 현황 및 누적 동의 이력을 확인합니다."
      />
      <SettingsLayout>
        {loading && (
          <Card>
            <p className="text-muted" style={{ margin: 0, fontSize: 13 }}>불러오는 중입니다...</p>
          </Card>
        )}

        {error && (
          <div className="banner banner-danger" role="alert">
            {error}
          </div>
        )}

        {info && (
          <>
            {info.requiresReconsent && (
              <div className="banner banner-warning">
                신규 버전 정책에 대한 동의가 필요합니다.{' '}
                <Link to="/reconsent" className="font-semibold" style={{ color: 'inherit', textDecoration: 'underline' }}>
                  재동의 화면으로 이동
                </Link>
              </div>
            )}

            <Card className="stack-sm">
              <div className="row-between" style={{ flexWrap: 'wrap', gap: 8 }}>
                <strong>현재 정책 및 동의 상태</strong>
                <div className="row" style={{ gap: 12, fontSize: 13 }}>
                  <Link to="/terms" className="text-primary-color font-semibold">이용약관 전문</Link>
                  <Link to="/privacy" className="text-primary-color font-semibold">개인정보 처리방침 전문</Link>
                </div>
              </div>

              {info.current.map((item) => (
                <div key={item.code} className="kv-row">
                  <div>
                    <div className="row" style={{ gap: 6, flexWrap: 'wrap' }}>
                      <strong>{item.title}</strong>
                      <Badge variant="info">v{item.version}</Badge>
                      <Badge variant={item.agreed ? 'success' : 'warning'}>
                        {item.agreed ? '동의 완료' : '재동의 필요'}
                      </Badge>
                    </div>
                    <div className="text-muted" style={{ fontSize: 12, marginTop: 2 }}>{item.summary}</div>
                    <div className="text-muted" style={{ fontSize: 11, marginTop: 2 }}>
                      {item.agreed && item.agreedAt
                        ? `동의 일시: ${formatDateTime(item.agreedAt)} (${SOURCE_LABELS[item.source || ''] || item.source || '-'})`
                        : '미동의'}
                    </div>
                  </div>
                  <Link to={item.path} className="btn-link font-semibold" style={{ fontSize: 12 }}>
                    전문 보기
                  </Link>
                </div>
              ))}

              <div className="text-muted" style={{ fontSize: 12, paddingTop: 6 }}>
                개인정보 문의 이메일: <strong>{contactLabel}</strong>
              </div>
              <div className="text-muted" style={{ fontSize: 12 }}>
                필수 이용약관 철회는{' '}
                <Link to="/settings/withdraw" className="text-primary-color font-semibold">회원 탈퇴</Link>
                를 통해 처리됩니다. 동의 이력은 보안 및 증빙을 위해 append-only로 보관되며 수정할 수 없습니다.
              </div>
            </Card>

            <Card className="stack-sm">
              <strong>동의 이력 (Append-Only)</strong>
              {info.history.length === 0 ? (
                <p className="text-muted" style={{ margin: 0, fontSize: 13 }}>기록된 동의 이력이 없습니다.</p>
              ) : (
                <div className="stack-sm">
                  {info.history.map((evt) => (
                    <div key={evt.id} className="kv-row" style={{ fontSize: 13 }}>
                      <div>
                        <strong>{CODE_LABELS[evt.consentCode] || evt.consentCode}</strong>
                        <span className="text-muted" style={{ marginLeft: 6 }}>v{evt.policyVersion}</span>
                      </div>
                      <div className="text-muted" style={{ fontSize: 12 }}>
                        {evt.action} · {SOURCE_LABELS[evt.source] || evt.source} · {formatDateTime(evt.occurredAt)}
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </Card>
          </>
        )}
      </SettingsLayout>
    </div>
  );
};
