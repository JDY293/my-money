import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Building2, RefreshCw, Smartphone } from 'lucide-react';
import {
  Badge,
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
import type { BankAccountLinkStatus, BankCatalogItem, Transaction } from '../../types/domain';
import { formatDateTime } from '../../utils/format';

interface NotificationIngestStatus {
  enabled: boolean;
  activeDeviceCount: number;
  ingestedTransactionCount: number;
  lastDeviceSeenAt: string | null;
}

const SUPPORTED_BANK_CODES = ['KAKAOBANK', 'IBK', 'WOORI'] as const;
type SupportedBankCode = (typeof SUPPORTED_BANK_CODES)[number];

const SUPPORTED_BANK_META: Record<SupportedBankCode, { name: string; shortLabel: string; brandColor: string }> = {
  KAKAOBANK: { name: '카카오뱅크', shortLabel: '카뱅', brandColor: '#FEE500' },
  IBK: { name: 'IBK기업은행', shortLabel: 'IBK', brandColor: '#004EA2' },
  WOORI: { name: '우리은행', shortLabel: '우리', brandColor: '#0067AC' },
};

const isSupportedBank = (code: string): code is SupportedBankCode =>
  (SUPPORTED_BANK_CODES as readonly string[]).includes(code);

export const BanksPage: React.FC = () => {
  const navigate = useNavigate();
  const { dataVersion, bumpDataVersion, showToast } = useApp();
  const [catalog, setCatalog] = useState<BankCatalogItem[]>([]);
  const [ingestStatus, setIngestStatus] = useState<NotificationIngestStatus | null>(null);
  const [accountLinks, setAccountLinks] = useState<BankAccountLinkStatus[] | null>(null);
  const [transactions, setTransactions] = useState<Transaction[] | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [partialError, setPartialError] = useState('');

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    setPartialError('');
    try {
      const bankList = await services.banks.listCatalog();
      setCatalog(bankList);

      if (services.isMockMode) {
        setIngestStatus(null);
        setAccountLinks(null);
        setTransactions(await services.transactions.list());
        return;
      }

      const [statusRes, linksRes, txRes] = await Promise.allSettled([
        apiRequest<NotificationIngestStatus>('/notification-ingest/status'),
        apiRequest<BankAccountLinkStatus[]>('/notification-ingest/account-links'),
        services.transactions.list(),
      ]);

      const failures: string[] = [];
      if (statusRes.status === 'fulfilled') {
        setIngestStatus(statusRes.value);
      } else {
        setIngestStatus(null);
        failures.push('기기 상태');
      }
      if (linksRes.status === 'fulfilled') {
        setAccountLinks(linksRes.value);
      } else {
        setAccountLinks(null);
        failures.push('계좌 연결 상태');
      }
      if (txRes.status === 'fulfilled') {
        setTransactions(txRes.value);
      } else {
        setTransactions(null);
        failures.push('거래 수집 내역');
      }
      if (failures.length > 0) {
        setPartialError(`${failures.join(', ')} 정보를 불러오지 못해 일부 항목이 '확인 불가'로 표시됩니다.`);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : '은행 수집 관리 정보를 불러오지 못했습니다.');
    } finally {
      setLoading(false);
    }
  }, [dataVersion]);

  useEffect(() => {
    load();
  }, [load]);

  const notificationTxs = useMemo(
    () => (transactions ? transactions.filter((t) => t.sourceType === 'ANDROID_NOTIFICATION') : null),
    [transactions]
  );

  const accountMetaById = useMemo(() => {
    const map = new Map<string, { bankCode: SupportedBankCode; name: string }>();
    if (!accountLinks) return map;
    for (const bank of accountLinks) {
      for (const acc of bank.accounts) {
        map.set(acc.id, { bankCode: bank.bankCode, name: acc.name });
      }
    }
    return map;
  }, [accountLinks]);

  const unlinkedNotifCount = useMemo(() => {
    if (!notificationTxs) return null;
    return notificationTxs.filter((t) => t.txType !== 'TRANSFER' && !t.accountId).length;
  }, [notificationTxs]);

  const perBankStats = useMemo(() => {
    const result: Record<SupportedBankCode, { income: number; expense: number; latestAt: string | null }> = {
      KAKAOBANK: { income: 0, expense: 0, latestAt: null },
      IBK: { income: 0, expense: 0, latestAt: null },
      WOORI: { income: 0, expense: 0, latestAt: null },
    };
    if (!notificationTxs || !accountLinks) return null;
    for (const tx of notificationTxs) {
      if (!tx.accountId) continue;
      const meta = accountMetaById.get(tx.accountId);
      if (!meta) continue;
      const bucket = result[meta.bankCode];
      if (tx.txType === 'INCOME') bucket.income += 1;
      else if (tx.txType === 'EXPENSE') bucket.expense += 1;
      if (!bucket.latestAt || tx.createdAt > bucket.latestAt) {
        bucket.latestAt = tx.createdAt;
      }
    }
    return result;
  }, [notificationTxs, accountLinks, accountMetaById]);

  const recentNotificationTxs = useMemo(() => {
    if (!notificationTxs) return null;
    return [...notificationTxs]
      .sort((a, b) => b.createdAt.localeCompare(a.createdAt))
      .slice(0, 5);
  }, [notificationTxs]);

  const unsupportedBanks = useMemo(
    () => catalog.filter((b) => !isSupportedBank(b.code)),
    [catalog]
  );

  const linkByBank = useMemo(() => {
    const map = new Map<string, BankAccountLinkStatus>();
    if (accountLinks) {
      for (const item of accountLinks) map.set(item.bankCode, item);
    }
    return map;
  }, [accountLinks]);

  const deviceActiveCount = ingestStatus?.activeDeviceCount ?? null;

  return (
    <div className="stack-md">
      <PageHeader
        title="은행 알림 수집 관리"
        description="Android 은행 앱 알림 자동 수집 상태, 계좌 연결 현황 및 최근 저장 결과를 확인합니다."
        actions={
          <div className="row-wrap" style={{ gap: 8 }}>
            <Button
              variant="outline"
              size="sm"
              onClick={() => {
                bumpDataVersion();
                showToast('은행 수집 상태를 새로고침했습니다.', 'success');
              }}
            >
              <RefreshCw size={14} aria-hidden="true" />
              새로고침
            </Button>
            <Link to="/assets" className="btn btn-outline btn-sm">
              <Building2 size={14} aria-hidden="true" />
              자산 및 계좌 관리
            </Link>
            <Link to="/settings/security" className="btn btn-primary btn-sm">
              <Smartphone size={14} aria-hidden="true" />
              Android 기기 관리
            </Link>
          </div>
        }
      />

      {loading ? (
        <div className="stack-md">
          <div className="grid-4">
            {[1, 2, 3, 4].map((i) => (
              <Card key={i}><SkeletonBlock height={76} /></Card>
            ))}
          </div>
          <div className="grid-3">
            {[1, 2, 3].map((i) => (
              <Card key={i}><SkeletonBlock height={180} /></Card>
            ))}
          </div>
        </div>
      ) : error ? (
        <ErrorState message={error} onRetry={load} />
      ) : (
        <>
          {partialError && (
            <div className="banner banner-warning" role="status" style={{ fontSize: 12 }}>
              {partialError}
            </div>
          )}

          {/* A. Top Summary KPIs */}
          <div className="grid-4">
            <Card className="stack-xs">
              <span className="metric-label">Android 수집 기기</span>
              <div className="row" style={{ gap: 6, alignItems: 'center', flexWrap: 'wrap' }}>
                <strong style={{ fontSize: 20 }}>
                  {services.isMockMode || deviceActiveCount === null
                    ? '확인 불가'
                    : deviceActiveCount > 0
                    ? `등록 ${deviceActiveCount}대`
                    : '미등록'}
                </strong>
                {!services.isMockMode && deviceActiveCount !== null && (
                  <Badge variant={deviceActiveCount > 0 ? 'success' : 'neutral'}>
                    {deviceActiveCount > 0 ? '토큰 활성' : '등록 필요'}
                  </Badge>
                )}
              </div>
              <span className="text-muted" style={{ fontSize: 11 }}>
                실시간 앱 실행 여부는 서버에서 확인 불가
              </span>
            </Card>

            <Card className="stack-xs">
              <span className="metric-label">마지막 알림 수신</span>
              <strong style={{ fontSize: 15 }} className="tabular-nums">
                {services.isMockMode || !ingestStatus
                  ? '확인 불가'
                  : ingestStatus.lastDeviceSeenAt
                  ? formatDateTime(ingestStatus.lastDeviceSeenAt)
                  : '수신 이력 없음'}
              </strong>
              <span className="text-muted" style={{ fontSize: 11 }}>
                기기 전체 기준 (은행별 개별 수신 시각 아님)
              </span>
            </Card>

            <Card className="stack-xs">
              <span className="metric-label">지원 은행 / 자동 수집 저장</span>
              <strong style={{ fontSize: 20 }} className="tabular-nums">
                {SUPPORTED_BANK_CODES.length}개 ·{' '}
                {services.isMockMode || !ingestStatus
                  ? '확인 불가'
                  : `${ingestStatus.ingestedTransactionCount}건`}
              </strong>
              <span className="text-muted" style={{ fontSize: 11 }}>
                카카오뱅크 · IBK기업은행 · 우리은행
              </span>
            </Card>

            <Card className="stack-xs">
              <span className="metric-label">계좌 미연결 / 검토 필요</span>
              <div className="row" style={{ gap: 6, alignItems: 'center', flexWrap: 'wrap' }}>
                <strong style={{ fontSize: 20 }} className="tabular-nums">
                  {unlinkedNotifCount === null ? '확인 불가' : `${unlinkedNotifCount}건`}
                </strong>
                {unlinkedNotifCount !== null && unlinkedNotifCount > 0 && (
                  <Button variant="secondary" size="sm" onClick={() => navigate('/transactions')}>
                    연결하러 가기
                  </Button>
                )}
              </div>
              <span className="text-muted" style={{ fontSize: 11 }}>
                REVIEW_REQUIRED 대기 건수는 Android 앱 내 확인
              </span>
            </Card>
          </div>

          {/* Read-only notice for Android-local settings */}
          <div className="banner banner-info" style={{ fontSize: 12 }}>
            은행별 <strong>자동 전송 ON/OFF 설정</strong>과 <strong>REVIEW_REQUIRED · FAILED · 중복 차단</strong> 대기 큐는
            Android 앱 내부에만 저장되므로 웹에서 조회·변경할 수 없습니다. (표시 전용)
          </div>

          {/* B. Supported Banks (KAKAOBANK, IBK, WOORI) */}
          <div className="stack-sm">
            <h2 className="card-title">지원 은행별 관리</h2>
            <div className="grid-3">
              {SUPPORTED_BANK_CODES.map((code) => {
                const meta = SUPPORTED_BANK_META[code];
                const link = linkByBank.get(code);
                const stats = perBankStats ? perBankStats[code] : null;
                return (
                  <Card key={code} className="stack-sm">
                    <div className="row-between" style={{ alignItems: 'center', gap: 8 }}>
                      <div className="row" style={{ gap: 10, alignItems: 'center' }}>
                        <div
                          aria-hidden="true"
                          style={{
                            width: 36,
                            height: 36,
                            borderRadius: 10,
                            background: meta.brandColor,
                            color: code === 'KAKAOBANK' ? '#191919' : '#FFFFFF',
                            display: 'inline-flex',
                            alignItems: 'center',
                            justifyContent: 'center',
                            fontWeight: 700,
                            fontSize: 11,
                          }}
                        >
                          {meta.shortLabel}
                        </div>
                        <div>
                          <strong style={{ fontSize: 15 }}>{meta.name}</strong>
                          <div className="text-muted" style={{ fontSize: 11 }}>{code}</div>
                        </div>
                      </div>
                      <Badge variant="success">지원</Badge>
                    </div>

                    <div className="kv-row" style={{ fontSize: 12 }}>
                      <span className="text-muted">입금 · 출금 수집</span>
                      <span className="tabular-nums font-semibold">
                        {stats ? `입금 ${stats.income} · 출금 ${stats.expense}` : '확인 불가'}
                      </span>
                    </div>
                    <div className="kv-row" style={{ fontSize: 12 }}>
                      <span className="text-muted">최근 저장 시각</span>
                      <span className="tabular-nums">
                        {stats
                          ? stats.latestAt
                            ? formatDateTime(stats.latestAt)
                            : '이력 없음'
                          : '확인 불가'}
                      </span>
                    </div>
                    <div className="kv-row" style={{ fontSize: 12 }}>
                      <span className="text-muted">자동 전송 설정</span>
                      <Badge variant="neutral">확인 불가 (앱 설정)</Badge>
                    </div>

                    <div className="stack-xs" style={{ borderTop: '1px solid var(--border-divider)', paddingTop: 8 }}>
                      <div className="row-between" style={{ fontSize: 12 }}>
                        <span className="text-muted">등록 계좌</span>
                        {!link ? (
                          <Badge variant="neutral">확인 불가</Badge>
                        ) : link.accountCount === 0 ? (
                          <Badge variant="warning">계좌 미등록</Badge>
                        ) : link.matchReadyAccountCount > 0 ? (
                          <Badge variant="success">자동 매칭 가능 ({link.matchReadyAccountCount})</Badge>
                        ) : (
                          <Badge variant="warning">계좌번호 미입력</Badge>
                        )}
                      </div>

                      {link && link.accounts.length > 0 ? (
                        link.accounts.map((acc) => (
                          <div key={acc.id} className="kv-row" style={{ fontSize: 12, gap: 6 }}>
                            <div style={{ minWidth: 0 }}>
                              <div className="font-semibold truncate">{acc.name}</div>
                              <div className="text-muted tabular-nums" style={{ fontSize: 11 }}>
                                {acc.maskedAccountNumber || '계좌번호 미입력'}
                              </div>
                            </div>
                            <Badge variant={acc.matchReady ? 'info' : 'warning'}>
                              {!acc.isActive ? '비활성' : acc.matchReady ? '매칭 준비됨' : '확인 필요'}
                            </Badge>
                          </div>
                        ))
                      ) : link && link.accountCount === 0 ? (
                        <div className="text-muted" style={{ fontSize: 12 }}>
                          <Link to="/assets">자산 및 계좌 관리</Link>에서 {meta.name} 계좌를 등록해 주세요.
                        </div>
                      ) : null}
                    </div>
                  </Card>
                );
              })}
            </div>
          </div>

          {/* C. Recent Server-Stored Auto-Collected Transactions */}
          <Card className="stack-sm">
            <div className="row-between" style={{ flexWrap: 'wrap', gap: 8 }}>
              <div>
                <h2 className="card-title">최근 서버 저장 자동 수집 결과</h2>
                <div className="text-muted" style={{ fontSize: 12 }}>
                  서버에 정상 저장된 최근 5건 (원문·실명·잔액·계좌번호 전체 미표시)
                </div>
              </div>
              <Link to="/transactions" className="btn btn-outline btn-sm">거래내역 전체 보기</Link>
            </div>

            {recentNotificationTxs === null ? (
              <div className="text-muted" style={{ fontSize: 13 }}>확인 불가 (거래 조회 API 응답 없음)</div>
            ) : recentNotificationTxs.length === 0 ? (
              <EmptyState title="서버에 저장된 자동 수집 거래가 없습니다." description="알림이 수집되면 여기에 요약이 표시됩니다." />
            ) : (
              <div className="stack-xs">
                {recentNotificationTxs.map((tx) => {
                  const accMeta = tx.accountId ? accountMetaById.get(tx.accountId) : null;
                  return (
                    <div key={tx.id} className="kv-row" style={{ flexWrap: 'wrap', gap: 8, fontSize: 13 }}>
                      <div className="row" style={{ gap: 6, flexWrap: 'wrap' }}>
                        <span className="tabular-nums text-secondary">{tx.txDate}</span>
                        <Badge variant={tx.txType === 'INCOME' ? 'success' : 'neutral'}>
                          {tx.txType === 'INCOME' ? '입금' : tx.txType === 'EXPENSE' ? '출금' : '이체'}
                        </Badge>
                        {accMeta ? (
                          <span className="font-semibold">{accMeta.name}</span>
                        ) : (
                          <Badge variant="warning">계좌 미연결</Badge>
                        )}
                      </div>
                      <Badge variant={tx.txStatus === 'CANCELED' ? 'danger' : tx.txStatus === 'CORRECTED' ? 'warning' : 'success'}>
                        {tx.txStatus === 'CANCELED' ? '취소' : tx.txStatus === 'CORRECTED' ? '정정' : '저장됨'}
                      </Badge>
                    </div>
                  );
                })}
              </div>
            )}
          </Card>

          {/* D. Unsupported / Deferred Banks (incl. HANA) */}
          {unsupportedBanks.length > 0 && (
            <Card className="stack-sm">
              <div>
                <h2 className="card-title">미지원 · 보류 은행</h2>
                <div className="text-muted" style={{ fontSize: 12 }}>
                  하나은행(HANA)을 포함한 미검증 은행은 자동 수집이 비활성·차단 상태로 유지됩니다.
                </div>
              </div>
              <div className="row-wrap" style={{ gap: 8 }}>
                {unsupportedBanks.map((bank) => (
                  <div
                    key={bank.code}
                    className="row"
                    style={{
                      gap: 6,
                      padding: '6px 10px',
                      borderRadius: 8,
                      border: '1px solid var(--border-divider)',
                      fontSize: 12,
                    }}
                  >
                    <strong>{bank.name}</strong>
                    <Badge variant={bank.code === 'HANA' ? 'danger' : 'neutral'}>
                      {bank.code === 'HANA' ? '미지원 · 차단' : '보류'}
                    </Badge>
                  </div>
                ))}
              </div>
            </Card>
          )}
        </>
      )}
    </div>
  );
};
