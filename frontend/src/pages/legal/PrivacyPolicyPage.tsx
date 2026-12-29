import React, { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ArrowLeft } from 'lucide-react';
import { Badge, Button, Card } from '../../components/ui';
import { services } from '../../services';
import type { CurrentPoliciesInfo } from '../../types/domain';

export const PrivacyPolicyPage: React.FC = () => {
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
            <Link to="/terms" className="btn-link font-semibold">이용약관 보기</Link>
            <Link to="/login" className="btn-link">로그인</Link>
          </div>
        </div>

        <Card className="stack-md">
          <div className="stack-sm">
            <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
              <Badge variant="info">v1.0</Badge>
              <span className="text-muted" style={{ fontSize: 12 }}>작성일·시행일: 2026-12-29</span>
            </div>
            <h1 style={{ margin: 0, fontSize: 22 }}>MY-MONEY 개인정보 처리방침</h1>
            <p className="text-muted" style={{ margin: 0, fontSize: 13 }}>
              운영 주체: 개인 (정동윤) · 서비스 범위: 본인 및 초대 사용자 대상 제한적 베타
            </p>
            <p style={{ margin: 0, fontSize: 13 }}>
              개인정보 문의 이메일: <strong>{contactLabel}</strong>
            </p>
          </div>

          <div className="banner banner-info" style={{ fontSize: 13 }}>
            본 문서는 실제 MY-MONEY 운영 코드 및 DB 구조 기준 v1.0 문서이며, 아직 확정되지 않은 정책 항목은
            {' '}[공개 전 확인 필요]로 명시되어 있습니다.
          </div>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>1. 수집하는 개인정보 항목 및 목적</h2>
            <ul style={{ margin: 0, paddingLeft: 20, fontSize: 14, lineHeight: 1.7 }}>
              <li><strong>회원·인증</strong>: 이메일, 비밀번호(BCrypt 해시), 표시 이름, 이메일 인증 여부, 인증 토큰 해시(SHA-256), Refresh Token 해시 및 브라우저 식별자, 약관 동의 이력(append-only)</li>
              <li><strong>발송 제한 로그</strong>: 이메일 주소, 접속 IP(client_ip), 발송 유형·상태·시각 (60초 대기 및 시간당 발송 한도 제한 목적)</li>
              <li><strong>가계부 데이터</strong>: 계좌명·유형·은행 코드·마스킹된 계좌번호·초기 잔액, 거래 내역·금액·일자·메모·결제수단 스냅샷, 카테고리·예산·저축 목표·반복 규칙</li>
              <li><strong>Android 자동 수집(선택 연동)</strong>: 카카오뱅크·IBK기업은행·우리은행 알림에서 추출한 거래 요약(eventId, 금액, 일자, 유형, 거래처 요약, 마스킹된 계좌번호). 하나은행 및 기타 은행은 미지원·차단. <strong>금융 알림 원문 전체 및 계좌번호 원문은 서버에 저장하지 않습니다.</strong></li>
            </ul>
          </section>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>2. 개인정보의 보유 및 파기</h2>
            <ul style={{ margin: 0, paddingLeft: 20, fontSize: 14, lineHeight: 1.7 }}>
              <li><strong>이메일 발송 로그 및 client IP</strong>: 생성 시각 기준 <strong>90일</strong> 보유 후 일 1회 자동 파기 (미가입 시도 기록 포함)</li>
              <li><strong>휴지통 거래</strong>: 삭제 시각(<code>deleted_at</code>) 기준 <strong>30일</strong> 경과 시 일 1회 자동 영구 삭제 (복구 불가)</li>
              <li><strong>회원 탈퇴</strong>: 탈퇴 시 계정 및 종속 데이터 즉시 영구 삭제 (<code>ON DELETE CASCADE</code>)</li>
              <li><strong>만료 토큰 / Refresh Token DB 파기 기간</strong>: [미확정 — 공개 전 확인 필요]</li>
              <li><strong>백업 JSON 및 스냅샷 보유·파기 기간</strong>: [미확정 — 공개 전 확인 필요]</li>
            </ul>
          </section>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>3. 외부 서비스 및 기술적 데이터 흐름</h2>
            <p style={{ margin: 0, fontSize: 13, lineHeight: 1.6 }}>
              MY-MONEY는 기술적으로 Gmail SMTP(인증 메일 발송), GitHub Pages(정적 웹 호스팅), GitHub Actions(CI/배포),
              Tailscale(사설망 HTTPS 터널), 자체 호스팅 Oracle Database를 사용합니다.
              외부 사업자별 계약상 처리위탁 관계 및 개인정보 국외 이전 국가·법적 근거는 <strong>[공개 전 확인 필요]</strong>입니다.
            </p>
          </section>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>4. 안전성 확보 조치 및 이용자 권리</h2>
            <ul style={{ margin: 0, paddingLeft: 20, fontSize: 14, lineHeight: 1.7 }}>
              <li>비밀번호 BCrypt 해싱, 인증/세션/기기 토큰 SHA-256 해시 저장</li>
              <li>이메일 인증 링크 접속 직후 URL에서 토큰 제거 및 <code>Referrer-Policy: no-referrer</code> 적용</li>
              <li>로그 내 비밀번호·토큰 원문·인증 링크 전체 미출력</li>
              <li>광고·마케팅 수신 동의 기능 미운영 (별도 수집 없음)</li>
              <li>설정 화면에서 내 정보 수정, 동의 이력 열람, JSON/CSV 백업, 회원 탈퇴 가능</li>
            </ul>
          </section>
        </Card>
      </div>
    </div>
  );
};
