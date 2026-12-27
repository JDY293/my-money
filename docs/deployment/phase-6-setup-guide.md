# MY-MONEY Phase 6 — 무료 외부 서비스 연결 및 최초 배포 설정 가이드

> **절대 비용 정책**: 월 0원 / 초기 0원 / 결제수단 미등록 / 유료 플랜 선택 금지 / 무료 한도 초과 시 서비스 중지 허용.  
> 실제 비밀값(비밀번호, `JWT_SECRET`, Deploy Hook URL 등)은 절대로 문서·코드·Git에 기록하지 않는다.

---

## 1. 환경변수 정합성 확인 결과 (실제 코드 대조 완료)

| 환경변수 | 사용 위치 | 기본/운영 값 |
| --- | --- | --- |
| `DB_URL` | `application-prod.yml`, `render.yaml` | `jdbc:postgresql://<neon-host>/<db>?sslmode=require` (수동 입력) |
| `DB_USERNAME` | `application-prod.yml`, `render.yaml` | Neon DB 사용자명 (수동 입력) |
| `DB_PASSWORD` | `application-prod.yml`, `render.yaml` | Neon DB 비밀번호 (수동 입력) |
| `JWT_SECRET` | `application-prod.yml`, `render.yaml` | 최소 32바이트(256비트) 이상 암호학적 랜덤 문자열 (수동 입력) |
| `CORS_ALLOWED_ORIGINS` | `application-prod.yml`, `render.yaml` | `https://jdy293.github.io` (정확한 Origin, `*` 금지, 끝 `/` 없음) |
| `COOKIE_SECURE` | `application-prod.yml` | `true` 고정 |
| `COOKIE_SAME_SITE` | `application-prod.yml`, `render.yaml` | `None` (교차 도메인 쿠키 대응) |
| `BANK_MOCK_ENABLED` | `application-prod.yml`, `render.yaml` | `false` 고정 (운영 Mock 차단) |
| `EMAIL_PROVIDER_CONFIGURED` | `application-prod.yml`, `render.yaml` | `false` 고정 (무료 이메일 미확정) |
| `VITE_API_BASE_URL` | `.github/workflows/ci-cd.yml`, `frontend/src/services/config.ts` | `https://<render-service>.onrender.com/api` |
| `RENDER_DEPLOY_HOOK_URL` | `.github/workflows/ci-cd.yml` | Render Deploy Hook URL (미등록 시 Render 배포 자동 skip) |

- Flyway: `clean-disabled: true`, `validate-on-migrate: true` (운영 DB 초기화·DROP·TRUNCATE 차단).
- Health Check: `render.yaml` `healthCheckPath: /api/banks` (인증 불필요 공개 엔드포인트).

---

## 2. GitHub Secrets / Variables 구분 및 등록 위치

등록 경로: **`JDY293/my-money` → Settings → Secrets and variables → Actions**

| 이름 | 등록 유형 | 출처 | 등록 후 확인 |
| --- | --- | --- | --- |
| `VITE_API_BASE_URL` | **Variable** (권장, 공개 API URL) | Render 서비스 URL + `/api` (예: `https://my-money-backend.onrender.com/api`) | Actions → `deploy-github-pages` 빌드 시 환경변수 주입 |
| `RENDER_DEPLOY_HOOK_URL` | **Secret** (민감) | Render → 서비스 → Settings → Deploy Hook | `main` Push 후 `deploy-render-backend` step이 skip 대신 HTTP POST 성공 |

> `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `JWT_SECRET`, `CORS_ALLOWED_ORIGINS`는 GitHub가 아닌 **Render 대시보드 환경변수**에 직접 입력한다.

---

## 3. 외부 서비스 단계별 설정 절차

### 3.1 Neon Free (PostgreSQL)
1. [Neon](https://neon.tech) 가입 시 **Free 플랜만 선택**하고 **결제수단 등록을 건너뛴다.**
2. 새 프로젝트 생성 (Region: 한국과 가까운 `Singapore` 등 선택, PostgreSQL `16`).
3. **Dashboard → Connection Details**에서 다음 값을 확인한다.
   - Host, Database name, Role(`DB_USERNAME`), Password(`DB_PASSWORD`)
   - `DB_URL`은 JDBC 형식으로 변환:
     `jdbc:postgresql://<host>/<database>?sslmode=require`
