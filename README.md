# MY-MONEY

개인 금융 관리를 더 간편하게.  
은행 알림부터 거래 기록까지, 자동화된 개인 가계부.

[![Frontend CI](https://img.shields.io/badge/Frontend-React%2018%20%7C%20TypeScript-61DAFB?logo=react&logoColor=white)](#기술-스택)
[![Backend CI](https://img.shields.io/badge/Backend-Java%2021%20%7C%20Spring%20Boot%203.4.5-6DB33F?logo=springboot&logoColor=white)](#기술-스택)
[![Android](https://img.shields.io/badge/Android-Kotlin%20%7C%20SDK%2035-3DDC84?logo=android&logoColor=white)](#기술-스택)
[![Database](https://img.shields.io/badge/Database-Oracle%20Free-F80000?logo=oracle&logoColor=white)](#기술-스택)

MY-MONEY는 Android 은행 알림을 활용해 금융 거래를 자동 수집하고, 웹 기반 대시보드에서 거래내역과 개인 자산을 관리할 수 있도록 개발한 개인용 금융 관리 프로젝트입니다.

수동으로 거래내역을 입력하는 번거로움을 줄이고, 실제 금융 알림을 활용해 일상적인 소비 기록을 자동화하는 것이 목표입니다.

> **참고**: 공식 금융기관 API 직접 연동 서비스가 아니며, Android `NotificationListenerService`로 수신한 알림을 로컬에서 파싱해 기록합니다.

---

## 주요 기능

### 1. 은행 알림 기반 거래 자동 수집
- Android `NotificationListenerService` 활용 (Accessibility Service 미사용)
- 은행 알림 실시간 감지 및 로컬 메모리 파싱
- 입금·출금 거래 유형 자동 판별 및 거래 상태(`NORMAL` / `CANCELED` / `CORRECTED`) 구분
- 거래 금액 및 거래처 정보 추출
- **Room** 기반 로컬 대기열 관리 (`v5`, 비파괴 마이그레이션)
- **WorkManager** 기반 서버 전송 및 지수 백오프 재시도
- `eventId` 기반 중복 거래 방지 처리

### 2. 다중 은행 지원
현재 우선 지원 은행:

| 은행 | 입금·출금 자동 수집 | 카드 결제 가맹점명 추출 | Parser 상태 |
| --- | --- | --- | --- |
| **카카오뱅크** (`KAKAOBANK`) | 실기기 검증 완료 | 0.1.12 실험적 구현 (샘플 수집 중) | `UNVERIFIED` |
| **IBK기업은행** (`IBK`) | 실기기 검증 완료 | 0.1.12 실험적 구현 (샘플 수집 중) | `UNVERIFIED` |
| **우리은행** (`WOORI`) | 실기기 검증 완료 | 0.1.12 실험적 구현 (샘플 수집 중) | `UNVERIFIED` |

- 기타 5개 은행(토스뱅크, KB국민, 신한, 하나, NH농협)은 후보 Parser로 보존되어 있습니다.
- 실제 카드 알림 샘플이 충분히 확보되기 전까지 카드 가맹점명 추출은 **실험적(`UNVERIFIED`)** 상태로 유지합니다.

### 3. 개인 금융 관리
- 대시보드 (총자산, 월별 수입·지출·순수입, 최근 거래 요약)
- 거래내역 관리 (수입·지출·이체 CRUD, 날짜별 그룹화, 필터·검색)
- 계좌 관리 및 계좌 자동 매칭
- 카테고리 관리 및 사용자 수동 수정 우선 반영
- 반복 거래 관리
- 월별 예산, 카테고리·월별 소비 통계, 저축 목표
- Soft Delete 기반 거래내역 휴지통 및 복원 관리

### 4. 데이터 안정성
- Android Room 로컬 거래 대기열 (`fallbackToDestructiveMigration` 미사용)
- 서버 전송 실패 시 재시도 (`REVIEW_REQUIRED` / `REJECTED` 상태 전송 차단)
- 거래 중복 방지 및 멱등성 처리 (`eventId` UNIQUE)
- 사용자별 데이터 격리 (`user_id` 기준 조회·검증)
- 이체(`TRUE`)·미확인(`NULL`) 거래의 일반 가맹점 오분류·오학습 차단
- 기존 거래 데이터 및 사용자 수동 수정 내용 보존

### 5. 보안 및 개인정보 보호
- 은행 알림 원문을 Room DB·서버·로그에 영구 저장하지 않는 설계
- 파싱된 최소 거래 정보만 서버로 전송
- JWT Access Token + Refresh Token Rotation 및 이메일 인증 지원
- 기기 인증 토큰 Android Keystore(`AES-256-GCM`) 암호화 저장 (서버에는 SHA-256 해시만 보관)
- **Tailscale** 사설 네트워크 기반 Backend 접근 (와일드카드 `0.0.0.0` 미사용)
- 민감 금융정보의 불필요한 로그 출력 방지

---

## 시스템 아키텍처

```mermaid
flowchart LR
    A["Android 은행 알림"] --> B["NotificationListenerService"]
    B --> C["Bank Parser<br/>(로컬 메모리 파싱)"]
    C --> D["Room Local Queue<br/>(v5 / 비파괴)"]
    D --> E["WorkManager<br/>(재시도 / 중복방지)"]
    E --> F["Tailscale<br/>(사설 네트워크)"]
    F --> G["Spring Boot Backend<br/>(Java 21)"]
    G --> H["Oracle Database<br/>(Flyway)"]
    G <--> I["React Web App<br/>(GitHub Pages)"]
```

| 구성 요소 | 역할 |
| --- | --- |
| **NotificationListenerService** | 금융 앱 알림 수신 및 기본 Extra 필드 전달 |
| **Bank Parser** | 은행별 알림 형식 파싱 (원문 미저장·미로깅) |
| **Room Local Queue** | 오프라인 대기열 보존 및 `REVIEW_REQUIRED` 격리 |
| **WorkManager** | 네트워크 연결 시 안전한 비동기 전송 및 지수 백오프 재시도 |
| **Tailscale** | PC Backend와 단말 간 사설망 통신 경로 제공 |
| **Spring Boot Backend** | 인증, 중복 방지, 계좌 매칭, 거래 분류, REST API 제공 |
| **Oracle Database** | 거래·계좌·카테고리·동의·학습 규칙 영속 저장 |
| **React Web Application** | 대시보드 및 자산·거래 관리 UI (`frontend/dist`) |

---

## 기술 스택

| 영역 | 기술 |
| --- | --- |
| **Frontend** | React 18, TypeScript 5.7, Vite 6, React Router 6, Recharts, Vitest, Playwright |
| **Backend** | Java 21, Spring Boot 3.4.5, Spring Security, Spring Data JDBC, NamedParameterJdbcTemplate, Flyway, jjwt 0.12.6, Spring Mail |
| **Android** | Kotlin, Jetpack Compose, Android SDK 35 (`minSdk 26`), Room 2.6.1, WorkManager 2.10.0, OkHttp 4.12.0 |
| **Database** | Oracle AI Database Free (Flyway 마이그레이션 관리, PostgreSQL 호환 SQL 병행 유지) |
| **Infra / CI** | GitHub Actions, GitHub Pages, Tailscale |

---

## 주요 개선 사항

- 단순 수동 입력 방식에서 은행 알림 자동 수집 구조로 확장
- 카카오뱅크 중심 구조에서 IBK기업은행 및 우리은행 지원 확장
- Android 로컬 대기열(`Room v5`)과 `WorkManager` 재시도 구조 도입
- `eventId` 기반 거래 중복 방지 및 멱등성 처리 강화
- 마스킹 계좌번호 기반 은행 계좌 자동 매칭 기능 개선
- 거래 유형·이체 여부(`TRUE`/`FALSE`/`NULL`)와 상대방 식별 신뢰도 분리
- 잘못된 가맹점명·일반 카드 헤더 및 카테고리 자동 추정 방지
- `Room` 및 `Flyway` 비파괴 마이그레이션 안정성 개선
- 기존 거래 및 사용자 수동 수정 설정 보존 강화
- 실제 은행 알림 샘플을 활용한 Parser 회귀 테스트 체계 구축
- CI 단계에서 H2 단위 테스트와 격리 Oracle 23ai 마이그레이션 테스트 분리 검증

---

## 현재 개발 상태

**Current Release: Android Collector `0.1.12` (`versionCode 13`)**

- 카카오뱅크·IBK·우리은행 입출금 자동 수집 실기기 검증 완료
- 기존 로그인 및 은행 설정 유지 검증 완료
- Room 데이터베이스 `v4 → v5` 비파괴 마이그레이션 검증 완료
- 카드 결제 가맹점명 추출 기능은 `0.1.12`에 실험적 1차 구현 적용 후 실기기 검증 진행 중
- 개인 사용 목적의 제한된 운영 환경

현재 프로젝트는 개인 실사용을 중심으로 안정성을 점진적으로 개선하고 있습니다.

---

## 향후 개선 계획

- 은행별 카드 결제 가맹점명 추출 정확도 개선 (실제 알림 샘플 기반)
- Parser 오탐·누락 방지 및 안정화
- 거래처 자동 식별 정확도 개선
- 금융 데이터 백업 및 복구 체계 강화 (복원 리허설 포함)
- 소비 통계 및 개인 금융 분석 기능 개선
- 사용자 편의성과 데이터 신뢰성 향상

---

## 프로젝트 철학

MY-MONEY는 단순히 거래내역을 기록하는 가계부가 아닙니다.

금융 알림을 활용해 반복적인 입력을 줄이고, 데이터의 정확성과 안정성을 유지하면서 개인 금융 관리의 불편함을 자동화하는 것을 목표로 합니다.

자동화의 편리함만큼 중요한 것은 **데이터의 신뢰성**입니다. 확인되지 않은 거래처나 카테고리를 임의로 추측하지 않고, 실제 데이터에 기반해 점진적으로 개선하는 방향을 지향합니다.

---

## 프로젝트 구조 및 배포

- `frontend/`: React + TypeScript + Vite 웹 애플리케이션  
  GitHub Pages 배포 주소: https://jdy293.github.io/my-money/ (**정적 프론트엔드만 배포**)
- `backend/`: Spring Boot + Oracle REST API 서버 (로컬/Tailscale 사설망 실행)
- `android/`: Kotlin Android 알림 수집 앱 (`com.mymoney.collector`)
- `.github/workflows/ci-cd.yml`: Frontend CI, Backend H2 CI, 격리 Oracle CI, Integration Gate, GitHub Pages 자동 배포

### 보안 주의사항
- 비밀번호, API 키, JWT Secret, 기기 토큰, Release Keystore(`.jks`)를 Git 저장소에 커밋하지 마세요.
- 기존 데이터 보호를 위해 `flyway clean`이나 Room `fallbackToDestructiveMigration()`을 사용하지 마세요.
- 은행 알림 원문, 계좌번호, 인증 토큰을 로그에 남기지 마세요.
