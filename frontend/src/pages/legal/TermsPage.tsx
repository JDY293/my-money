import React, { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ArrowLeft } from 'lucide-react';
import { Badge, Button, Card } from '../../components/ui';
import { services } from '../../services';
import type { CurrentPoliciesInfo } from '../../types/domain';

export const TermsPage: React.FC = () => {
  const navigate = useNavigate();
  const [info, setInfo] = useState<CurrentPoliciesInfo | null>(null);

  useEffect(() => {
    services.auth.getCurrentPolicies().then(setInfo).catch(() => setInfo(null));
  }, []);

  const contactLabel = info?.privacyContactConfigured
    ? info.privacyContactEmail
    : '[공개 전 확인 필요 — 전용 이메일 주소 미확정]';

  return (
    <div style={{ maxWidth: 820, margin: '0 auto', padding: '24px 16px 48px' }}>
      <div className="stack-md">
        <div className="row-between" style={{ flexWrap: 'wrap', gap: 8 }}>
          <Button variant="secondary" onClick={() => navigate(-1)}>
            <ArrowLeft size={16} aria-hidden="true" />
            <span>뒤로 가기</span>
          </Button>
          <div className="row" style={{ gap: 8 }}>
            <Link to="/privacy" className="btn-link font-semibold">개인정보 처리방침 보기</Link>
            <Link to="/login" className="btn-link">로그인</Link>
          </div>
        </div>

        <Card className="stack-md">
          <div className="stack-sm">
            <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
              <Badge variant="info">v1.0</Badge>
              <span className="text-muted" style={{ fontSize: 12 }}>작성일·시행일: 2026-12-29</span>
            </div>
            <h1 style={{ margin: 0, fontSize: 22 }}>MY-MONEY 서비스 이용약관</h1>
            <p className="text-muted" style={{ margin: 0, fontSize: 13 }}>
              운영 주체: 개인 (정동윤) · 서비스 범위: 본인 및 초대 사용자 대상 제한적 베타
            </p>
            <p style={{ margin: 0, fontSize: 13 }}>
              문의 이메일: <strong>{contactLabel}</strong>
            </p>
          </div>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>제1조 (목적)</h2>
            <p style={{ margin: 0, fontSize: 14, lineHeight: 1.7 }}>
              본 약관은 개인 운영자(정동윤)가 본인 및 초대 사용자를 대상으로 제공하는 MY-MONEY 개인 자산 관리 및
              가계부 서비스의 이용 조건과 절차를 규정합니다.
            </p>
          </section>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>제2조 (서비스 내용 및 범위)</h2>
            <ul style={{ margin: 0, paddingLeft: 20, fontSize: 14, lineHeight: 1.7 }}>
              <li>이메일 인증 기반 회원가입, 로그인 및 세션 관리</li>
              <li>수동 거래, 계좌, 카테고리, 예산, 저축 목표, 반복 거래 관리</li>
              <li>거래 휴지통(30일 이내 복구 가능, 30일 경과 시 자동 영구 삭제)</li>
              <li>Android 기기 연동 은행 알림 자동 수집 (지원: 카카오뱅크, IBK기업은행, 우리은행 / 미지원: 하나은행 등)</li>
              <li>제한적 베타 단계이며 Backend API는 Tailscale 사설망을 통해 제공됩니다.</li>
            </ul>
          </section>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>제3조 (회원가입, 이메일 인증 및 재동의)</h2>
            <ul style={{ margin: 0, paddingLeft: 20, fontSize: 14, lineHeight: 1.7 }}>
              <li>신규 가입자는 서비스 이용약관(v1.0) 동의 및 개인정보 처리방침(v1.0) 확인이 필수입니다.</li>
              <li>신규 회원은 이메일 인증(유효기간 24시간)을 완료하기 전까지 로그인 및 세션 갱신이 제한됩니다.</li>
              <li>기존 회원은 신규 약관(v1.0) 시행 이후 서비스 이용 시 재동의를 완료해야 일반 금융 기능을 이용할 수 있습니다.</li>
            </ul>
          </section>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>제4조 (데이터 보유, 휴지통 및 회원 탈퇴)</h2>
            <ul style={{ margin: 0, paddingLeft: 20, fontSize: 14, lineHeight: 1.7 }}>
              <li>휴지통 거래는 <code>deleted_at</code> 기준 30일 경과 시 자동 영구 삭제되어 복구할 수 없습니다.</li>
              <li>이메일 발송 로그 및 접속 IP는 생성 후 90일 보유 후 자동 파기됩니다.</li>
              <li>이용자는 설정 화면에서 회원 탈퇴를 진행하여 계정 및 모든 종속 데이터를 즉시 영구 삭제할 수 있습니다.</li>
              <li>만료 토큰 및 백업 파일의 보유·파기 기간은 [미확정 — 공개 전 확인 필요]입니다.</li>
            </ul>
          </section>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>제5조 (면책 및 분쟁 해결)</h2>
            <p style={{ margin: 0, fontSize: 14, lineHeight: 1.7 }}>
              은행 알림 자동 수집 결과는 은행 앱 알림 형식 변경 등으로 인해 일부 누락 또는 오분류될 수 있으며 최종 확인 책임은 이용자에게 있습니다.
              손해배상 범위, 준거법 및 분쟁 해결 기준 세부 조항은 <strong>[공개 전 확인 필요]</strong>입니다.
            </p>
          </section>
        </Card>
      </div>
    </div>
  );
};
