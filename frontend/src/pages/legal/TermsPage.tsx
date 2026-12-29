import React, { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ArrowLeft } from 'lucide-react';
import { Badge, Button, Card } from '../../components/ui';
import { services } from '../../services';
import type { CurrentPoliciesInfo } from '../../types/domain';

const DEFAULT_CONTACT_EMAIL = 'iamjdy12@gmail.com';

export const TermsPage: React.FC = () => {
  const navigate = useNavigate();
  const [info, setInfo] = useState<CurrentPoliciesInfo | null>(null);

  useEffect(() => {
    services.auth.getCurrentPolicies().then(setInfo).catch(() => setInfo(null));
  }, []);

  const contactEmail = info?.privacyContactConfigured
    ? info.privacyContactEmail
    : DEFAULT_CONTACT_EMAIL;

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
              <span className="text-muted" style={{ fontSize: 12 }}>작성일: 2026-12-29 · 시행일: 2026-12-30</span>
            </div>
            <h1 style={{ margin: 0, fontSize: 22 }}>MY-MONEY 서비스 이용약관</h1>
            <p className="text-muted" style={{ margin: 0, fontSize: 13 }}>
              운영 주체: 개인 운영자 (정동윤) · 서비스 범위: 본인 및 초대 사용자 대상 제한적 베타
            </p>
            <p style={{ margin: 0, fontSize: 13 }}>
              문의 이메일:{' '}
              <a href={`mailto:${contactEmail}`} className="text-primary-color font-semibold">
                {contactEmail}
              </a>
            </p>
          </div>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>제1조 (목적 및 서비스 범위)</h2>
            <p style={{ margin: 0, fontSize: 14, lineHeight: 1.7 }}>
              본 약관은 개인 운영자(정동윤)가 본인 및 초대 사용자를 대상으로 제공하는 MY-MONEY <strong>제한적 베타 서비스</strong>의
              이용 조건과 절차를 규정하며, 무중단·무오류 작동을 보장하지 않습니다. Frontend는 GitHub Pages, Backend API는
              사용자 PC의 로컬 Oracle DB 및 Tailscale 사설망을 통해 제공됩니다.
            </p>
          </section>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>제2조 (은행 연동 및 알림 자동 수집 안내)</h2>
            <ul style={{ margin: 0, paddingLeft: 20, fontSize: 14, lineHeight: 1.7 }}>
              <li>본 서비스는 <strong>공식 금융기관 Open Banking API 기반 계좌 조회 서비스가 아닙니다.</strong></li>
              <li>Android 은행 앱 알림을 기기에서 분석해 거래 정보를 수집하는 방식입니다.</li>
              <li>지원 은행: <strong>카카오뱅크, IBK기업은행, 우리은행</strong> / 미지원 은행: <strong>하나은행</strong> 및 그 외 은행</li>
              <li>원본 알림 전문과 계좌번호 원문은 서버 DB에 저장하지 않습니다.</li>
              <li>은행 알림 누락·지연·형식 변경·분석 오류 가능성이 존재하며, <strong>금융기관의 공식 거래 원장을 대체하지 않습니다.</strong></li>
              <li>이용자는 수집된 내역을 실제 금융기관 거래 내역과 대조하여 확인할 의무가 있습니다.</li>
            </ul>
          </section>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>제3조 (회원가입, 이메일 인증 및 재동의 예외)</h2>
            <ul style={{ margin: 0, paddingLeft: 20, fontSize: 14, lineHeight: 1.7 }}>
              <li>신규 가입자는 서비스 이용약관(v1.0) 동의 및 개인정보 처리방침(v1.0) 확인이 필수이며, 이메일 인증(24시간) 완료 전까지 로그인 및 세션 갱신이 제한됩니다.</li>
              <li>기존 회원은 신규 약관(v1.0) 재동의 완료 전까지 일반 금융 API 이용이 차단됩니다.</li>
              <li><strong>예외</strong>: 재동의 대기 중에도 기존에 연결된 Android 기기의 은행 알림 자동 수집 및 서버 전송은 허용되며, 재동의 완료 후 일반 기능을 정상 이용할 수 있습니다.</li>
            </ul>
          </section>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>제4조 (보유·파기 정책 및 회원 탈퇴)</h2>
            <ul style={{ margin: 0, paddingLeft: 20, fontSize: 14, lineHeight: 1.7 }}>
              <li>이메일 발송 로그·IP(90일), 휴지통 거래(30일), 만료 인증 토큰(30일), 만료·폐기 Refresh Token(만료·폐기 중 늦은 시각 기준 30일) 자동 정리 기능은 구현되어 있으나 현재 운영 스케줄러는 비활성화 상태입니다.</li>
              <li>백업은 기본 30일 보존(마이그레이션 백업 최대 30일, 복구 중 백업은 복구 완료까지)을 원칙으로 합니다.</li>
              <li>동의 이력은 계정 유지 기간 동안 보존되며 회원 탈퇴 시 계정 및 종속 데이터가 즉시 영구 삭제됩니다.</li>
            </ul>
          </section>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>제5조 (손해배상, 분쟁 해결 및 문의)</h2>
            <ul style={{ margin: 0, paddingLeft: 20, fontSize: 14, lineHeight: 1.7 }}>
              <li>운영자 또는 이용자가 본 약관이나 관련 법령을 위반하여 발생한 손해는 귀책사유와 관련 법령에 따라 배상합니다.</li>
              <li>운영자의 고의 또는 과실에 따른 법적 책임은 유지되며, 이용자 귀책사유로 발생한 손해는 관련 법령에 따라 판단합니다.</li>
              <li>천재지변, 통신 장애, 외부 서비스 장애 등 합리적으로 통제하기 어려운 사유로 인한 장애는 관련 법령과 귀책 여부에 따라 책임을 판단합니다.</li>
              <li>법률상 면제할 수 없는 책임은 면제하지 않으며, 개인정보 보호법 등 강행규정상 이용자 권리를 제한하지 않습니다.</li>
              <li><strong>준거법 및 분쟁 해결</strong>: 대한민국 법률을 적용하며, 분쟁 발생 시 우선 성실하게 협의하고 협의 불성립 시 관련 법령에 따른 관할 대한민국 법원에서 해결합니다(이용자의 재판청구권 및 관할 관련 강행규정 제한 금지).</li>
              <li>서비스 이용 및 개인정보 관련 문의: <strong>{contactEmail}</strong></li>
            </ul>
          </section>
        </Card>
      </div>
    </div>
  );
};
