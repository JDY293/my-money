# MY MONEY — 개인 가계부 앱 (PWA)

외부 서버나 유료 도구 없이 **HTML5, CSS3, Vanilla JavaScript, IndexedDB, PWA**만으로 구축한 오프라인 지원 개인 가계부 앱입니다.

## 실행 방법
1. 압축을 푼 `MY-MONEY` 폴더 안의 `index.html`을 브라우저(Chrome, Edge 등)에서 바로 열거나
2. 로컬 서버 / VS Code Live Server / GitHub Pages로 실행합니다.
   - 참고: Service Worker(오프라인 설치)는 `https://` 또는 `http://localhost` 환경에서 활성화됩니다.

## GitHub Pages 무료 배포 방법
1. GitHub에서 새 공개 저장소(예: `my-money`)를 생성합니다.
2. `MY-MONEY` 폴더 안의 모든 파일(`index.html`, `style.css`, `*.js`, `manifest.json`, `icons/`, `README.md`)을 업로드합니다.
3. 저장소의 **Settings → Pages**에서 Branch를 `main` / `/ (root)`로 선택하고 **Save**합니다.
4. 잠시 후 발급된 `https://<아이디>.github.io/<저장소명>/` 주소로 스마트폰에서 접속한 뒤 **홈 화면에 추가**를 누르면 앱처럼 사용할 수 있습니다.

## 주요 기능
- **홈 대시보드:** 전체 자산, 월별 수입·지출·순수입, 예산 사용률, 저축 목표 달성률, 최근 거래 5건
- **내역 관리:** 수입·지출·이체 조회, 날짜별 그룹화, 기간·카테고리·계좌·유형 필터 및 검색, 상세/수정/삭제
- **예산 및 통계:** 월간 예산 관리, 연간 수입·지출, 전월 대비 변화, 저축률, 순수 SVG 도넛·막대·선 차트(오프라인 완전 동작)
- **반복 거래 & 저축 목표:** 예정 거래 분리 및 중복 방지, 실제 거래 반영, 목표 달성률 계산
- **자산 관리:** 계좌 CRUD, 비활성화, 계좌 간 이체(자산 합계 변동 없음), 실시간 잔액 재계산
- **백업 및 복원:** JSON 전체 백업·복원, UTF-8 BOM 한글 호환 CSV 내보내기, 데이터 초기화
