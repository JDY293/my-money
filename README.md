# MY-MONEY

개인 자산·가계부 관리 서비스로, **React + TypeScript + Vite (`frontend/`)**, **Spring Boot + Oracle Database (`backend/`)**, **Kotlin Android 알림 수집 앱 (`android/`)**으로 구성되어 있습니다.

> 과거 루트에 존재하던 Vanilla JS / IndexedDB 기반 PWA 파일은 React + Spring Boot + Oracle 구조로 대체되어 Phase 10-8-2에서 정리되었습니다.

---

## 1. 주요 기능

- **자산 및 대시보드**: 총자산, 월별 수입·지출·순수입, 최근 거래 요약
- **거래내역 관리**: 수입·지출·이체 CRUD, 날짜별 그룹화, 필터/검색, `Android 알림` 출처 배지, `NORMAL` / `CANCELED` / `CORRECTED` 상태 표시 및 통계 제외(`CANCELED`)
- **계좌·카테고리·예산·통계**: 계좌 관리 및 이체, 월별 예산, 카테고리별/월별 통계, 반복 거래, 저축 목표
- **카카오뱅크 엑셀 업로드**: `frontend/src/pages/ledger/ImportKakaoBankPage.tsx` (기존 기능 유지)
- **Android 은행 앱 알림 자동 수집**: `NotificationListenerService` 기반 로컬 파싱 → Room 대기열 → WorkManager 재전송 → Tailscale 사설망 → Spring Boot Backend → Oracle DB
- **인증 및 사용자 격리**: 회원가입/로그인/이메일 인증/JWT Access Token + Refresh Token Rotation, 사용자별 데이터 격리

---

## 2. 전체 아키텍처

```text
[Android App (com.mymoney.collector)]
  NotificationListenerService -> BankParsers (로컬 메모리 파싱, 원문 미전송/미로깅)
    -> Room Queue v2 (eventId UNIQUE, MIGRATION_1_2, REVIEW_REQUIRED/REJECTED 차단)
    -> WorkManager (Exponential Backoff, 최대 8회, 401 재시도 중단)
    -> Tailscale 사설망 (100.x.x.x:18080)
          |
          v
[Backend (Spring Boot 3.4.5 / Java 21)]  <--->  [Oracle AI Database 26ai Free (FREEPDB1)]
  /api/notification-ingest/* (X-Device-Token SHA-256)    Flyway V1~V6
  /api/auth/*, /api/transactions/*, /api/dashboard/*     UK_TRANSACTIONS_EXTERNAL_ID
  /api/banks/* (KFTC Open Banking 코드는 비활성 보존)
          ^
          | (Vite Proxy: /api -> http://<TAILSCALE_IP>:18080)
[Frontend (React 18 + TypeScript + Vite)]
  로컬 Tailscale 개발 서버 / GitHub Pages 정적 배포 (frontend/dist)
```

---

## 3. 은행별 지원 및 검증 현황

| 구분 | 대상 은행 | Parser 상태 | 비고 |
| --- | --- | --- | --- |
| 우선 검증 대상 | 카카오뱅크 (`KAKAOBANK`) | `UNVERIFIED` | 실기기 1원 출금 알림 1건 종단 저장 검증 완료(추가 샘플 확보 후 `VERIFIED` 전환 예정) |
| 지원 후보 (7개) | 토스뱅크, KB국민, 신한, 우리, 하나, NH농협, IBK기업 | `UNVERIFIED` | 실제 알림 테스트 보류, 후보로 보존 |
| 금융 API (KFTC) | `KftcOpenBankingAdapter`, OAuth/Token Refresh | 비활성 보존 | 코드/엔드포인트 삭제 없이 보존(실제 금융 API 계약/인증정보 미설정) |

---

## 4. Frontend (`frontend/`)

- **기술 스택**: React 18, TypeScript, Vite 6, React Router 6, Recharts, Vitest, Playwright
- **로컬 실행**:
  ```powershell
  cd frontend
  npm install
  # Backend Proxy 대상 지정 (기본값 http://localhost:8080)
  $env:VITE_PROXY_TARGET = "http://127.0.0.1:18080"
  $env:VITE_USE_MOCK = "false"
  npm run dev
  ```
- **테스트 및 빌드**:
  ```powershell
  npm test -- --run
  npx tsc --noEmit
  npm run build
  ```

---

## 5. Backend (`backend/`)

- **기술 스택**: Java 21, Spring Boot 3.4.5, Spring Security, Spring Data JDBC, Flyway, Oracle JDBC (`ojdbc11`), PostgreSQL JDBC(호환성 유지)
- **로컬 + Tailscale 실행**:
  ```powershell
  # 사용자 환경변수 ORACLE_DB_PASSWORD 필요
  $env:SPRING_PROFILES_ACTIVE = "local,tailscale"
  $env:TAILSCALE_BIND_IP = "<PC Tailscale IPv4>"
  $env:SERVER_PORT = "18080"
  cd backend
  .\gradlew.bat bootJar --no-daemon
  java -jar build\libs\backend-0.1.0.jar
  ```
  또는 `scripts/start-local-tailscale.ps1` 스크립트를 사용합니다.
- **테스트**:
  ```powershell
  cd backend
  .\gradlew.bat test --no-daemon
  ```
  - `ORACLE_DB_PASSWORD`가 설정된 환경에서 `OracleIntegrationTest`가 실제 Oracle `FREEPDB1` 대상으로 실행됩니다.
  - 로컬 Docker가 없는 환경에서는 `PostgresTestcontainersTest`가 건너뛰어집니다.

---

