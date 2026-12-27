# MY-MONEY 완전 무료 배포 가이드 (월 0원)

> **비용 정책**: 모든 서비스는 **Free 플랜 전용**, **결제수단 미등록**, **유료 자동 전환 금지** 원칙으로 구성한다.

---

## 1. 무료 배포 아키텍처

| 영역 | 서비스 | 비용 | 주요 한도 및 제약 |
| --- | --- | --- | --- |
| **Frontend** | Cloudflare Pages Free | 0원 | 정적 파일 호스팅, 기본 `*.pages.dev` HTTPS 도메인, 월 500회 빌드 제한 |
| **Backend** | Render Free Web Service | 0원 | Dockerfile 실행, **RAM 512MB**, **15분 미사용 시 절전(cold start 지연 수십 초)**, Persistent Disk 미사용 |
| **Database** | Neon Free PostgreSQL | 0원 | 프로젝트당 저장공간 한도, 월 CU-hours 및 네트워크 전송량 한도, 유휴 시 자동 절전(scale-to-zero) |

> **중요**: Render Free는 15분간 요청이 없으면 인스턴스가 절전되며 첫 요청 시 재시작 지연이 발생한다.  
> **절대 금지**: 어떤 서비스에도 유료 업그레이드나 신용카드 등록을 하지 않는다. 무료 한도 초과 시 서비스가 일시 중지되도록 둔다.

---

## 2. 필요한 GitHub Secrets

저장소 **Settings → Secrets and variables → Actions**에 아래 값을 등록한다. (미등록 시 CI만 통과하고 배포 단계는 안전하게 건너뛴다.)

| Secret 이름 | 용도 |
| --- | --- |
| `CLOUDFLARE_API_TOKEN` | Cloudflare Pages 배포 토큰 (`Cloudflare Pages: Edit` 권한) |
| `CLOUDFLARE_ACCOUNT_ID` | Cloudflare 계정 ID |
| `CF_PAGES_PROJECT` | Cloudflare Pages 프로젝트 이름 |
| `VITE_API_BASE_URL` | Render 백엔드 공개 API 주소 (예: `https://<서비스명>.onrender.com/api`) |
| `RENDER_DEPLOY_HOOK_URL` | Render Web Service Deploy Hook URL (`autoDeploy: false` 기준 CI 통과 후에만 호출) |

---

## 3. Render Backend 환경변수 (Dashboard 수동 입력)

`render.yaml`에서 `sync: false`로 지정된 값은 Render 대시보드에서 직접 입력한다.

- `DB_URL`: Neon Free SSL 연결 문자열 (`jdbc:postgresql://<host>/<db>?sslmode=require`)
- `DB_USERNAME`: Neon DB 사용자명
- `DB_PASSWORD`: Neon DB 비밀번호
- `JWT_SECRET`: 최소 32바이트 이상 랜덤 비밀키
- `CORS_ALLOWED_ORIGINS`: Cloudflare Pages 운영 주소 (예: `https://<project>.pages.dev`, 와일드카드 `*` 금지)

---

## 4. 사용자가 직접 해야 하는 작업

1. **Neon Free**: 계정 생성 → 프로젝트/DB 생성 → SSL 연결 정보 확보 (결제수단 미등록).
2. **Render Free**: `JDY293/my-money` 연결 → `render.yaml`(Free 플랜, Docker) 생성 → 위 환경변수 입력 → Deploy Hook URL 복사.
3. **Cloudflare Pages Free**: 프로젝트 생성 → GitHub Secrets 등록 (`CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID`, `CF_PAGES_PROJECT`, `VITE_API_BASE_URL`).
4. **이메일 발송**: 현재 **미구현**. 무료 한도·결제수단 무등록 조건을 충족하는 발송 Provider를 추후 확정하기 전까지 운영 환경에서는 `EMAIL_PROVIDER_CONFIGURED=false`를 유지한다.
5. **8개 은행 자동 연동**: 금융 API 계약 확정 전까지 `BANK_MOCK_ENABLED=false`로 운영(`연동 준비 중` 표기).
