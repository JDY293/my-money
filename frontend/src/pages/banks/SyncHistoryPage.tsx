import React, { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { ArrowLeft } from 'lucide-react';
import { Badge, Card, EmptyState, ErrorState, PageHeader, SkeletonBlock } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { SyncLog } from '../../types/domain';
import { formatDateTime } from '../../utils/format';

export const SyncHistoryPage: React.FC = () => {
  const { dataVersion } = useApp();
  const [logs, setLogs] = useState<SyncLog[]>([]);
  const [statusFilter, setStatusFilter] = useState<'ALL' | 'SUCCESS' | 'PARTIAL' | 'FAILED'>('ALL');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      setLogs(await services.sync.listLogs({ status: statusFilter }));
    } catch (err) {
      setError(err instanceof Error ? err.message : '동기화 이력을 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, [statusFilter, dataVersion]);

  useEffect(() => {
    load();
  }, [load]);

  return (
    <div className="stack-md">
      <PageHeader
        title="동기화 이력"
        description="수동·자동 동기화 시도 결과와 실패 사유를 조회합니다."
        actions={
          <Link to="/banks/sync" className="btn btn-outline btn-sm">
            <ArrowLeft size={14} aria-hidden="true" />
            동기화 관리
          </Link>
        }
      />

      <div className="chip-group">
        {([
          { value: 'ALL', label: '전체' },
          { value: 'SUCCESS', label: '성공' },
          { value: 'PARTIAL', label: '부분 성공' },
          { value: 'FAILED', label: '실패' },
        ] as const).map((c) => (
          <button
            key={c.value}
            type="button"
            className={`chip ${statusFilter === c.value ? 'active' : ''}`}
            onClick={() => setStatusFilter(c.value)}
          >
            {c.label}
          </button>
        ))}
      </div>

      {loading ? (
        <Card><SkeletonBlock height={180} /></Card>
      ) : error ? (
        <ErrorState message={error} onRetry={load} />
      ) : logs.length === 0 ? (
        <Card><EmptyState title="아직 실행된 동기화 기록이 없습니다." /></Card>
      ) : (
        <div className="table-wrap">
          <table className="table">
            <thead>
              <tr>
                <th>시작 시각</th>
                <th>금융기관</th>
                <th>유형</th>
                <th>상태</th>
                <th className="text-right">조회 / 신규 / 중복제외</th>
                <th>오류 사유</th>
              </tr>
            </thead>
            <tbody>
              {logs.map((log) => (
                <tr key={log.id}>
                  <td className="tabular-nums text-secondary">{formatDateTime(log.startedAt)}</td>
                  <td>
                    <strong>{log.bankName}</strong>{' '}
                    {log.isMock && <Badge variant="warning">Mock</Badge>}
                  </td>
                  <td>{log.triggerType === 'AUTO' ? '자동' : '수동'}</td>
                  <td>
                    <Badge
                      variant={
                        log.status === 'SUCCESS'
                          ? 'success'
                          : log.status === 'PARTIAL'
                          ? 'warning'
                          : 'danger'
                      }
                    >
                      {log.status === 'SUCCESS' ? '성공' : log.status === 'PARTIAL' ? '부분 성공' : '실패'}
                    </Badge>
                  </td>
                  <td className="text-right tabular-nums">
                    {log.fetchedCount} / {log.insertedCount} / {log.skippedDuplicateCount}
                  </td>
                  <td style={{ fontSize: 12 }} className="text-expense">
                    {log.errorMessage || '-'}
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
