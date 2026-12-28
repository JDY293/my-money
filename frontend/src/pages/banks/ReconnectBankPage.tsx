import React, { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { BankStatusBadge, Button, Card, ErrorState, PageHeader, SkeletonBlock } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { BankConnection } from '../../types/domain';
import { formatDateTime } from '../../utils/format';

export const ReconnectBankPage: React.FC = () => {
  const { connectionId } = useParams();
  const navigate = useNavigate();
  const { bumpDataVersion, showToast } = useApp();
  const [conn, setConn] = useState<BankConnection | null>(null);
  const [agreed, setAgreed] = useState(false);
  const [loading, setLoading] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    services.banks
      .listConnections()
      .then((list) => {
        const found = list.find((c) => c.id === connectionId);
        if (!found) setError('연결 정보를 찾을 수 없습니다.');
        else setConn(found);
      })
      .finally(() => setLoading(false));
  }, [connectionId]);

  const handleReconnect = async () => {
    if (!conn || !agreed) return;
    setSubmitting(true);
    try {
      await services.banks.reconnectMock(conn.id);
      bumpDataVersion();
      showToast(
        conn.isMock || services.isMockMode
          ? `[Mock] ${conn.bankName} 재연결 테스트가 완료되었습니다.`
          : `${conn.bankName} 재연결 요청이 완료되었습니다.`
      );
      navigate('/banks/sync');
    } finally {
      setSubmitting(false);
    }
  };

  if (loading) return <Card><SkeletonBlock height={200} /></Card>;
  if (error || !conn) return <ErrorState message={error || '연결 정보 없음'} onRetry={() => navigate('/banks/connected')} />;

  return (
    <div style={{ maxWidth: 560, margin: '0 auto' }} className="stack-md">
      <PageHeader title="금융 인증 재연결" description="인증 만료 또는 오류로 중단된 연결을 복구합니다." />
      <Card className="stack-md">
        <div className="row-between">
          <strong style={{ fontSize: 18 }}>{conn.bankName}</strong>
          <BankStatusBadge status={conn.status} />
        </div>
        <div className="text-muted" style={{ fontSize: 13 }}>
          마지막 정상 동기화: {formatDateTime(conn.lastSyncedAt)}
        </div>
        {conn.failureReason && <div className="banner banner-danger">{conn.failureReason}</div>}
        <div className="banner banner-warning">
          {conn.isMock || services.isMockMode
            ? '실제 금융 인증은 API 계약 확정 이후 연동됩니다. 현재는 개발 환경 Mock 재연결 테스트만 수행합니다.'
            : '실제 금융 API 재연결은 계약 확정 이후 지원됩니다. 현재는 연결 안내만 제공됩니다.'}
        </div>
        <label className="checkbox-row">
          <input type="checkbox" checked={agreed} onChange={(e) => setAgreed(e.target.checked)} />
          <span>
            {conn.isMock || services.isMockMode
              ? '조회 범위 및 테스트 재연결 안내를 확인했습니다.'
              : '조회 범위 및 재연결 안내를 확인했습니다.'}
          </span>
        </label>
        <div className="row">
          <Button variant="primary" fullWidth disabled={!agreed || (!conn.isMock && !services.isMockMode)} loading={submitting} onClick={handleReconnect}>
            {conn.isMock || services.isMockMode ? '재연결 진행 (Mock)' : '재연결 준비 중'}
          </Button>
          <Link to="/banks/connected" className="btn btn-outline">취소</Link>
        </div>
      </Card>
    </div>
  );
};
