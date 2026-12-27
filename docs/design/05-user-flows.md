# 05. 핵심 사용자 흐름 (User Flows)

---

## 1. 회원가입 → 이메일 인증 → 첫 대시보드 진입

```mermaid
flowchart TD
    S["/signup 회원가입"] --> V["/verify-email 이메일 인증 대기"]
    V -->|메일 링크 클릭 / 토큰 검증| OK["인증 완료"]
    OK --> L["/login 로그인"]
    L -->|JWT 발급 + 기본 카테고리/계좌 시드 확인| D["/dashboard (빈 상태 온보딩)"]
    D --> C1["+ 거래 등록"]
    D --> C2["카카오뱅크 엑셀 가져오기"]
    D --> C3["은행 계좌 연동 확인 (/banks)"]
```

- 가입 직후 서버에서 기본 카테고리(수입 5개·지출 10개), 기본 계좌(3개), 기본 설정(`KRW`)을 자동 생성하므로 사용자가 빈 카테고리 상태에서 막히지 않는다.

---

## 2. 비밀번호 찾기 → 재설정 → 재로그인

```mermaid
flowchart LR
    L["/login"] --> F["/forgot-password 이메일 입력"]
    F --> M["재설정 링크 발송 안내 (공통 문구)"]
    M --> R["/reset-password 새 비밀번호"]
    R -->|기존 Refresh Token 폐기| L
```

---

## 3. 거래 등록 / 수정 / 삭제

```mermaid
flowchart TD
    TRIG["대시보드·헤더·내역의 [+ 거래 등록]"] --> FORM["유형 선택: 지출 / 수입 / 이체"]
    FORM -->|지출/수입| F1["금액·날짜·카테고리·계좌·내용·메모"]
    FORM -->|이체| F2["금액·날짜·출금계좌·입금계좌·메모"]
    F1 --> SAVE["POST /transactions"]
    F2 -->|동일 계좌 검증| SAVE
    SAVE --> REF["대시보드·내역·계좌 잔액·예산·통계 즉시 갱신"]
    REF --> EDIT["거래 클릭 → 상세 패널 → 수정 (importHash 보존) / 삭제"]
```

---

## 4. 카카오뱅크 엑셀 가져오기 (하이브리드 보안 흐름)

```mermaid
flowchart TD
    A["/transactions/import 파일 선택 + 비밀번호(선택)"] --> B["브라우저 메모리에서 복호화·파싱 (서버 미전송)"]
    B --> C["비밀번호 변수 즉시 파기"]
    C --> D["정규화 거래 행 + SHA-256 해시 → POST /import/preview"]
    D --> E["신규/중복 배지 미리보기 + 추천 카테고리 수정"]
    E --> F["신규만 선택 → POST /import/commit"]
    F --> G["결과 요약 (등록 N건 / 중복 제외 M건) → /transactions"]
```

---

## 5. 은행 계좌 연동 및 동기화 관리 (계약 확정 전·후 분기)

```mermaid
flowchart TD
    B["/banks (8개 은행 표시)"] --> CHK{"금융 API 계약 확정 여부"}
    CHK -->|계약 전: 운영| READY["연동 준비 중 배지 + 엑셀 가져오기 안내"]
    CHK -->|계약 전: 개발/테스트| MOCK["Mock 테스트 연동 → 상태 배지 확인"]
    CHK -->|계약 후: 실제| AUTH["외부 인증 → 연동 진행 중 → 연동 완료"]
    AUTH --> SYNC["/banks/sync 자동/수동 동기화"]
    MOCK --> SYNC
    SYNC --> RES{"동기화 결과"}
    RES -->|성공| LOG1["신규/중복제외 건수 + 마지막 동기화 시각 갱신"]
    RES -->|인증 만료| REC["/banks/reconnect/:id 재연결 유도"]
    RES -->|일시 오류| ERR["실패 사유 표시 + 재시도 버튼"]
```

---

## 6. 반복 거래 반영 흐름

```mermaid
flowchart LR
    R["/recurring 규칙 등록"] --> DUE["예정일 도래 시 '반영 대기' 배너 노출"]
    DUE -->|실제 거래로 반영| TX["중복 방지 키 확인 → transactions INSERT + CONFIRMED"]
    DUE -->|건너뛰기| SKIP["SKIPPED 처리 (거래 생성 없음)"]
```

---

## 7. 로그아웃 및 회원 탈퇴

```mermaid
flowchart TD
    U["사용자 메뉴 / 설정"] --> OUT["로그아웃 → Refresh Token 폐기 → 메모리 초기화 → /login"]
    U --> WD["/settings/withdraw"]
    WD --> W1["삭제 안내 + 백업 권고"]
    W1 --> W2["비밀번호 재확인 + '탈퇴합니다' 입력"]
    W2 --> W3["계정/데이터 파기 + 연동 해제 → /login"]
```
