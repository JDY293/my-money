import React, { useEffect, useState } from 'react';
import { Badge, Card, PageHeader, Toggle } from '../../components/ui';
import { useApp } from '../../context/AppContext';
import { services } from '../../services';
import type { ConsentItem } from '../../types/domain';
import { formatDateTime } from '../../utils/format';
import { SettingsLayout } from './SettingsNav';

export const PrivacyPage: React.FC = () => {
  const { showToast } = useApp();
  const [consents, setConsents] = useState<ConsentItem[]>([]);

  useEffect(() => {
    services.auth.getConsents().then(setConsents);
  }, []);

  const handleToggle = async (item: ConsentItem, next: boolean) => {
    const updated = await services.auth.updateConsent(item.id, next);
    setConsents(updated);
    showToast(`${item.title} 설정이 변경되었습니다.`, 'success');
  };

  return (
    <div className="stack-md">
      <PageHeader title="개인정보 및 약관 동의" description="필수 및 선택 약관 동의 현황을 확인하고 변경합니다." />
      <SettingsLayout>
        <Card>
          {consents.map((item) => (
            <div key={item.id} className="kv-row">
              <div>
                <div className="row" style={{ gap: 6 }}>
                  <strong>{item.title}</strong>
                  <Badge variant={item.required ? 'info' : 'neutral'}>
                    {item.required ? '필수' : '선택'}
                  </Badge>
                  <span className="text-muted" style={{ fontSize: 12 }}>{item.version}</span>
                </div>
                <div className="text-muted" style={{ fontSize: 12, marginTop: 2 }}>{item.summary}</div>
                <div className="text-muted" style={{ fontSize: 11, marginTop: 2 }}>
                  {item.agreed && item.agreedAt ? `동의 일시: ${formatDateTime(item.agreedAt)}` : '미동의'}
                </div>
              </div>
              <Toggle
                checked={item.agreed}
                disabled={item.required}
                label={`${item.title} 동의`}
                onChange={(next) => handleToggle(item, next)}
              />
            </div>
          ))}
        </Card>
      </SettingsLayout>
    </div>
  );
};
