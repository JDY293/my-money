# 01. 기존 기능 인벤토리 및 공개 서비스 적합성 평가

> **문서 기준**: `C:\dev\my-money` (`https://github.com/JDY293/my-money.git`, `main` 브랜치, 커밋 `eeedb31`) 실제 소스코드 전수 분석 기반  
> **전환 정책**: 기존 IndexedDB 데이터 → 서버 DB 이전은 요구사항에서 제외. 기존 핵심 기능은 제거하지 않고 공개 서비스에 맞게 재설계한다.

---

## 1. 분석한 기존 파일 목록

| 파일 | 크기 | 역할 요약 |
| --- | ---: | --- |
| `index.html` | 15,052 B | 5개 뷰(홈·내역·등록·통계·자산), 하단 내비, 설정·공통 모달 마크업, 전역 스크립트 순차 로드 |
| `style.css` | 12,915 B | `max-width: 480px` 모바일 전용 스타일, Toss 블루(`#3182F6`) 중심 토큰, 다크 히어로 카드 |
| `db.js` | 4,945 B | `window.MMDB` — IndexedDB(`MY_MONEY_DB` v1) 8개 Store 생성·CRUD·초기화·시드 |
| `assets.js` | 2,675 B | `window.MMAssets` — 계좌별 실시간 잔액 재계산, 활성 계좌 순자산 합계, 계좌 목록 렌더링 |
| `transaction.js` | 5,855 B | `window.MMTx` — 홈 최근 5건, 내역 날짜별 그룹화, 기간·카테고리·계좌·유형·검색 필터 |
| `budget.js` | 2,067 B | `window.MMBudget` — 월간 전체 예산(`categoryId: 'ALL'`) 사용률·잔여액·초과 경고 |
| `statistics.js` | 7,109 B | `window.MMStats` — 월간·연간 요약, 전월 대비, 저축률, 순수 SVG 도넛·막대·선 차트 |
| `recurring.js` | 3,273 B | `window.MMRecurring` — 반복 주기 계산(`daily`/`weekly`/`monthly`/`yearly`), 예정 거래 추출 |
| `savings.js` | 2,392 B | `window.MMSavings` — 저축 목표 합산·개별 달성률 및 목록 렌더링 |
| `backup.js` | 2,793 B | `window.MMBackup` — JSON 전체 백업·복원, UTF-8 BOM 한글 호환 CSV 내보내기 |
| `import-kakaobank.js` | 35,968 B | `window.MMKakaoImport` — 카카오뱅크 `.xlsx` 브라우저 내 복호화·파싱·중복 판별·일괄 등록 |
| `app.js` | 27,156 B | `window.MM` — 탭 전환, 모달/폼 이벤트, 거래/계좌/예산/저축/반복/카테고리 CRUD, SW 등록 |
| `manifest.json` | 572 B | PWA 매니페스트 (`MY MONEY`, `standalone`, `icon.png` 600×600) |
| `service-worker.js` | 1,056 B | `my-money-v4` 캐시, 16개 리소스 선캐싱, Cache First + `./index.html` 폴백 |
| `README.md` | 1,937 B | 실행 방법, GitHub Pages 수동 배포 안내, 기능 요약 |
| `icon.png` | 15,292 B | 앱 아이콘 이미지 |
| `icon.svg` | 320 B | `#3182F6` 배경의 `₩` 심볼 벡터 아이콘 |

---

## 2. 기존 데이터 구조 요약 (`db.js`)

- 저장소: 브라우저 로컬 IndexedDB (`MY_MONEY_DB`, 버전 `1`), **보조 인덱스(`createIndex`) 없음**
- Object Store 8개 (모두 `keyPath: 'id'`):
  - `transactions`, `categories`, `accounts`, `budgets`, `recurring`, `recurringOccurrences`, `savingsGoals`, `settings`
- 기본 시드:
  - 수입 카테고리 5개: `월급`, `부수입`, `용돈`, `금융수익`, `기타`
  - 지출 카테고리 10개: `식비`, `카페·간식`, `교통`, `쇼핑`, `주거·통신`, `생활용품`, `의료·건강`, `문화·여가`, `경조사`, `기타`
  - 기본 계좌 3개: `현금`, `입출금 통장`, `저축·예금` (초기 잔액 `0`, `isActive: true`)
  - 기본 설정: `{ id: 'main', currency: 'KRW', theme: 'light', version: '1.0.0' }`

---

## 3. 기존 기능 전체 목록 및 신규 UI 배치 매핑

