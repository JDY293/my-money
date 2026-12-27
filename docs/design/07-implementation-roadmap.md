# 07. 구현 로드맵 및 API 연계 가이드

> **주의**: 본 Phase 0 문서 확정 전에는 구현을 시작하지 않는다. 기존 IndexedDB 데이터 마이그레이션은 로드맵에서 제외한다.

---

## 1. 단계별 구현 로드맵

| Phase | 목표 | 주요 산출물 | 선행 조건 |
| --- | --- | --- | --- |
| **Phase 0 (현재)** | UI/UX 재설계 및 화면 명세 확정 | `docs/design/01~07.md` | 완료 |
| **Phase 1: 백엔드·DB 기반** | Spring Boot + PostgreSQL + Flyway + 인증/사용자 격리 CRUD API | ERD 기반 `V1__init.sql`, JWT 인증, 계좌·카테고리·거래·예산·저축·반복 API, Testcontainers 통합 테스트 | Phase 0 확정 |
| **Phase 2: 디자인 시스템 & 앱 셸** | 화이트+녹색 토큰 CSS, PC 사이드바/모바일 하단 내비, SVG 아이콘 교체, `icon.png` 수정 | 공통 컴포넌트(버튼·카드·입력·테이블·모달·드로어·배지·차트) | Phase 0 확정 |
| **Phase 3: 인증·가계부 화면 전환** | 로그인/회원가입/이메일인증/비밀번호재설정 및 가계부 10개 페이지 API 연동 | 대시보드, 거래내역, 등록·수정(`importHash` 보존), 통계, 자산, 예산, 반복, 저축, 카테고리, 엑셀 가져오기(하이브리드), CSV/안전 JSON 내보내기 | Phase 1, 2 |
| **Phase 4: 금융 연동 UI & Mock Adapter** | 8개 은행 선택, 연결 계좌, 동기화 관리·이력, 재연결 화면 + `MockBankProviderAdapter` | 개발·테스트 환경용 Mock 동기화 검증(운영 환경은 `연동 준비 중` 표기) | Phase 3 |
| **Phase 5: 실제 8개 은행 API 연동** | 확정된 금융 API 기반 `BankProviderAdapter` 실구현, 자동 동기화 스케줄러, 재인증 플로우 | 8개 은행 실연동 및 장애 격리 테스트 | **금융 API 자격·계약 확정** |
| **Phase 6: QA·보안 점검·배포** | CI/CD(`.github/workflows/ci-cd.yml`), E2E·권한 격리 점검, 운영 DB 백업/복구 검증 | 공개 서비스 배포 | Phase 3~4 (또는 5) |

---

## 2. 화면 ↔ 백엔드 API 연계 매핑

| 화면 | 주요 호출 API (`/api/v1`) |
| --- | --- |
| 로그인/회원가입/인증/비밀번호 | `POST /auth/signup`, `/auth/login`, `/auth/refresh`, `/auth/logout`, `/auth/verify-email`, `/auth/forgot-password`, `/auth/reset-password` |
| 대시보드 (`/dashboard`) | `GET /dashboard?yearMonth=YYYY-MM` |
| 거래내역 (`/transactions`) | `GET /transactions`, `GET /transactions/{id}`, `DELETE /transactions/{id}`, `GET /transactions/export/csv` |
| 거래 등록·수정 (`/transactions/new`) | `POST /transactions`, `PUT /transactions/{id}` |
| 엑셀 가져오기 (`/transactions/import`) | `POST /transactions/import/preview`, `POST /transactions/import/commit` |
| 통계 (`/analytics`) | `GET /stats/monthly?yearMonth=YYYY-MM`, `GET /stats/yearly?year=YYYY` |
| 자산·계좌 (`/assets`, `/assets/:id`) | `GET /accounts`, `POST /accounts`, `PUT /accounts/{id}`, `PATCH /accounts/{id}/active` |
| 카테고리 (`/settings/categories`) | `GET /categories`, `POST /categories`, `PUT /categories/{id}`, `DELETE /categories/{id}` |
| 예산 (`/budgets`) | `GET /budgets?yearMonth=YYYY-MM`, `PUT /budgets` |
| 반복 거래 (`/recurring`) | `GET /recurring-rules`, `POST /recurring-rules`, `PATCH /recurring-rules/{id}/active`, `DELETE /recurring-rules/{id}`, `GET /recurring-occurrences/due`, `POST /recurring-occurrences/{id}/confirm`, `POST /recurring-occurrences/{id}/skip` |
| 저축 목표 (`/savings`) | `GET /savings-goals`, `POST /savings-goals`, `PUT /savings-goals/{id}`, `DELETE /savings-goals/{id}` |
| 은행·동기화 (`/banks*`) | `GET /banks`, `GET /bank-connections`, `POST /bank-connections/{id}/sync`, `GET /bank-connections/{id}/sync-logs`, `PATCH /bank-connections/{id}/auto-sync`, `POST /bank-connections/{id}/reconnect` |
| 사용자 관리 (`/settings/*`) | `GET /auth/me`, `PUT /users/me`, `PUT /users/me/password`, `GET /users/me/sessions`, `DELETE /users/me/sessions/{id}`, `GET /users/me/consents`, `PUT /users/me/consents`, `GET /users/me/export/json`, `POST /users/me/withdraw` |

---

## 3. 문서 간 일관성 체크리스트

- [x] 기존 MY-MONEY 17개 파일 및 모든 핵심 기능 누락 없이 신규 화면에 매핑됨
- [x] 인증(5), 가계부(10), 금융(6), 사용자 관리(6) 전 페이지의 목적·UI·데이터·입력·버튼·연결·PC/모바일·로딩/빈/오류 상태 정의됨
- [x] 화이트 기반 + 녹색(`#0F8A5F`) 포인트 컬러 + PC 좌측 사이드바 / 모바일 하단 내비 통일됨
- [x] 8개 은행 표시 및 계약 전 허위 연동 표시 금지 원칙 반영됨
- [x] 자동 동기화 미실행 시 정상 동기화 허위 표시 금지 원칙 반영됨
- [x] 기존 IndexedDB 데이터 마이그레이션 미포함 확인됨
- [x] 기존 애플리케이션 소스코드 미수정 상태 유지됨
