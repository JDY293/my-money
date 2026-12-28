import React, { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Search, Smartphone, Upload } from 'lucide-react';
import {
  Badge,
  BankStatusBadge,
  Button,
  Card,
  EmptyState,
  ErrorState,
  PageHeader,
  SkeletonBlock,
} from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import { apiRequest } from '../../services/api/httpClient';
import type { BankCatalogItem } from '../../types/domain';
import { formatDateTime } from '../../utils/format';

interface NotificationIngestStatus {
  enabled: boolean;
  activeDeviceCount: number;
  ingestedTransactionCount: number;
  lastDeviceSeenAt: string | null;
}

const PRIMARY_BANK_CODE = 'KAKAOBANK';

export const BanksPage: React.FC = () => {
  const navigate = useNavigate();
  const { dataVersion, bumpDataVersion, showToast } = useApp();
  const [banks, setBanks] = useState<BankCatalogItem[]>([]);
  const [ingestStatus, setIngestStatus] = useState<NotificationIngestStatus | null>(null);
  const [search, setSearch] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [busyCode, setBusyCode] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const catalog = await services.banks.listCatalog();
      setBanks(catalog);
      if (!services.isMockMode) {
        apiRequest<NotificationIngestStatus>('/notification-ingest/status')
          .then(setIngestStatus)
          .catch(() => setIngestStatus(null));
      } else {
        setIngestStatus(null);
      }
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
        title="은행 알림 수집 관리"
        description="Android 은행 앱 알림 기반 자동 거래 수집 상태를 관리합니다. (우선 검증 대상: 카카오뱅크)"
        actions={
          <div className="row-wrap" style={{ gap: 8 }}>
            <Link to="/settings/security" className="btn btn-primary btn-sm">
              <Smartphone size={14} aria-hidden="true" />
              Android 기기 관리
            </Link>
            <Link to="/transactions/import" className="btn btn-outline btn-sm">
              <Upload size={14} aria-hidden="true" />
              카카오뱅크 엑셀 가져오기
            </Link>
          </div>
        }
      />

      <div className="banner banner-info">
        <div className="stack-xs">
          <span>
            <strong>수집 방식 안내:</strong> 현재 주력 경로는 <strong>Android 은행 앱 알림 자동 수집</strong>입니다.
            <strong> 카카오뱅크</strong>만 1순위 실기기·실제 알림 검증 대상이며, 나머지 7개 은행은 지원 후보로 보존됩니다.
          </span>
          <span className="text-muted" style={{ fontSize: 12 }}>
            기존 KFTC Open Banking / OAuth API 코드는 비활성 상태로 보존되어 있으며 삭제하지 않습니다.
            {services.isMockMode
              ? ' (현재 Mock 개발 모드)'
              : ingestStatus
              ? ` · 활성 기기 ${ingestStatus.activeDeviceCount}대 · 자동 수집 ${ingestStatus.ingestedTransactionCount}건 · 마지막 수신: ${ingestStatus.lastDeviceSeenAt ? formatDateTime(ingestStatus.lastDeviceSeenAt) : '이력 없음'}`
              : ' · 기기 상태 조회 대기 중'}
          </span>
        </div>
      </div>

      <div style={{ position: 'relative', maxWidth: 420 }}>
        <Search
          size={16}
          color="var(--text-muted)"
          style={{ position: 'absolute', left: 12, top: '50%', transform: 'translateY(-50%)' }}
          aria-hidden="true"
        />
        <input
          type="search"
          className="input"
          style={{ paddingLeft: 36 }}
          placeholder="은행 이름으로 검색 (예: 카카오뱅크, 신한)"
          aria-label="금융기관 검색"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
        />
      </div>

      {loading ? (
        <div className="grid-4">
          {[1, 2, 3, 4].map((i) => (
            <Card key={i}><SkeletonBlock height={120} /></Card>
          ))}
        </div>
      ) : error ? (
        <ErrorState message={error} onRetry={load} />
      ) : banks.filter((b) => b.name.toLowerCase().includes(search.trim().toLowerCase())).length === 0 ? (
        <Card>
          <EmptyState
            title="검색 조건에 맞는 금융기관이 없습니다."
            action={
              <Button variant="outline" size="sm" onClick={() => setSearch('')}>
                검색 초기화
              </Button>
            }
          />
        </Card>
      ) : (
        <div className="grid-4">
          {banks
            .filter((b) => b.name.toLowerCase().includes(search.trim().toLowerCase()))
            .sort((a, b) => (a.code === PRIMARY_BANK_CODE ? -1 : b.code === PRIMARY_BANK_CODE ? 1 : 0))
            .map((bank) => {
              const isPrimary = bank.code === PRIMARY_BANK_CODE;
              const deviceActive = (ingestStatus?.activeDeviceCount ?? 0) > 0;
              const hasIngested = (ingestStatus?.ingestedTransactionCount ?? 0) > 0;
              return (
                <Card key={bank.code} className="stack-sm">
                  <div className="row-between" style={{ alignItems: 'flex-start', gap: 6 }}>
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
                    {isPrimary ? (
                      <Badge variant="success">우선 검증 대상</Badge>
                    ) : (
                      <Badge variant="neutral">지원 후보</Badge>
                    )}
                  </div>
                  <div>
                    <strong style={{ fontSize: 15 }}>{bank.name}</strong>
                    <div className="row-wrap" style={{ gap: 4, marginTop: 6 }}>
                      <Badge variant="info">SUPPORTED</Badge>
                      <Badge variant="warning">UNVERIFIED</Badge>
                      {isPrimary ? (
                        deviceActive ? (
                          <Badge variant="success">ACTIVE</Badge>
                        ) : (
                          <Badge variant="neutral">기기 미연결</Badge>
                        )
                      ) : (
                        <Badge variant="neutral">검증 대기</Badge>
                      )}
                    </div>
                    <div className="text-muted" style={{ fontSize: 12, marginTop: 6 }}>
                      {isPrimary
                        ? '카카오뱅크 알림 샘플 실기기 검증 1순위 대상 (Parser: UNVERIFIED)'
                        : '검증 전 지원 후보로 보존 (실제 테스트 보류)'}
                    </div>
                  </div>
                  <div className="text-muted" style={{ fontSize: 11 }}>
                    알림 수신:{' '}
                    {isPrimary
                      ? hasIngested
                        ? `수집 이력 있음 (누적 ${ingestStatus?.ingestedTransactionCount ?? 0}건)`
                        : '실제 알림 미수신'
                      : '대상 아님 (보존)'}
                  </div>
                  <div className="text-muted" style={{ fontSize: 11 }}>
                    마지막 수신:{' '}
                    {isPrimary && ingestStatus?.lastDeviceSeenAt
                      ? formatDateTime(ingestStatus.lastDeviceSeenAt)
                      : bank.lastSyncedAt
                      ? formatDateTime(bank.lastSyncedAt)
                      : '이력 없음'}
                  </div>
                  <div className="row-between" style={{ fontSize: 11 }}>
                    <span className="text-muted">금융 API (보존):</span>
                    {!services.isMockMode && bank.status === 'MOCK_READY' ? (
                      <Badge variant="neutral">비활성 (보존)</Badge>
                    ) : (
                      <BankStatusBadge status={bank.status} />
                    )}
                  </div>
                  <div style={{ marginTop: 'auto', paddingTop: 4 }}>
                    {isPrimary && !services.isMockMode ? (
                      <Button
                        variant="primary"
                        size="sm"
                        fullWidth
                        onClick={() => navigate('/settings/security')}
                      >
                        {deviceActive ? '수집 기기 관리' : '기기 등록으로 이동'}
                      </Button>
                    ) : bank.status === 'EXPIRED' && bank.connectionId ? (
                      <Button
                        variant="secondary"
                        size="sm"
                        fullWidth
                        onClick={() => navigate(`/banks/reconnect/${bank.connectionId}`)}
                      >
                        {services.isMockMode ? '재연결 안내 (Mock)' : '재연결 안내'}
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
                        지원 후보 (보존)
                      </Button>
                    )}
                  </div>
                </Card>
              );
            })}
        </div>
      )}
    </div>
  );
};
