import React, { useState } from 'react';
import { Badge, Button, Card, PageHeader } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import { SettingsLayout } from './SettingsNav';

export const ProfilePage: React.FC = () => {
  const { user, setUser, showToast } = useApp();
  const [displayName, setDisplayName] = useState(user?.displayName ?? '');
  const [saving, setSaving] = useState(false);

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!displayName.trim()) return;
    setSaving(true);
    try {
      const updated = await services.auth.updateProfile(displayName);
      setUser(updated);
      showToast('프로필이 저장되었습니다.', 'success');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="stack-md">
      <PageHeader title="내 정보" description="계정 기본 정보와 서비스 표시 설정을 관리합니다." />
      <SettingsLayout>
        <Card>
          <form className="stack-md" onSubmit={handleSave}>
            <div className="kv-row">
              <span className="text-muted">이메일</span>
              <span className="row" style={{ gap: 8 }}>
                <strong>{user?.email}</strong>
                <Badge variant={user?.emailVerified ? 'success' : 'warning'}>
                  {user?.emailVerified ? '인증됨' : '미인증'}
                </Badge>
              </span>
            </div>
            <div className="field">
              <label className="field-label" htmlFor="profile-name">이름 (닉네임)</label>
              <input
                id="profile-name"
                className="input"
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                required
              />
            </div>
            <div className="kv-row">
              <span className="text-muted">기본 통화</span>
              <strong>대한민국 원화 (KRW)</strong>
            </div>
            <div className="kv-row">
              <span className="text-muted">화면 테마</span>
              <strong>라이트 (화이트 + 그린)</strong>
            </div>
            <div>
              <Button type="submit" variant="primary" loading={saving}>변경 사항 저장</Button>
            </div>
          </form>
        </Card>
      </SettingsLayout>
    </div>
  );
};