## 6. Oracle Database 설정 및 환경변수

- **대상 DB**: Oracle AI Database 26ai Free / PDB `FREEPDB1` / 전용 계정 `MY_MONEY_APP`
- **마이그레이션**: Flyway (`backend/src/main/resources/db/migration/oracle/V1~V6`)
  - `V1`: 기본 15개 테이블 및 `UK_TRANSACTIONS_EXTERNAL_ID` UNIQUE 인덱스
  - `V2`: 금융기관 연동 확장
  - `V3~V5`: OAuth state, Token Refresh 잠금 및 소유권
  - `V6`: `ANDROID_NOTIFICATION` source_type 확장, `notification_pairing_codes`, `notification_devices`
- **주요 환경변수** (값은 코드/Git에 절대 기록하지 않음):
  - `ORACLE_DB_PASSWORD`: Oracle 전용 계정 비밀번호 (필수)
  - `ORACLE_DB_URL` (선택, 기본 `jdbc:oracle:thin:@//localhost:1521/FREEPDB1`)
  - `ORACLE_DB_USERNAME` (선택, 기본 `MY_MONEY_APP`)
  - `TAILSCALE_BIND_IP`: `tailscale` 프로파일 사용 시 바인딩할 Tailscale IPv4
  - `SERVER_PORT` (선택, 기본 `18080`)
  - `CORS_ALLOWED_ORIGINS` (선택, 쉼표 구분 명시적 Origin)
  - `JWT_SECRET`: 운영/공개 전환 시 32바이트 이상 난수 필수

---

## 7. Android 앱 (`android/`)

- **기술 스택**: Kotlin Native, Jetpack Compose, Room v2 (`MIGRATION_1_2`), WorkManager, OkHttp, Android Keystore (`AES-256-GCM`)
- **패키지명**: `com.mymoney.collector` (`minSdk=26`, `targetSdk=35`, `compileSdk=35`)
- **빌드 및 테스트** (JDK 21 / Android SDK 35):
  ```powershell
  cd android
  .\gradlew.bat testReleaseUnitTest --no-daemon
  .\gradlew.bat assembleRelease --no-daemon
  ```
- **기기 등록 및 사용 순서**:
  1. APK 설치 (진단 스크립트: `scripts/diagnose-android-install.ps1`)
  2. Android `알림 접근 권한` 허용 및 Tailscale 앱 연결
  3. 앱에서 PC Backend 주소(`http://<PC Tailscale IPv4>:18080`) 연결 테스트
  4. 웹 `/settings/security`에서 10분 유효 일회용 페어링 코드 발급 후 앱에서 `기기 등록`
  5. 우선 검증 대상인 `카카오뱅크` 스위치 활성화
- **보안 설계**:
  - Accessibility Service 미사용
  - 은행 알림 원문은 메모리에서만 파싱하며 Room 저장·서버 전송·로그 출력 금지
  - 기기 인증 토큰은 Android Keystore AES-256-GCM으로 암호화 저장, 서버에는 SHA-256 해시만 저장
  - `REVIEW_REQUIRED` / `REJECTED` 상태 거래는 DAO 및 `SyncWorker` 양쪽에서 서버 전송 차단

---

## 8. Tailscale 네트워크 구성

- PC와 Android가 동일 Tailnet에 연결된 사설망 통신만 사용합니다.
- `application-tailscale.yml`은 `0.0.0.0` / `::` 와일드카드 바인딩을 사용하지 않고 `TAILSCALE_BIND_IP`에만 바인딩합니다.
- Android `network_security_config.xml`은 기본적으로 HTTP(평문)를 차단하고 `localhost`, 지정 Tailscale IP, `ts.net`만 허용합니다.
- Windows 방화벽 Tailscale 제한 규칙 적용이 필요한 경우 `scripts/setup-tailscale-firewall.ps1`을 관리자 권한으로 별도 검토 후 실행합니다.

---

## 9. GitHub Actions CI/CD 및 GitHub Pages 배포

- **Workflow**: `.github/workflows/ci-cd.yml`
  - `backend-h2-ci`: Java 21 단위/H2 테스트 및 JAR 빌드
  - `backend-oracle-ci`: Oracle Free 23ai 컨테이너 기동 후 `OracleIntegrationTest` 검증
  - `frontend-ci`: Vitest, TypeScript 검사, Vite 빌드
  - `ci-gate`: 위 3개 Job 성공 시 통과
  - `deploy-github-pages`: `main` 브랜치 Push & `ci-gate` 성공 시 **`frontend/dist`**만 GitHub Pages로 배포
  - `deploy-render-backend`: `workflow_dispatch` + `deploy_render=true` 수동 승인 시에만 실행 (기본 비활성)
- **중요**: GitHub Pages(`https://jdy293.github.io/my-money/`)는 **Frontend 정적 파일만 배포**합니다. 실제 Oracle 연동 Backend는 별도 로컬/Tailscale 환경에서 실행됩니다.

---

## 10. 보안상 주의사항

- 비밀번호, API 키, JWT Secret, 기기 토큰, Release Keystore(`.jks`)를 Git 저장소에 커밋하지 마세요.
- `application.yml` / `application-local.yml`에 남아 있는 `JWT_SECRET` 개발용 기본값 fallback은 공개/운영 배포 전 반드시 제거하고 환경변수로 주입해야 합니다.
- 기존 데이터 보호를 위해 `flyway clean`이나 Room `fallbackToDestructiveMigration()`을 사용하지 마세요.
- 은행 알림 원문, 계좌번호, 인증 토큰을 로그에 남기지 마세요.