| ID | 기존 기능 | 근거 파일 | 기존 동작 방식 | 공개 서비스 적합성 | 신규 UI 배치 | 재설계 방향 |
| --- | --- | --- | --- | --- | --- | --- |
| F-01 | 홈 대시보드 | `index.html`, `assets.js`, `transaction.js`, `budget.js`, `savings.js`, `statistics.js` | 전체 자산, 월 수입·지출·순수입, 예산률, 저축률, 최근 5건 표시 | 유지 (확장) | `/dashboard` | 자산 중심 2~3단 위계 대시보드. 월별 자산 변화 차트, 연결 금융기관 상태, 마지막 동기화 시각 추가 |
| F-02 | 거래내역 조회 | `transaction.js` | 날짜별 그룹화, 검색어(제목·메모), 카테고리/계좌/기간/유형 필터 | 유지 (확장) | `/transactions` | PC는 필터 바 + 데이터 테이블, 모바일은 필터 시트 + 날짜 그룹 카드 리스트. 서버 페이지네이션 적용 |
| F-03 | 수입 등록 | `app.js` (`tx-form`) | 유형=`income`, 금액(콤마 포맷), 날짜, 카테고리, 입금 계좌, 내용, 메모 | 유지 | `/transactions/new` 및 빠른 등록 드로어/모달 | 기존 폼 항목 유지 + 저장 후 대시보드/내역 즉시 반영 |
| F-04 | 지출 등록 | `app.js` (`tx-form`) | 유형=`expense`, 금액, 날짜, 카테고리, 출금 계좌, 내용, 메모 | 유지 | `/transactions/new` 및 빠른 등록 드로어/모달 | 기존과 동일, PC에서는 단축키/헤더 CTA로 즉시 호출 |
| F-05 | 계좌 이체 | `app.js` (`tx-form`), `assets.js` | 유형=`transfer`, 출금/입금 계좌(동일 계좌 차단), 순자산 변동 없음 | 유지 | `/transactions/new` (이체 탭) | 동일 계좌 검증 유지, 서버 트랜잭션으로 정합성 보장 |
| F-06 | 거래 수정 및 삭제 | `app.js` (`openTxDetail`, `startEditTx`, `deleteTx`) | 상세 모달 → 수정 폼 전환 / 삭제 시 `confirm` 후 즉시 재계산 | 유지 (결함 수정) | `/transactions/:id` 상세 패널 & `/transactions/:id/edit` | **결함 수정**: 수정 시 `importSource`/`importHash`/`externalTxId` 보존 |
| F-07 | 계좌 관리 | `assets.js`, `app.js` (`openAccountModal`, `toggleAccountActive`) | 계좌 추가·수정·활성/비활성화, 초기 잔액 + 거래 합산 실시간 잔액 | 유지 (확장) | `/assets` | 수동 계좌와 은행 연동 계좌(배지 구분)를 통합 표시. 계좌별 상세 페이지(`/assets/:id`) 추가 |
| F-08 | 카테고리 관리 | `app.js` (`openCategoryModal`, `deleteCategory`) | 수입/지출 카테고리 추가·삭제(삭제 시 기존 거래는 `미분류`) | 유지 (확장) | `/settings/categories` | 독립 페이지로 승격(모달 한계 해소). 색상 선택, 이름 수정, 기본/사용자 구분 추가 |
| F-09 | 월간 예산 | `budget.js`, `app.js` (`openBudgetModal`) | 월간 전체 예산(`ALL`) 단일 설정, 사용률·잔여액·초과 경고 | 유지 (확장) | `/budgets` | 전체 예산 유지 + 카테고리별 예산 확장 가능한 구조로 설계 |
| F-10 | 월간 및 연간 통계 | `statistics.js` | 월간 요약, 저축률, 전월 대비, 연간 수입·지출, SVG 도넛·막대·선 차트 | 유지 (확장) | `/analytics` | 기간 선택(월/분기/연), 반응형 SVG/차트 컴포넌트, 자산 추이 차트 연계 |
| F-11 | 반복 거래 | `recurring.js`, `app.js` (`openRecurringModal`, `confirmRecurringOccurrence`) | 규칙(일/주/월/년) CRUD, 중지/재개, `recurringOccurrences` 기반 중복 방지 후 실제 거래 반영 | 유지 | `/recurring` | 예정 거래 배너 상단 배치, 건너뛰기(`SKIPPED`) 상태 추가 |
| F-12 | 저축 목표 | `savings.js`, `app.js` (`openSavingsModal`, `deleteSavings`) | 목표명·목표액·현재액·달성 예정일 CRUD, 달성률 표시 | 유지 | `/savings` | 독립 페이지 또는 자산 하위 탭. 대시보드 진행률 위젯과 연동 |
| F-13 | 카카오뱅크 엑셀 가져오기 | `import-kakaobank.js` | 브라우저 내 OLE2/AES-CBC 복호화 → ZIP 해제 → 헤더 매핑 → 키워드 카테고리 추천 → 해시 중복 판별 → 미리보기·일괄 저장 | 유지 (하이브리드) | `/transactions/import` | **비밀번호·원본 파일 미전송 원칙 유지**: 브라우저 복호화 후 정규화된 행만 서버 중복 확인(`/import/preview`) 및 저장(`/import/commit`) |
| F-14 | CSV 내보내기 | `backup.js` (`exportCSV`) | UTF-8 BOM 한글 호환 CSV 다운로드 (날짜·유형·카테고리·내용·금액·계좌·입금계좌·메모) | 유지 (서버 전환) | `/transactions` 상단 액션 & `/settings/data` | 기존 `backup.js` CRLF 문법 오류 회피 겸, 서버 스트림 다운로드(`/transactions/export/csv`)로 전환 |
| F-15 | JSON 백업 및 복원 | `backup.js` (`exportJSON`, `importJSON`) | 8개 Store 전체 JSON 다운로드 / `clearAll()` 전체 덮어쓰기 복원 | **재설계 필요** | `/settings/data` | **중요 변경**: 레거시 IndexedDB 이전은 제외. 공개 서비스에서는 **내 데이터 JSON 내보내기(개인 백업/이동권)**는 유지하되, **전체 덮어쓰기 복원은 금지**하고 제한적 추가 가져오기(스키마 검증 + 사용자 본인 ID 강제 + 중복 skip) 방식으로 재설계 |
| F-16 | 전체 데이터 초기화 | `app.js` (`btn-reset-all-data`) | `confirm` 후 로컬 IndexedDB 8개 Store 전체 삭제 및 기본값 재시드 | **정책 제한** | `/settings/account` (회원 탈퇴/초기화 요청 분리) | 공개 서비스에서 실수 한 번으로 서버 DB가 초기화되지 않도록 일반 설정에서 분리. 본인 비밀번호 재확인 + 명시적 문구 입력(2단계 확인) 필수 |
| F-17 | PWA 기본 기능 | `manifest.json`, `service-worker.js`, `index.html` | 앱 설치(`standalone`), 정적 리소스 오프라인 캐싱 | 유지 (보완) | 전역 | `icon-600.png` → `icon.png` 불일치 수정. **API 응답(`/api/*`)은 민감 금융정보 보호를 위해 SW 캐싱 금지** |

