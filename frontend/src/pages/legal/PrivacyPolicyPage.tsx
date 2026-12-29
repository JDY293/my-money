import React, { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ArrowLeft } from 'lucide-react';
import { Badge, Button, Card } from '../../components/ui';
import { services } from '../../services';
import type { CurrentPoliciesInfo } from '../../types/domain';

const DEFAULT_CONTACT_EMAIL = 'iamjdy12@gmail.com';

export const PrivacyPolicyPage: React.FC = () => {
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
            <Link to="/terms" className="btn-link font-semibold">이용약관 보기</Link>
            <Link to="/login" className="btn-link">로그인</Link>
          </div>
        </div>

        <Card className="stack-md">
          <div className="stack-sm">
            <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
              <Badge variant="info">v1.0</Badge>
              <span className="text-muted" style={{ fontSize: 12 }}>작성일: 2026-12-29 · 시행일: 2026-12-30</span>
            </div>
            <h1 style={{ margin: 0, fontSize: 22 }}>MY-MONEY 개인정보 처리방침</h1>
            <p className="text-muted" style={{ margin: 0, fontSize: 13 }}>
              개인정보처리자: 개인 운영자 (정동윤) · 서비스 범위: 본인 및 초대 사용자 대상 제한적 베타
            </p>
            <p style={{ margin: 0, fontSize: 13 }}>
              개인정보 문의 이메일:{' '}
              <a href={`mailto:${contactEmail}`} className="text-primary-color font-semibold">
                {contactEmail}
              </a>
            </p>
          </div>

          <div className="banner banner-info" style={{ fontSize: 13 }}>
            본 문서는 실제 MY-MONEY 운영 코드 및 DB 구조 기준 v1.0 문서입니다.
            아직 확정되지 않은 외부 계약·처리 국가·법적 근거는 임의로 작성하지 않고 [미확정]으로 표시합니다.
          </div>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>1. 수집하는 개인정보 항목 및 목적</h2>
            <ul style={{ margin: 0, paddingLeft: 20, fontSize: 14, lineHeight: 1.7 }}>
              <li><strong>회원·인증</strong>: 이메일, 비밀번호(BCrypt 해시), 표시 이름, 이메일 인증 여부, 인증 토큰 해시(SHA-256), Refresh Token 해시 및 브라우저 식별자, 약관 동의 이력(append-only)</li>
              <li><strong>발송 제한 로그</strong>: 이메일 주소, 접속 IP(<code>client_ip</code>), 발송 유형·상태·시각 (60초 대기 및 시간당 발송 한도 제한 목적)</li>
              <li><strong>가계부 데이터</strong>: 계좌명·유형·은행 코드·마스킹된 계좌번호(원문 미저장)·초기 잔액, 거래 내역·금액·일자·메모·결제수단 스냅샷, 카테고리·예산·저축 목표·반복 규칙</li>
              <li><strong>Android 자동 수집(선택 연동)</strong>: 공식 금융기관 Open Banking API 연동이 아니며, 카카오뱅크·IBK기업은행·우리은행 알림을 기기에서 분석해 거래 요약(eventId, 금액, 일자, 유형, 거래처 요약, 마스킹된 계좌번호)만 전송합니다. 하나은행 및 기타 은행은 미지원·차단됩니다. <strong>원본 은행 알림 전문과 계좌번호 원문은 Backend DB에 저장하지 않습니다.</strong></li>
            </ul>
          </section>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>2. 보유 및 파기 정책 (구현 상태 구분)</h2>
            <ul style={{ margin: 0, paddingLeft: 20, fontSize: 14, lineHeight: 1.7 }}>
              <li><strong>이메일 발송 로그 및 IP</strong>: 생성 후 <strong>90일</strong> 보유 후 파기 (코드 구현 완료 / <strong>운영 스케줄러 비활성화</strong>)</li>
              <li><strong>휴지통 거래</strong>: 삭제(<code>deleted_at</code>) 후 <strong>30일</strong> 경과 시 영구 삭제 (코드 구현 완료 / <strong>운영 스케줄러 비활성화</strong>)</li>
              <li><strong>만료된 인증 토큰</strong>: 만료 후 <strong>30일</strong> 경과 시 삭제 (코드 구현 완료 / <strong>운영 스케줄러 비활성화</strong>)</li>
              <li><strong>만료·폐기된 Refresh Token</strong>: 만료·폐기 중 늦은 시각 기준 <strong>30일</strong> 경과 시 삭제 (코드 구현 완료 / <strong>운영 스케줄러 비활성화</strong>)</li>
              <li><strong>활성 Refresh Token</strong>: 세션 유효기간(14일) 동안 유지</li>
              <li><strong>동의 이력</strong>: 계정 유지 기간 동안 보존, 계정 삭제 시 함께 삭제 (<code>ON DELETE CASCADE</code>)</li>
              <li><strong>백업 데이터</strong>: 기본 30일 보존 · 마이그레이션 백업은 안정성 확인 후 최대 30일 · 복구 진행 중 백업은 복구 완료까지 보존 (수동 관리)</li>
              <li><strong>회원 탈퇴</strong>: <code>DELETE /api/users/me</code> 실행 시 계정 및 종속 데이터 즉시 영구 삭제</li>
            </ul>
          </section>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>3. 외부 서비스 이용 및 데이터 흐름</h2>
            <ul style={{ margin: 0, paddingLeft: 20, fontSize: 14, lineHeight: 1.7 }}>
              <li><strong>Google / Gmail SMTP</strong>: 수신자 이메일과 인증·재설정 메일이 SMTP로 전달됩니다. 개인 Gmail 계정 사용 가능성이 높으며 Workspace 계약/DPA 및 처리 국가는 <strong>[미확정]</strong>입니다.</li>
              <li><strong>GitHub (Pages / Actions)</strong>: 정적 Frontend 호스팅과 CI/CD에 사용됩니다. Pages 방문자의 IP 등 기술정보가 자체 처리될 수 있으며, 운영 DB 및 실제 거래 데이터는 GitHub Actions에 전달되지 않습니다. 계약 유형 및 처리 국가는 <strong>[미확정]</strong>입니다.</li>
              <li><strong>Tailscale</strong>: 기기 및 연결 메타데이터가 처리될 수 있으나, 종단 간 암호화 통신으로 <strong>실제 금융 거래 데이터 내용에는 접근할 수 없습니다.</strong> 계약 유형 및 처리 국가는 <strong>[미확정]</strong>입니다.</li>
              <li><strong>Oracle Database</strong>: 사용자 PC에 로컬 자체 호스팅되며 거래·계좌·계정 데이터가 로컬 DB에 저장됩니다.</li>
            </ul>
          </section>

          <section className="stack-sm">
            <h2 style={{ margin: 0, fontSize: 16 }}>4. 안전성 확보 조치 및 이용자 권리</h2>
            <ul style={{ margin: 0, paddingLeft: 20, fontSize: 14, lineHeight: 1.7 }}>
              <li>비밀번호 BCrypt 해싱, 인증/세션/기기 토큰 SHA-256 해시 저장</li>
              <li>이메일 인증 링크 접속 직후 URL에서 토큰 즉시 제거 및 <code>Referrer-Policy: no-referrer</code> 적용</li>
              <li>로그 내 비밀번호·토큰 원문·인증 링크 전체 미출력</li>
              <li>광고·마케팅 수신 동의 기능 미운영</li>
              <li>설정 화면에서 내 정보 수정, 동의 이력 조회, JSON/CSV 백업, 회원 탈퇴 가능</li>
            </ul>
          </section>
        </Card>
      </div>
    </div>
  );
};
