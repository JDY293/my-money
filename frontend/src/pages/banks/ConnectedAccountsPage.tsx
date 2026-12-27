import React, { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import {
  Badge,
  BankStatusBadge,
  Button,
  Card,
  EmptyState,
  ErrorState,
  PageHeader,
  SkeletonBlock,
  Toggle,
} from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { BankConnection } from '../../types/domain';
import { formatDateTime } from '../../utils/format';

export const ConnectedAccountsPage: React.FC = () => {
  const navigate = useNavigate();
  const { dataVersion, bumpDataVersion, showToast } = useApp();
  const [connections, setConnections] = useState<BankConnection[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      setConnections(await services.banks.listConnections());
    } catch (err) {
      setError(err instanceof Error ? err.message : '연결된 계좌 목록을 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, [dataVersion]);

  useEffect(() => {
    load();
  }, [load]);

  const handleToggleAuto = async (conn: BankConnection, next: boolean) => {
    await services.banks.setAutoSync(conn.id, next);
    bumpDataVersion();
    showToast(`[Mock] ${conn.bankName} 자동 동기화 설정이 변경되었습니다.`);
  };

  const handleDisconnect = async (conn: BankConnection) => {
    if (!window.confirm(`${conn.bankName} 연동을 해제할까요? 기존 거래내역은 유지됩니다.`)) return;
    await services.banks.disconnect(conn.id);
    bumpDataVersion();
    showToast(`${conn.bankName} 테스트 연동이 해제되었습니다.`);
  };

  return (
    <div className="stack-md">
      <PageHeader
        title="연결된 계좌 목록"
        description="금융기관과 연결된 계좌 및 자동 동기화 설정을 관리합니다."
        actions={
          <>
            <Link to="/banks/sync" className="btn btn-outline btn-sm">동기화 관리</Link>
            <Link to="/banks" className="btn btn-primary btn-sm">은행 선택</Link>
          </>
        }
      />

      {services.isMockMode && (
        <div className="banner banner-warning">
          <span>개발 환경 Mock 연결 목록입니다. 실제 은행 계좌와 통신하지 않습니다.</span>
        </div>
      )}

      {loading ? (
        <Card><SkeletonBlock height={180} /></Card>
      ) : error ? (
        <ErrorState message={error} onRetry={load} />
      ) : connections.length === 0 ? (
        <Card>
          <EmptyState
            title="연결된 금융기관이 없습니다."
            description="금융 API 계약 확정 전에는 카카오뱅크 엑셀 가져오기를 이용할 수 있습니다."
            action={
              <div className="row-wrap" style={{ justifyContent: 'center' }}>
                <Button variant="primary" size="sm" onClick={() => navigate('/banks')}>은행 선택</Button>
                <Button variant="outline" size="sm" onClick={() => navigate('/transactions/import')}>엑셀 가져오기</Button>
              </div>
            }
          />
        </Card>
      ) : (
        <div className="stack-sm">
          {connections.map((conn) => (
            <Card key={conn.id} className="stack-sm">
              <div className="row-between" style={{ flexWrap: 'wrap' }}>
                <div className="row" style={{ gap: 8 }}>
                  <strong style={{ fontSize: 16 }}>{conn.bankName}</strong>
                  <BankStatusBadge status={conn.status} />
                  {conn.isMock && <Badge variant="warning">Mock</Badge>}
                </div>
                <div className="row" style={{ gap: 8 }}>
                  <span className="text-muted" style={{ fontSize: 12 }}>자동 동기화</span>
                  <Toggle
                    checked={conn.autoSyncEnabled}
                    label={`${conn.bankName} 자동 동기화`}
                    onChange={(next) => handleToggleAuto(conn, next)}
                  />
                </div>
              </div>
              <div className="text-muted" style={{ fontSize: 13 }}>
                연결 계좌 {conn.connectedAccountCount}개 · 마지막 동기화: {formatDateTime(conn.lastSyncedAt)}
              </div>
              {conn.failureReason && (
                <div className="banner banner-danger">{conn.failureReason}</div>
              )}
              <div className="row-wrap">
                {conn.status === 'EXPIRED' && (
                  <Button variant="secondary" size="sm" onClick={() => navigate(`/banks/reconnect/${conn.id}`)}>
                    재연결 진행
                  </Button>
                )}
                <Button variant="outline" size="sm" onClick={() => navigate('/banks/sync')}>동기화 상태 보기</Button>
                <Button variant="danger" size="sm" onClick={() => handleDisconnect(conn)}>연동 해제</Button>
              </div>
            </Card>
          ))}
        </div>
      )}
    </div>
  );
};
