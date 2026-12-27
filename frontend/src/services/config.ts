/**
 * 환경 설정.
 * 운영 빌드(import.meta.env.PROD)에서는 Mock 인증 및 Mock 금융 연동을 강제로 비활성화한다.
 */
export const APP_ENV = {
  isDev: import.meta.env.DEV,
  isProd: import.meta.env.PROD,
  useMockServices: import.meta.env.DEV && import.meta.env.VITE_USE_MOCK !== 'false',
  apiBaseUrl: (import.meta.env.VITE_API_BASE_URL as string | undefined) || '/api/v1',
} as const;
