import React, { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { History, RefreshCw } from 'lucide-react';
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

export const SyncManagementPage: React.FC = () => {
  const navigate = useNavigate();
  const { dataVersion, bumpDataVersion, showToast } = useApp();
  const [connections, setConnections] = useState<BankConnection[]>([]);
  const [syncingId, setSyncingId] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      setConnections(await services.banks.listConnections());
    } catch (err) {
      setError(err instanceof Error ? err.message : '동기화 상태를 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, [dataVersion]);

  useEffect(() => {
    load();
  }, [load]);

  const handleManualSync = async (conn: BankConnection) => {
    setSyncingId(conn.id);
    try {
      const log = await services.sync.runManualSync(conn.id);
      bumpDataVersion();
      if (log.status === 'SUCCESS') {
        showToast(
          log.isMock || services.isMockMode
            ? `[Mock 테스트] 신규 ${log.insertedCount}건 · 중복 제외 ${log.skippedDuplicateCount}건 (실제 은행 조회 아님)`
            : `동기화 완료: 신규 ${log.insertedCount}건 · 중복 제외 ${log.skippedDuplicateCount}건`,
          log.isMock || services.isMockMode ? 'default' : 'success'
        );
      } else {
        showToast(log.errorMessage || '동기화에 실패했습니다.', 'error');
      }
    } finally {
      setSyncingId(null);
    }
  };

  const handleToggleAuto = async (conn: BankConnection, next: boolean) => {
    await services.banks.setAutoSync(conn.id, next);
    bumpDataVersion();
    showToast(
      conn.isMock || services.isMockMode
        ? `[Mock] 자동 동기화 ${next ? '활성화' : '비활성화'} 설정됨`
        : `자동 동기화가 ${next ? '활성화' : '비활성화'}되었습니다.`
    );
  };

  const expiredCount = connections.filter((c) => c.status === 'EXPIRED' || c.status === 'ERROR').length;

  return (
    <div className="stack-md">
      <PageHeader
        title="계좌 동기화 관리"
        description="계좌별 마지막 동기화 시각, 신규/중복 제외 건수, 실패 사유를 확인합니다."
        actions={
          <Link to="/banks/sync/history" className="btn btn-outline btn-sm">
            <History size={14} aria-hidden="true" />
            동기화 이력
          </Link>
        }
      />

      <div className="banner banner-info">
        <span>
          {services.isMockMode ? (
            <>
              실제 자동 거래 업데이트 스케줄러는 금융 API 계약 확정 후 동작합니다. 현재 표시되는 수동 동기화 결과는 <strong>개발용 Mock 테스트</strong>입니다.
            </>
          ) : (
            <>
              실제 금융 API 자동 동기화는 계약 확정 전까지 비활성 상태입니다. 현재 주력 자동 수집은 Android 은행 앱 알림 기반(우선 검증 대상: 카카오뱅크)입니다.
            </>
          )}
        </span>
      </div>

      {expiredCount > 0 && (
        <div className="banner banner-warning" style={{ alignItems: 'center', flexWrap: 'wrap' }}>
          <span>인증 만료 또는 오류가 발생한 금융기관이 <strong>{expiredCount}곳</strong> 있습니다.</span>
          <Button variant="secondary" size="sm" onClick={() => navigate('/banks/connected')}>
            재인증 안내 보기
          </Button>
        </div>
      )}

      {loading ? (
        <Card><SkeletonBlock height={200} /></Card>
      ) : error ? (
        <ErrorState message={error} onRetry={load} />
      ) : connections.length === 0 ? (
        <Card><EmptyState title="연결된 금융기관이 없어 동기화 대상이 없습니다." /></Card>
      ) : (
        <div className="table-wrap">
          <table className="table">
            <thead>
              <tr>
                <th>금융기관</th>
                <th>상태</th>
                <th>마지막 성공 시각</th>
                <th>자동 동기화</th>
                <th>신규 / 중복 제외</th>
                <th>최근 결과 / 사유</th>
                <th className="text-right">동작</th>
              </tr>
            </thead>
            <tbody>
              {connections.map((conn) => (
                <tr key={conn.id}>
                  <td>
                    <strong>{conn.bankName}</strong>
                    {conn.isMock && <div style={{ marginTop: 2 }}><Badge variant="warning">Mock</Badge></div>}
                  </td>
                  <td><BankStatusBadge status={syncingId === conn.id ? 'SYNCING' : conn.status} /></td>
                  <td className="tabular-nums text-secondary">{formatDateTime(conn.lastSyncedAt)}</td>
                  <td>
                    <Toggle
                      checked={conn.autoSyncEnabled}
                      label={`${conn.bankName} 자동 동기화`}
                      onChange={(next) => handleToggleAuto(conn, next)}
                    />
                  </td>
                  <td className="tabular-nums">
                    신규 {conn.lastInsertedCount} / 제외 {conn.lastSkippedDuplicateCount}
                  </td>
                  <td>
                    {conn.failureReason ? (
                      <span className="text-expense" style={{ fontSize: 12 }}>{conn.failureReason}</span>
                    ) : conn.lastSyncStatus === 'SUCCESS' ? (
                      <Badge variant="success">{conn.isMock ? '성공 (Mock)' : '성공'}</Badge>
                    ) : (
                      <span className="text-muted" style={{ fontSize: 12 }}>미실행</span>
                    )}
                  </td>
                  <td className="text-right">
                    <div className="row" style={{ justifyContent: 'flex-end' }}>
                      {conn.status === 'EXPIRED' ? (
                        <Button variant="secondary" size="sm" onClick={() => navigate(`/banks/reconnect/${conn.id}`)}>
                          재연결
                        </Button>
                      ) : (
                        <Button
                          variant="primary"
                          size="sm"
                          loading={syncingId === conn.id}
                          onClick={() => handleManualSync(conn)}
                        >
                          <RefreshCw size={13} aria-hidden="true" />
                          수동 동기화
                        </Button>
                      )}
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
};
