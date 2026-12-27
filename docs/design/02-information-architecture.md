# 02. 정보 구조(IA) 및 네비게이션 설계

> **목표**: 기존 MY-MONEY의 모든 가계부 기능을 누락 없이 수용하면서, 인증·금융 연동·사용자 관리 영역을 자연스럽게 확장한다.

---

## 1. 전체 영역 구조 (4대 도메인)

```mermaid
flowchart TD
    ROOT["MY-MONEY 공개 서비스"]
    ROOT --> AUTH["인증 영역 (비로그인)"]
    ROOT --> LEDGER["가계부 영역 (로그인)"]
    ROOT --> BANK["금융 영역 (로그인)"]
    ROOT --> USER["사용자 관리 영역 (로그인)"]

    AUTH --> A1["/login 로그인"]
    AUTH --> A2["/signup 회원가입"]
    AUTH --> A3["/verify-email 이메일 인증"]
    AUTH --> A4["/forgot-password 비밀번호 찾기"]
    AUTH --> A5["/reset-password 비밀번호 재설정"]

    LEDGER --> L1["/dashboard 대시보드"]
    LEDGER --> L2["/transactions 거래내역"]
    LEDGER --> L3["/transactions/new 거래 등록·수정"]
    LEDGER --> L4["/transactions/import 엑셀 가져오기"]
    LEDGER --> L5["/analytics 통계"]
    LEDGER --> L6["/assets 자산 및 계좌 관리"]
    LEDGER --> L7["/budgets 예산 관리"]
    LEDGER --> L8["/recurring 반복 거래 관리"]
    LEDGER --> L9["/savings 저축 목표 관리"]
    LEDGER --> L10["/settings/categories 카테고리 관리"]

    BANK --> B1["/banks 은행 선택 및 계좌 연동"]
    BANK --> B2["/banks/connected 연결된 계좌 목록"]
    BANK --> B3["/assets/:accountId 계좌별 상세 정보"]
    BANK --> B4["/banks/sync 계좌 동기화 관리"]
    BANK --> B5["/banks/sync/history 동기화 이력"]
    BANK --> B6["/banks/reconnect/:connectionId 금융 인증 재연결"]

    USER --> U1["/settings/profile 내 정보"]
    USER --> U2["/settings/security 보안 설정"]
    USER --> U3["/settings/privacy 개인정보 및 약관 동의"]
    USER --> U4["/settings/data 데이터 내보내기·백업"]
    USER --> U5["/logout 로그아웃 액션"]
    USER --> U6["/settings/withdraw 회원 탈퇴"]
```

---

## 2. 라우팅 및 접근 제어 규칙

| 구분 | 경로 | 인증 필요 | 비로그인 접근 시 |
| --- | --- | :---: | --- |
| 인증 영역 | `/login`, `/signup`, `/forgot-password`, `/reset-password` | 불필요 | 정상 표시 (로그인 상태면 `/dashboard`로 이동) |
| 이메일 인증 | `/verify-email` | 선택(토큰 기반) | 인증 토큰 유효성 검증 후 결과 안내 |
| 가계부·금융·설정 | 위 모든 서비스 경로 | **필수** | `/login?next=<현재경로>`로 리다이렉트 |
| 루트 경로 `/` | `/` | - | 로그인 상태 → `/dashboard`, 비로그인 → `/login` |

---

## 3. 내비게이션 배치 전략

### 3.1 PC 좌측 사이드바 (240px 고정, `>= 1024px`)

```text
[MY-MONEY 로고]
──────────────────
메인
  • 대시보드             (/dashboard)
  • 거래내역             (/transactions)
  • 통계                 (/analytics)

자산 & 계획
  • 자산 및 계좌         (/assets)
  • 예산 관리            (/budgets)
  • 반복 거래            (/recurring)
  • 저축 목표            (/savings)

금융 연동
  • 계좌 연동            (/banks)
  • 연결된 계좌          (/banks/connected)
  • 동기화 관리          (/banks/sync)

설정
  • 카테고리 관리        (/settings/categories)
  • 데이터 관리          (/settings/data)
  • 내 정보 / 계정       (/settings/profile)
──────────────────
[+ 거래 등록] (Primary CTA 버튼)
[사용자 이름 · 로그아웃]
```

