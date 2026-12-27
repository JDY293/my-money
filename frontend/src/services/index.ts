import { createApiServices } from './api';
import { APP_ENV } from './config';
import type { ServiceContainer } from './interfaces';
import { createMockServices } from './mock';

/**
 * 서비스 컨테이너.
 * 개발 환경(import.meta.env.DEV && VITE_USE_MOCK !== 'false')에서만 Mock 서비스를 사용한다.
 * 운영 환경(import.meta.env.PROD)에서는 항상 실제 Spring Boot REST API 구현체만 사용한다.
 */
export const services: ServiceContainer = APP_ENV.useMockServices
  ? createMockServices()
  : createApiServices();