---

## 4. 확인된 기존 코드 결함 및 처리 여부

| 결함 | 위치 | 영향 | 공개 서비스 전환 시 처리 |
| --- | --- | --- | --- |
| `csvContent` 문자열 내 raw CRLF(`0x0D 0x0A`) | `backup.js:68-69` | JS `SyntaxError`로 `window.MMBackup` 로드 실패 가능 | CSV/JSON 내보내기를 서버 API로 대체하면 해당 레거시 코드 폐기(프론트 유지 시 반드시 수정) |
| 거래 수정 시 `importSource`/`importHash` 누락 | `app.js:446-461` | 카카오뱅크 가져오기 거래 수정 시 중복 방지 깨짐 | **필수 수정** — 신규 백엔드 `PUT /transactions/{id}`에서 출처·해시 보존 |
| 존재하지 않는 `icon-600.png` 참조 | `index.html:10-11` | 파비콘/애플 터치 아이콘 404 | **필수 수정** — 실제 파일(`icon.png`)로 통일 |
| 단순 32비트 해시(`kb_<base36>_<len>`) | `import-kakaobank.js:574-581` | 대량 거래 시 해시 충돌 가능성 | 신규 가져오기 파이프라인에서 **SHA-256**으로 교체 |
| IndexedDB 보조 인덱스 부재 | `db.js` | 거래 증가 시 전체 메모리 순회 성능 저하 | PostgreSQL 복합 인덱스 및 서버 페이지네이션으로 근본 해소 |
| `.github/workflows/` 및 자동화 테스트 부재 | 저장소 루트 | 검증 없는 수동 업로드 위험 | Phase 1에서 CI/CD 파이프라인 신설 |

---

## 5. 기존 디자인 시스템 분석 (`style.css`, `icon.svg`)

- 레이아웃: `#app`이 `max-width: 480px`로 고정되어 PC에서도 중앙 좁은 컬럼으로만 표시됨.
- 컬러: 배경 `#F4F6F9`, 표면 `#FFFFFF`, 텍스트 `#191F28`, 보조 텍스트 `#6B7684`, 주요 색상 `#3182F6`(블루), 수입 `#0F9D58`, 지출 `#E53935`.
- 아이콘: 하단 내비게이션에 OS별 렌더링 편차가 큰 이모지(`🏠`, `📋`, `📊`, `💼`) 사용.
- 결론: **화이트 기반 + 녹색 계열 포인트 컬러 + PC 사이드바 / 모바일 하단 내비 + 일관된 SVG 아이콘**으로 전면 리디자인한다.
