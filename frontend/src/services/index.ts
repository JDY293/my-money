import { APP_ENV } from './config';
import type { ServiceContainer } from './interfaces';
import { createMockServices } from './mock';

/**
 * 서비스 컨테이너.
 * 개발 환경(import.meta.env.DEV)에서만 Mock 서비스를 활성화한다.
 * 운영 빌드에서는 Spring Boot REST API 어댑터를 연결해야 하며 Mock 인증/연동을 허용하지 않는다.
 */
function createProductionGuardServices(): ServiceContainer {
  const notReady = () => {
    throw new Error('백엔드 API 서버가 아직 연결되지 않았습니다. 운영 환경에서는 Mock 인증 및 연동을 사용할 수 없습니다.');
  };
  const handler: ProxyHandler<Record<string, never>> = {
    get() {
      return notReady;
    },
  };
  const guard = new Proxy({}, handler);
  return {
    isMockMode: false,
    auth: guard as unknown as ServiceContainer['auth'],
    dashboard: guard as unknown as ServiceContainer['dashboard'],
    transactions: guard as unknown as ServiceContainer['transactions'],
    accounts: guard as unknown as ServiceContainer['accounts'],
    categories: guard as unknown as ServiceContainer['categories'],
    budgets: guard as unknown as ServiceContainer['budgets'],
    statistics: guard as unknown as ServiceContainer['statistics'],
    recurring: guard as unknown as ServiceContainer['recurring'],
    savings: guard as unknown as ServiceContainer['savings'],
    banks: guard as unknown as ServiceContainer['banks'],
    sync: guard as unknown as ServiceContainer['sync'],
  };
}

export const services: ServiceContainer = APP_ENV.useMockServices
  ? createMockServices()
  : createProductionGuardServices();
