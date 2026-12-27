import React, { useEffect, useState } from 'react';
import { Badge, Button, Card, PageHeader } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { UserSession } from '../../types/domain';
import { formatDateTime } from '../../utils/format';
import { SettingsLayout } from './SettingsNav';

export const SecurityPage: React.FC = () => {
  const { showToast } = useApp();
  const [sessions, setSessions] = useState<UserSession[]>([]);
  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [error, setError] = useState('');

  const loadSessions = () => services.auth.getSessions().then(setSessions);

  useEffect(() => {
    loadSessions();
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
      showToast('[Mock] 비밀번호 변경 검증이 완료되었습니다.', 'success');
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
            {error && <div className="banner banner-danger" role="alert">{error}</div>}
            <div className="field">
              <label className="field-label" htmlFor="sec-cur">현재 비밀번호</label>
              <input id="sec-cur" type="password" className="input" value={currentPassword} onChange={(e) => setCurrentPassword(e.target.value)} />
            </div>
            <div className="field">
              <label className="field-label" htmlFor="sec-new">새 비밀번호</label>
              <input id="sec-new" type="password" className="input" value={newPassword} onChange={(e) => setNewPassword(e.target.value)} />
            </div>
            <div className="field">
              <label className="field-label" htmlFor="sec-new2">새 비밀번호 확인</label>
              <input id="sec-new2" type="password" className="input" value={confirm} onChange={(e) => setConfirm(e.target.value)} />
            </div>
            <div>
              <Button type="submit" variant="primary">비밀번호 변경</Button>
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
      </SettingsLayout>
    </div>
  );
};
