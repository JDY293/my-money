# MY-MONEY Backend (Spring Boot + PostgreSQL)

## 로컬 PostgreSQL 실행 (Docker Compose)

1. 루트 디렉터리에서 `.env.example`을 `.env`로 복사하고 비밀번호를 설정합니다.
   ```powershell
   Copy-Item .env.example .env
   ```
2. PostgreSQL 컨테이너를 실행합니다.
   ```powershell
   docker compose up -d
   ```
3. 백엔드 서버를 실행합니다 (Flyway가 `V1__init.sql`을 자동 적용합니다).
   ```powershell
   cd backend
   $env:SPRING_PROFILES_ACTIVE="dev"
   $env:DB_PASSWORD="your_local_password"
   .\gradlew.bat bootRun
   ```
4. 프론트엔드 개발 서버를 실행합니다 (`/api`는 `http://localhost:8080`으로 프록시됩니다).
   ```powershell
   cd frontend
   npm run dev
   ```

> 운영 환경에서는 `SPRING_PROFILES_ACTIVE=prod`, `COOKIE_SECURE=true`, `BANK_MOCK_ENABLED=false`와 안전한 `JWT_SECRET`, `DB_PASSWORD`를 환경변수로 주입합니다.
