/**
 * 환경 설정.
 * 기본값은 실제 Spring Boot REST API 연결이다.
 * 개발 환경에서 Mock이 필요할 경우 VITE_USE_MOCK=true를 명시한다.
 * 운영 빌드(import.meta.env.PROD)에서는 Mock을 강제로 비활성화한다.
 */
export const APP_ENV = {
  isDev: import.meta.env.DEV,
  isProd: import.meta.env.PROD,
  useMockServices: import.meta.env.DEV && import.meta.env.VITE_USE_MOCK === 'true',
  apiBaseUrl: (import.meta.env.VITE_API_BASE_URL as string | undefined) || '/api',
} as const;
