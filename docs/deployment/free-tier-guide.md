# MY-MONEY 완전 무료 배포 가이드 (월 0원)

> **비용 정책**: 모든 서비스는 **Free 플랜 전용**, **결제수단 미등록**, **유료 자동 전환 금지** 원칙으로 구성한다.

---

## 1. 무료 배포 아키텍처

| 영역 | 서비스 | 배포 주소 | 비용 | 주요 한도 및 제약 |
| --- | --- | --- | --- | --- |
| **Frontend** | GitHub Pages (Actions) | `https://jdy293.github.io/my-money/` | 0원 | 정적 파일 호스팅, 기본 HTTPS, 공개 저장소 무료 |
| **Backend** | Render Free Web Service | `https://<service>.onrender.com` | 0원 | Dockerfile 실행, **RAM 512MB**, **15분 미사용 시 절전(cold start 지연)**, Persistent Disk 미사용 |
| **Database** | Neon Free PostgreSQL | SSL 연결 URL | 0원 | 저장공간 1GB, 월 100 CU-hours, 월 5GB 전송량 한도, 유휴 자동 절전 |

> **중요**: Render Free는 15분간 요청이 없으면 인스턴스가 절전되며 첫 요청 시 재시작 지연이 발생한다.  
> **절대 금지**: 어떤 서비스에도 유료 업그레이드나 신용카드 등록을 하지 않는다.

---

## 2. 교차 도메인 쿠키 및 CORS 주의사항 (중요 위험)

- Frontend(`https://jdy293.github.io`)와 Backend(`https://<service>.onrender.com`)는 **서로 다른 사이트(cross-site)**다.
- Refresh Token을 `HttpOnly; Secure; SameSite=None` 쿠키로 내려주더라도, **Safari(ITP), Firefox ETP, Chrome 시크릿 모드 등 제3자 쿠키 차단 환경에서는 새로고침 시 세션 복구(`/api/auth/refresh`)가 차단될 수 있다.**
- **필수 설정**:
  - Backend `CORS_ALLOWED_ORIGINS`: `https://jdy293.github.io` (정확한 Origin, 와일드카드 `*` 금지, trailing slash 없음)
  - Backend `COOKIE_SECURE=true`, `COOKIE_SAME_SITE=None`
- **추후 대안(제3자 쿠키 차단 회피 필요 시)**:
  - Cloudflare Workers Free(일 10만 요청 무료) 등을 동일 사이트 API 프록시로 두는 방안이 있으나, 추가 외부 서비스 관리 부담 및 무료 한도 제약이 있으므로 **실제 배포 후 브라우저 실측 결과를 보고 별도 결정**한다.

---

## 3. GitHub 설정 (Variables / Secrets)

1. 저장소 **Settings → Pages → Build and deployment → Source**: `GitHub Actions` 선택.
2. **Settings → Secrets and variables → Actions**:
   - `VITE_API_BASE_URL` (Variable 또는 Secret): Render 백엔드 공개 API 주소 (예: `https://<service>.onrender.com/api`)
   - `RENDER_DEPLOY_HOOK_URL` (Secret): Render Web Service Deploy Hook URL (미등록 시 Render 배포 단계는 안전하게 skip)

---

## 4. Render Backend 환경변수 (Dashboard 수동 입력)

- `DB_URL`: `jdbc:postgresql://<neon-host>/<db>?sslmode=require`
- `DB_USERNAME`: Neon DB 사용자명
- `DB_PASSWORD`: Neon DB 비밀번호
- `JWT_SECRET`: 최소 32바이트 이상 랜덤 비밀키
- `CORS_ALLOWED_ORIGINS`: `https://jdy293.github.io`

---

## 5. 미구현 / 추후 결정 항목

- **이메일 발송**: 무료·카드 미등록 발송 서비스 확정 전 `EMAIL_PROVIDER_CONFIGURED=false` 유지.
- **8개 은행 자동 연동**: 금융 API 계약 확정 전 `BANK_MOCK_ENABLED=false` 유지 (`연동 준비 중` 표기).