4. **무료 한도 확인**: Console → **Usage**에서 저장공간(1GB), CU-hours(월 100시간), 전송량(월 5GB) 수시 확인.

### 3.2 Render Free (Spring Boot Backend)
1. [Render](https://render.com) 가입 시 **결제수단 미등록** 유지.
2. **New + → Blueprint** 또는 **Web Service**에서 `JDY293/my-money` 연결 (`render.yaml` 자동 인식).
3. 반드시 **`plan: free`** (RAM 512MB, Persistent Disk 없음)인지 확인.
4. **Environment**에 아래 5개 값 입력(`sync: false` 항목):
   - `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`
   - `JWT_SECRET`: 로컬 터미널에서 안전하게 생성 후 복사(터미널 출력 후 기록/커밋 금지)
     ```powershell
     # PowerShell 예시 (48바이트 Base64 랜덤 비밀키 생성)
     [Convert]::ToBase64String((1..48 | ForEach-Object { Get-Random -Maximum 256 }))
     ```
   - `CORS_ALLOWED_ORIGINS`: `https://jdy293.github.io`
5. 서비스 생성 완료 후 공개 URL(`https://<service>.onrender.com`)을 확인하고 `/api/banks` 응답(8개 은행 JSON)을 확인한다.
6. **Settings → Deploy Hook**에서 URL을 복사하여 GitHub Secret `RENDER_DEPLOY_HOOK_URL`에 등록한다.
7. **참고**: Render Free는 **15분 미사용 시 절전**되며 첫 요청 시 재시작 지연(수십 초)이 발생한다.

### 3.3 GitHub Pages
1. 저장소 **Settings → Pages → Build and deployment → Source**에서 **`GitHub Actions`** 선택.
2. **Settings → Actions → General → Workflow permissions**에서 기본 `Read and write` 또는 워크플로 내 `pages: write` / `id-token: write` 허용 확인(현재 `ci-cd.yml`에 명시 완료).
3. `main` Push 후 **Actions** 탭에서 `backend-ci` → `frontend-ci` → `ci-gate` → `deploy-github-pages` 통과 확인.
4. 배포 주소 접속 확인: `https://jdy293.github.io/my-money/`

---

## 4. 배포 전 최종 체크리스트

- [x] `backend-ci`, `frontend-ci` 모두 성공 후 `ci-gate` 통과 시에만 배포 실행
- [x] `main` 브랜치 Push에서만 배포 (Pull Request 배포 차단)
- [x] `RENDER_DEPLOY_HOOK_URL` 미등록 시 `deploy-render-backend` 안전하게 skip
- [x] 운영 환경 Mock 비활성화 (`BANK_MOCK_ENABLED=false`, `VITE_USE_MOCK=false`)
- [x] `CORS_ALLOWED_ORIGINS` 와일드카드(`*`) 금지
- [x] Flyway `clean-disabled: true`, 운영 DB 초기화 금지
- [x] Health Check 경로 `/api/banks` 공개 설정 확인

---

## 5. 인증 쿠키 위험 안내 (교차 사이트)

- `https://jdy293.github.io` ↔ `https://<service>.onrender.com`은 서로 다른 사이트다.
- 현재 `HttpOnly; Secure; SameSite=None`으로 설정되어 있으나, **Safari(ITP), Firefox ETP, Chrome 시크릿 모드**에서는 제3자 쿠키가 차단되어 새로고침 시 `/api/auth/refresh` 세션 복구가 실패할 수 있다.
- **최초 배포 후 실제 브라우저에서 확인 필수**:
  1. 일반 Chrome/Edge 로그인 → 새로고침 후 로그인 유지 확인
  2. 시크릿 모드 / Safari 로그인 → 새로고침 후 로그인 유지 여부 확인
- 제3자 쿠키 차단이 실제로 문제가 되면 그때 **Cloudflare Workers Free 동일 사이트 API 프록시** 도입 여부를 결정한다.
