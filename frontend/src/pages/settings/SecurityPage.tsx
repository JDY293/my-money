import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Badge, Button, Card, PageHeader } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import { apiRequest } from '../../services/api/httpClient';
import type { BankAccountLinkStatus, UserSession } from '../../types/domain';
import { formatDateTime } from '../../utils/format';
import { SettingsLayout } from './SettingsNav';

interface NotificationDeviceSummary {
  id: string;
  deviceName: string;
  platform: string;
  status: 'ACTIVE' | 'REVOKED';
  lastSeenAt: string | null;
  revokedAt: string | null;
  createdAt: string;
}

interface PairingCodeIssued {
  pairingCode: string;
  expiresAt: string;
}

interface IngestStatusSummary {
  enabled: boolean;
  activeDeviceCount: number;
  ingestedTransactionCount: number;
  lastDeviceSeenAt: string | null;
}

export const SecurityPage: React.FC = () => {
  const { showToast } = useApp();
  const [sessions, setSessions] = useState<UserSession[]>([]);
  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [error, setError] = useState('');
  const [devices, setDevices] = useState<NotificationDeviceSummary[]>([]);
  const [ingestStatus, setIngestStatus] = useState<IngestStatusSummary | null>(null);
  const [deviceError, setDeviceError] = useState('');
  const [pairing, setPairing] = useState<PairingCodeIssued | null>(null);
  const [deviceBusy, setDeviceBusy] = useState(false);
  const [accountLinks, setAccountLinks] = useState<BankAccountLinkStatus[]>([]);
  const [accountLinkError, setAccountLinkError] = useState('');

  const loadSessions = () => services.auth.getSessions().then(setSessions);

  const loadAccountLinks = async () => {
    if (services.isMockMode) {
      setAccountLinks([]);
      setAccountLinkError('');
      return;
    }
    setAccountLinkError('');
    try {
      const list = await apiRequest<BankAccountLinkStatus[]>('/notification-ingest/account-links');
      setAccountLinks(list);
    } catch (err) {
      setAccountLinks([]);
      setAccountLinkError(err instanceof Error ? err.message : '계좌 연결 상태를 불러오지 못했습니다.');
    }
  };

  const loadDevices = async () => {
    if (services.isMockMode) {
      setDevices([]);
      setIngestStatus(null);
      return;
    }
    setDeviceError('');
    try {
      const [devList, st] = await Promise.all([
        apiRequest<NotificationDeviceSummary[]>('/notification-ingest/devices'),
        apiRequest<IngestStatusSummary>('/notification-ingest/status'),
      ]);
      setDevices(devList);
      setIngestStatus(st);
    } catch (err) {
      setDevices([]);
      setIngestStatus(null);
      setDeviceError(err instanceof Error ? err.message : '기기 상태를 불러오지 못했습니다.');
    }
  };

  useEffect(() => {
    loadSessions();
    loadDevices();
    loadAccountLinks();
  }, []);

  const handleChangePw = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    if (newPassword.length < 8) {
      setError('새 비밀번호는 8자 이상이어야 합니다.');
      return;
    }
    if (newPassword !== confirm) {
      setError('새 비밀번호 확인이 일치하지 않습니다.');
      return;
    }
    try {
      await services.auth.changePassword(currentPassword, newPassword);
      setCurrentPassword('');
      setNewPassword('');
      setConfirm('');
      showToast(
        services.isMockMode
          ? '[Mock] 비밀번호 변경 검증이 완료되었습니다.'
          : '비밀번호가 변경되었습니다.',
        'success'
      );
    } catch (err) {
      setError(err instanceof Error ? err.message : '변경에 실패했습니다.');
    }
  };

  return (
    <div className="stack-md">
      <PageHeader title="보안 설정" description="비밀번호 및 활성 로그인 기기를 관리합니다." />
      <SettingsLayout>
        <Card>
          <h2 className="card-title" style={{ marginBottom: 14 }}>비밀번호 변경</h2>
          <form className="stack-sm" onSubmit={handleChangePw}>
            {!services.isMockMode && (
              <div className="banner banner-info" role="status">
                현재 비밀번호 변경 기능은 아직 제공되지 않습니다. 기능이 연결되면 이용할 수 있습니다.
              </div>
            )}
            {error && <div className="banner banner-danger" role="alert">{error}</div>}
            <div className="field">
              <label className="field-label" htmlFor="sec-cur">현재 비밀번호</label>
              <input id="sec-cur" type="password" className="input" disabled={!services.isMockMode} value={currentPassword} onChange={(e) => setCurrentPassword(e.target.value)} />
            </div>
            <div className="field">
              <label className="field-label" htmlFor="sec-new">새 비밀번호</label>
              <input id="sec-new" type="password" className="input" disabled={!services.isMockMode} value={newPassword} onChange={(e) => setNewPassword(e.target.value)} />
            </div>
            <div className="field">
              <label className="field-label" htmlFor="sec-new2">새 비밀번호 확인</label>
              <input id="sec-new2" type="password" className="input" disabled={!services.isMockMode} value={confirm} onChange={(e) => setConfirm(e.target.value)} />
            </div>
            <div>
              <Button type="submit" variant="primary" disabled={!services.isMockMode}>비밀번호 변경</Button>
            </div>
          </form>
        </Card>

        <Card className="stack-sm">
          <div className="row-between">
            <h2 className="card-title">로그인된 세션</h2>
            <Button
              variant="outline"
              size="sm"
              onClick={async () => {
                await services.auth.revokeOtherSessions();
                await loadSessions();
                showToast('다른 기기 세션이 해제되었습니다.');
              }}
            >
              다른 기기 모두 로그아웃
            </Button>
          </div>
          {sessions.map((s) => (
            <div key={s.id} className="kv-row">
              <div>
                <div className="row" style={{ gap: 6 }}>
                  <strong style={{ fontSize: 13 }}>{s.deviceLabel}</strong>
                  {s.isCurrent && <Badge variant="success">현재 기기</Badge>}
                </div>
                <div className="text-muted" style={{ fontSize: 12 }}>
                  최근 활동: {formatDateTime(s.lastActiveAt)}
                </div>
              </div>
              {!s.isCurrent && (
                <Button
                  variant="danger"
                  size="sm"
                  onClick={async () => {
                    await services.auth.revokeSession(s.id);
                    await loadSessions();
                  }}
                >
                  해제
                </Button>
              )}
            </div>
          ))}
        </Card>

        <Card className="stack-md">
          <div className="row-between" style={{ flexWrap: 'wrap', gap: 8 }}>
            <div>
              <h2 className="card-title">자동 수집 거래 계좌 연결</h2>
              <div className="text-muted" style={{ fontSize: 12 }}>
                자산 및 계좌 관리에 등록된 계좌의 은행과 계좌번호(마스킹 패턴)를 기준으로
                알림 수집 거래가 유일하게 일치할 때만 해당 계좌에 자동 연결됩니다.
              </div>
            </div>
            <Link to="/assets" className="btn btn-outline btn-sm">자산 및 계좌 관리</Link>
          </div>

          {services.isMockMode ? (
            <div className="banner banner-warning">
              실제 Backend 연결 모드에서만 자동 수집 거래 계좌 연결 상태를 확인할 수 있습니다.
            </div>
          ) : (
            <>
              {accountLinkError && <div className="banner banner-danger" role="alert">{accountLinkError}</div>}
              {accountLinks.length === 0 && !accountLinkError ? (
                <div className="text-muted" style={{ fontSize: 13 }}>계좌 연결 상태를 불러오는 중입니다.</div>
              ) : (
                <div className="stack-sm">
                  {accountLinks.map((bank) => (
                    <div key={bank.bankCode} className="stack-xs" style={{ borderTop: '1px solid var(--border-divider)', paddingTop: 10 }}>
                      <div className="row-between" style={{ flexWrap: 'wrap', gap: 6 }}>
                        <strong style={{ fontSize: 14 }}>{bank.bankName}</strong>
                        {bank.accountCount === 0 ? (
                          <Badge variant="neutral">계좌 미등록</Badge>
                        ) : bank.matchReadyAccountCount > 0 ? (
                          <Badge variant="success">자동 연결 가능 ({bank.matchReadyAccountCount}개)</Badge>
                        ) : (
                          <Badge variant="warning">계좌번호 미입력</Badge>
                        )}
                      </div>

                      {bank.accounts.length === 0 ? (
                        <div className="text-muted" style={{ fontSize: 12 }}>
                          등록된 계좌가 없습니다. <Link to="/assets">자산 및 계좌 관리</Link>에서 {bank.bankName} 계좌를 먼저 등록해 주세요.
                        </div>
                      ) : (
                        <div className="stack-xs">
                          {bank.accounts.map((acc) => (
                            <div key={acc.id} className="kv-row" style={{ flexWrap: 'wrap', gap: 6 }}>
                              <div>
                                <div className="row" style={{ gap: 6, flexWrap: 'wrap' }}>
                                  <strong style={{ fontSize: 13 }}>{acc.name}</strong>
                                  {!acc.isActive && <Badge variant="neutral">비활성</Badge>}
                                  {acc.matchReady ? (
                                    <Badge variant="info">자동 매칭 준비됨</Badge>
                                  ) : (
                                    <Badge variant="warning">계좌번호 확인 필요</Badge>
                                  )}
                                </div>
                                <div className="text-muted tabular-nums" style={{ fontSize: 12 }}>
                                  {acc.maskedAccountNumber || '계좌번호 미입력'}
                                </div>
                              </div>
                            </div>
                          ))}
                        </div>
                      )}
                    </div>
                  ))}
                </div>
              )}
              <div className="banner banner-info" style={{ fontSize: 12 }}>
                알림에 계좌번호가 없거나 여러 계좌가 동시에 일치하는 경우, 거래는 삭제되지 않고
                <strong> 계좌 미연결</strong> 상태로 안전하게 저장됩니다.
              </div>
            </>
          )}
        </Card>

        <Card className="stack-sm">
          <div className="row-between" style={{ flexWrap: 'wrap', gap: 8 }}>
            <div>
              <h2 className="card-title">Android 알림 수집 기기 관리</h2>
              <div className="text-muted" style={{ fontSize: 12 }}>
                Tailscale 사설망을 통해 연동할 Android 휴대폰의 일회용 페어링 코드를 발급합니다.
              </div>
            </div>
            {!services.isMockMode && (
              <Button
                variant="primary"
                size="sm"
                loading={deviceBusy}
                onClick={async () => {
                  setDeviceBusy(true);
                  try {
                    const issued = await apiRequest<PairingCodeIssued>('/notification-ingest/devices/pairing-code', {
                      method: 'POST',
                    });
                    setPairing(issued);
                    showToast('10분 유효 일회용 페어링 코드가 발급되었습니다.', 'success');
                  } catch (err) {
                    showToast(err instanceof Error ? err.message : '페어링 코드 발급 실패', 'error');
                  } finally {
                    setDeviceBusy(false);
                  }
                }}
              >
                페어링 코드 발급
              </Button>
            )}
          </div>

          {services.isMockMode ? (
            <div className="banner banner-warning">
              실제 Backend 연결 모드에서만 Android 기기 페어링 코드를 발급할 수 있습니다.
            </div>
          ) : (
            <>
              {deviceError && <div className="banner banner-danger" role="alert">{deviceError}</div>}
              {ingestStatus && (
                <div className="text-muted" style={{ fontSize: 12 }}>
                  활성 기기 {ingestStatus.activeDeviceCount}대 · 자동 수집 누적 {ingestStatus.ingestedTransactionCount}건
                  {ingestStatus.lastDeviceSeenAt ? ` · 마지막 수신: ${formatDateTime(ingestStatus.lastDeviceSeenAt)}` : ''}
                </div>
              )}
              {pairing && (
                <div className="banner banner-info" role="status">
                  <div>
                    <strong>일회용 페어링 코드: </strong>
                    <span className="tabular-nums font-bold">{pairing.pairingCode}</span>
                    <div className="text-muted" style={{ fontSize: 12, marginTop: 2 }}>
                      만료 시각: {formatDateTime(pairing.expiresAt)} (10분 이내 1회 사용)
                    </div>
                  </div>
                </div>
              )}

              {devices.length === 0 ? (
                <div className="text-muted" style={{ fontSize: 13 }}>등록된 Android 수집 기기가 없습니다.</div>
              ) : (
                devices.map((d) => (
                  <div key={d.id} className="kv-row" style={{ flexWrap: 'wrap', gap: 8 }}>
                    <div>
                      <div className="row" style={{ gap: 6 }}>
                        <strong style={{ fontSize: 13 }}>{d.deviceName}</strong>
                        <Badge variant={d.status === 'ACTIVE' ? 'success' : 'neutral'}>
                          {d.status === 'ACTIVE' ? '활성' : '폐기됨'}
                        </Badge>
                      </div>
                      <div className="text-muted" style={{ fontSize: 12 }}>
                        마지막 접속: {d.lastSeenAt ? formatDateTime(d.lastSeenAt) : '이력 없음'}
                      </div>
                    </div>
                    {d.status === 'ACTIVE' && (
                      <Button
                        variant="danger"
                        size="sm"
                        onClick={async () => {
                          if (!window.confirm('이 기기의 알림 수집 토큰을 폐기할까요?')) return;
                          try {
                            await apiRequest<void>('/notification-ingest/devices/revoke', {
                              method: 'POST',
                              body: JSON.stringify({ deviceId: d.id }),
                            });
                            await loadDevices();
                            showToast('기기가 폐기되었습니다.', 'success');
                          } catch (err) {
                            showToast(err instanceof Error ? err.message : '기기 폐기에 실패했습니다.', 'error');
                          }
                        }}
                      >
                        기기 폐기
                      </Button>
                    )}
                  </div>
                ))
              )}
            </>
          )}
        </Card>
      </SettingsLayout>
    </div>
  );
};
