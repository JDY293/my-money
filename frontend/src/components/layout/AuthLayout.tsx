import React from 'react';
import { ShieldCheck, TrendingUp, Wallet } from 'lucide-react';
import { services } from '../../services';
import { Badge } from '../ui';

export const AuthLayout: React.FC<{ title: string; subtitle: string; children: React.ReactNode }> = ({
  title,
  subtitle,
  children,
}) => (
  <div className="auth-shell">
    <section className="auth-showcase" aria-hidden="true">
      <div className="row" style={{ marginBottom: 32 }}>
        <span
          className="brand-mark"
          style={{ background: '#FFFFFF', color: '#0F8A5F', width: 36, height: 36, fontSize: 18 }}
        >
          ₩
        </span>
        <span style={{ fontSize: 22, fontWeight: 800, letterSpacing: '-0.4px' }}>MY-MONEY</span>
      </div>
      <h2 style={{ fontSize: 32, lineHeight: 1.3, margin: '0 0 16px', fontWeight: 700 }}>
        흩어진 자산과 소비를
        <br />
        한눈에 관리하세요
      </h2>
      <p style={{ fontSize: 15, opacity: 0.88, margin: '0 0 36px', maxWidth: 400, lineHeight: 1.6 }}>
        가계부 기록, 예산·저축 목표, 통계 분석, 은행 알림 자동 수집까지 깔끔한 녹색 핀테크 환경에서 관리합니다.
      </p>
      <div className="stack-md" style={{ maxWidth: 380 }}>
        <div className="row" style={{ gap: 12 }}>
          <Wallet size={20} />
          <span>계좌별 실시간 잔액과 순자산 통합 관리</span>
        </div>
        <div className="row" style={{ gap: 12 }}>
          <TrendingUp size={20} />
          <span>월간·연간 수입·지출 및 예산 달성률 추적</span>
        </div>
        <div className="row" style={{ gap: 12 }}>
          <ShieldCheck size={20} />
          <span>Android 은행 알림 기반 안전한 자동 수집</span>
        </div>
      </div>
    </section>

    <main className="auth-form-panel">
      <div className="auth-card">
        <div className="row-between" style={{ marginBottom: 20 }}>
          <div className="row">
            <span className="brand-mark" aria-hidden="true">₩</span>
            <strong style={{ fontSize: 16 }}>MY-MONEY</strong>
          </div>
          {services.isMockMode && <Badge variant="warning">개발 Mock 인증</Badge>}
        </div>
        <h1 style={{ margin: '0 0 6px', fontSize: 22, fontWeight: 700 }}>{title}</h1>
        <p className="text-muted" style={{ margin: '0 0 20px', fontSize: 13 }}>{subtitle}</p>
        {children}
      </div>
    </main>
  </div>
);