### 3.2 PC 상단 헤더 (64px)
- 좌측: 현재 페이지 제목 및 브레드크럼(하위 페이지일 때만 표시)
- 중앙/우측:
  - 월 선택기 (`‹ 2026년 12월 ›`) — 대시보드·거래내역·통계·예산 페이지에서만 표시
  - 동기화 상태 배지 (클릭 시 `/banks/sync` 이동)
  - 빠른 `+ 거래 등록` 버튼 (모달/드로어 또는 `/transactions/new`)
  - 사용자 아바타 메뉴 (`내 정보`, `보안 설정`, `로그아웃`)

### 3.3 모바일 하단 내비게이션 (64px + Safe Area, `< 1024px`)
기존 5개 탭의 학습된 구조를 유지하면서 확장 메뉴는 **더보기(`/more`)**로 수렴합니다.

| 순서 | 라벨 | 경로 | 역할 |
| --- | --- | --- | --- |
| 1 | 홈 | `/dashboard` | 자산 중심 대시보드 |
| 2 | 내역 | `/transactions` | 거래내역 조회·검색·엑셀 가져오기 진입 |
| 3 | 등록 | 빠른 등록 시트 / `/transactions/new` | 중앙 강조 녹색 원형 `+` 버튼 |
| 4 | 자산 | `/assets` | 계좌·저축·연결 금융기관 통합 진입 |
| 5 | 전체 | `/more` (드롭다운 시트/페이지) | 통계, 예산, 반복 거래, 저축, 은행 연동, 동기화, 카테고리, 내 정보, 보안, 데이터 관리, 로그아웃 |

---

## 4. 기존 기능 ↔ 신규 IA 1:1 매핑 검증

| 기존 위치 (`index.html`) | 기존 기능 | 신규 위치 | 누락 여부 |
| --- | --- | --- | :---: |
| 홈 탭 | 전체 자산, 월 수입/지출/순수입, 예산률, 저축률, 최근 5건 | `/dashboard` | 없음 |
| 내역 탭 | 날짜별 그룹, 검색, 필터(카테고리/계좌/기간/유형) | `/transactions` | 없음 |
| 등록 탭 | 지출/수입/이체 등록 및 수정 | `/transactions/new`, `/transactions/:id/edit` | 없음 |
| 통계 탭 | 월간/연간 요약, 저축률, 전월 대비, 도넛/막대/선 차트 | `/analytics` | 없음 |
| 통계 탭 하단 | 월간 예산 관리 | `/budgets` (대시보드 위젯 연동) | 없음 |
| 자산 탭 | 계좌 CRUD·비활성화 | `/assets`, `/assets/:accountId` | 없음 |
| 자산 탭 | 저축 목표 | `/savings` (자산 탭·대시보드 연동) | 없음 |
| 자산 탭 | 반복 거래 규칙·예정 거래 반영 | `/recurring` | 없음 |
| 설정 모달 | 카카오뱅크 엑셀 가져오기 | `/transactions/import` (내역·데이터 관리에서 진입) | 없음 |
| 설정 모달 | CSV 내보내기 | `/transactions` 상단 액션 + `/settings/data` | 없음 |
| 설정 모달 | JSON 백업·복원 | `/settings/data` (덮어쓰기 복원 금지, 안전 재설계) | 없음 |
| 설정 모달 | 카테고리 관리 | `/settings/categories` | 없음 |
| 설정 모달 | 전체 데이터 초기화 | `/settings/withdraw` (2단계 재확인, 일반 설정 분리) | 없음 |
| 전역 | PWA 설치·오프라인 정적 자산 | 전역 (`manifest.json`, `service-worker.js`) | 없음 |

---

## 5. 금융 연동 상태 표기 정책 (중요)

- 8개 은행(`카카오뱅크`, `토스뱅크`, `우리은행`, `IBK기업은행`, `하나은행`, `NH농협은행`, `신한은행`, `KB국민은행`)은 화면에 모두 표시한다.
- 단, 금융 API 계약·지원 여부가 확정되지 않은 상태에서 `연동 가능` 또는 `정상 동기화 중`으로 **허위 표시하지 않는다.**
- 환경별 구분:
  - **개발/스테이징(Mock 모드)**: `테스트 연동 (Mock)` 배지를 명확히 표시.
  - **운영(계약 확정 전)**: `연동 준비 중` 상태로 비활성화하며, 보조 수단으로 `엑셀 파일 가져오기` 안내(카카오뱅크 등).
