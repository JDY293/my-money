import React, { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Upload } from 'lucide-react';
import {
  BankStatusBadge,
  Button,
  Card,
  ErrorState,
  PageHeader,
  SkeletonBlock,
} from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { BankCatalogItem } from '../../types/domain';
import { formatDateTime } from '../../utils/format';

export const BanksPage: React.FC = () => {
  const navigate = useNavigate();
  const { dataVersion, bumpDataVersion, showToast } = useApp();
  const [banks, setBanks] = useState<BankCatalogItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [busyCode, setBusyCode] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      setBanks(await services.banks.listCatalog());
    } catch (err) {
      setError(err instanceof Error ? err.message : '금융기관 목록을 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, [dataVersion]);

  useEffect(() => {
    load();
  }, [load]);

  const handleMockConnect = async (bank: BankCatalogItem) => {
    if (!services.isMockMode) {
      showToast('금융 API 계약 확정 전에는 실제 연동을 진행할 수 없습니다.');
      return;
    }
    setBusyCode(bank.code);
    try {
      await services.banks.connectMockBank(bank.code);
      bumpDataVersion();
      showToast(`[Mock] ${bank.name} 테스트 연동이 추가되었습니다. 실제 은행 연결은 아닙니다.`, 'default');
    } finally {
      setBusyCode(null);
    }
  };

  return (
    <div className="stack-md">
      <PageHeader
        title="은행 선택 및 계좌 연동"
        description="대상 8개 은행의 연동 상태를 확인합니다."
        actions={
          <Link to="/transactions/import" className="btn btn-outline btn-sm">
            <Upload size={14} aria-hidden="true" />
            카카오뱅크 엑셀 가져오기
          </Link>
        }
      />

      <div className="banner banner-warning">
        <span>
          <strong>연동 안내:</strong> 실제 금융 API 지원 여부와 계약이 확정되지 않았습니다.
          {services.isMockMode
            ? ' 현재는 개발 환경 전용 Mock 테스트 모드이며 실제 은행 계좌와 연결되지 않습니다.'
            : ' 현재 모든 은행은 연동 준비 중 상태입니다.'}
        </span>
      </div>

      {loading ? (
        <div className="grid-4">
          {[1, 2, 3, 4].map((i) => (
            <Card key={i}><SkeletonBlock height={120} /></Card>
          ))}
        </div>
      ) : error ? (
        <ErrorState message={error} onRetry={load} />
      ) : (
        <div className="grid-4">
          {banks.map((bank) => (
            <Card key={bank.code} className="stack-sm">
              <div className="row-between" style={{ alignItems: 'flex-start' }}>
                <div
                  aria-hidden="true"
                  style={{
                    width: 40,
                    height: 40,
                    borderRadius: 12,
                    background: bank.brandColor,
                    color: '#FFFFFF',
                    display: 'inline-flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    fontWeight: 700,
                    fontSize: 12,
                  }}
                >
                  {bank.shortLabel}
                </div>
                <BankStatusBadge status={bank.status} />
              </div>
              <div>
                <strong style={{ fontSize: 15 }}>{bank.name}</strong>
                <div className="text-muted" style={{ fontSize: 12, marginTop: 2 }}>{bank.statusNote}</div>
              </div>
              <div className="text-muted" style={{ fontSize: 11 }}>
                {bank.lastSyncedAt ? `마지막 동기화: ${formatDateTime(bank.lastSyncedAt)}` : '동기화 이력 없음'}
              </div>
              <div style={{ marginTop: 'auto', paddingTop: 4 }}>
                {bank.status === 'EXPIRED' && bank.connectionId ? (
                  <Button
                    variant="secondary"
                    size="sm"
                    fullWidth
                    onClick={() => navigate(`/banks/reconnect/${bank.connectionId}`)}
                  >
                    재연결 안내 (Mock)
                  </Button>
                ) : bank.status === 'CONNECTED' ? (
                  <Button variant="outline" size="sm" fullWidth onClick={() => navigate('/banks/connected')}>
                    연동 관리
                  </Button>
                ) : services.isMockMode ? (
                  <Button
                    variant="primary"
                    size="sm"
                    fullWidth
                    loading={busyCode === bank.code}
                    onClick={() => handleMockConnect(bank)}
                  >
                    테스트 연동 (Mock)
                  </Button>
                ) : (
                  <Button variant="outline" size="sm" fullWidth disabled>
                    연동 준비 중
                  </Button>
                )}
              </div>
            </Card>
          ))}
        </div>
      )}
    </div>
  );
};
