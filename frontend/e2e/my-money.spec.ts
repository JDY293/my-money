import { test, expect } from '@playwright/test';

const TEST_EMAIL = `e2e79_${Date.now()}@example.com`;
const TEST_PASSWORD = `E2ePass!${Date.now().toString().slice(-6)}`;
const TEST_DISPLAY_NAME = 'E2E테스터';
const TEST_ACCOUNT_NAME = 'E2E 숨김 테스트 통장';
const TEST_TX_TITLE = 'E2E 스타벅스 테스트';

test.describe.serial('MY-MONEY Phase 7-9 Real Oracle E2E', () => {
  let accessToken = '';
  let createdAccountId = '';
  let createdTxId = '';

  test.beforeAll(async ({ request }) => {
    // Sign up temporary isolated test user
    const signup = await request.post('/api/auth/signup', {
      data: {
        displayName: TEST_DISPLAY_NAME,
        email: TEST_EMAIL,
        password: TEST_PASSWORD,
      },
    });
    expect(signup.ok()).toBeTruthy();

    // Login via API to seed one account and one transaction for E2E flow
    const login = await request.post('/api/auth/login', {
      data: { email: TEST_EMAIL, password: TEST_PASSWORD, deviceLabel: 'PlaywrightE2E' },
    });
    expect(login.ok()).toBeTruthy();
    const loginBody = await login.json();
    accessToken = loginBody.accessToken;

    const authHeaders = { Authorization: `Bearer ${accessToken}` };

    const accRes = await request.post('/api/accounts', {
      headers: authHeaders,
      data: { name: TEST_ACCOUNT_NAME, accountType: '입출금 통장', initialBalance: 300000 },
    });
    expect(accRes.ok()).toBeTruthy();
    const accBody = await accRes.json();
    createdAccountId = accBody.id;

    const catsRes = await request.get('/api/categories', { headers: authHeaders });
    expect(catsRes.ok()).toBeTruthy();
    const cats = await catsRes.json();
    const expenseCat = cats.find((c: { txType: string }) => c.txType === 'EXPENSE');
    expect(expenseCat).toBeTruthy();

    const today = new Date().toISOString().slice(0, 10);
    const txRes = await request.post('/api/transactions', {
      headers: authHeaders,
      data: {
        txType: 'EXPENSE',
        amount: 6500,
        txDate: today,
        categoryId: expenseCat.id,
        accountId: createdAccountId,
        title: TEST_TX_TITLE,
        memo: 'E2E 초기 메모',
        sourceType: 'MANUAL',
      },
    });
    expect(txRes.ok()).toBeTruthy();
    const txBody = await txRes.json();
    createdTxId = txBody.id;
    expect(txBody.txStatus).toBe('NORMAL');
    expect(txBody.originalTxId).toBeNull();
  });

  test.afterAll(async ({ request }) => {
    if (!accessToken) return;
    // Clean up temporary E2E user via API
    await request.delete('/api/users/me', {
      headers: { Authorization: `Bearer ${accessToken}` },
      data: { password: TEST_PASSWORD },
    });
  });

  test('executes all 13 user flows against real Oracle backend', async ({ page }) => {
    const consoleErrors: string[] = [];
    page.on('console', (msg) => {
      if (msg.type() === 'error') consoleErrors.push(msg.text());
    });

    // 1. 로그인 페이지 접근
    await page.goto('/login');
    await expect(page.getByRole('heading', { name: '로그인' })).toBeVisible();

    // 2. 테스트 계정 로그인
    await page.locator('#login-email').fill(TEST_EMAIL);
    await page.locator('#login-password').fill(TEST_PASSWORD);
    await page.getByRole('button', { name: '로그인', exact: true }).click();

    // 3. 대시보드 표시
    await page.waitForURL('**/dashboard');
    await expect(page.getByRole('heading', { name: '대시보드' })).toBeVisible();

    // 4. 자산 페이지 접근
    await page.locator('aside').getByRole('link', { name: '자산 및 계좌' }).click();
    await page.waitForURL('**/assets');
    await expect(page.getByText(TEST_ACCOUNT_NAME)).toBeVisible();

    // 5. 계좌 숨기기
    const accountCard = page.locator('.card', { hasText: TEST_ACCOUNT_NAME });
    await accountCard.getByRole('button', { name: '숨기기' }).click();
    await expect(page.getByRole('button', { name: /숨김 계좌 보기/ })).toBeVisible();

    // 6. 숨긴 계좌 표시
    await page.getByRole('button', { name: /숨김 계좌 보기/ }).click();
    await expect(page.getByText(TEST_ACCOUNT_NAME)).toBeVisible();
    await expect(page.locator('.card', { hasText: TEST_ACCOUNT_NAME }).getByText('숨김', { exact: true })).toBeVisible();
    // 다시 표시 상태로 복구
    await page.locator('.card', { hasText: TEST_ACCOUNT_NAME }).getByRole('button', { name: '표시', exact: true }).click();
    await expect(page.getByText(TEST_ACCOUNT_NAME)).toBeVisible();

    // 7. 거래내역 조회
    await page.locator('aside').getByRole('link', { name: '거래내역' }).click();
    await page.waitForURL('**/transactions');
    const txRow = page.getByRole('table').locator('tbody tr', { hasText: TEST_TX_TITLE }).first();
    await expect(txRow).toBeVisible();

    // 8. 거래내역 상세 확인
    await txRow.click();
    const drawer = page.locator('[role="dialog"]', { hasText: '거래 상세 정보' });
    await expect(drawer).toBeVisible();
    await expect(drawer.getByText(TEST_TX_TITLE)).toBeVisible();
    await expect(drawer.getByText('정상')).toBeVisible();

    // 9. 카테고리 수정
    await drawer.getByRole('button', { name: '수정하기' }).click();
    await page.waitForURL(`**/transactions/${createdTxId}/edit`);
    const catSelect = page.locator('#tx-category');
    await expect(catSelect).toBeVisible();
    const options = await catSelect.locator('option').all();
    if (options.length >= 2) {
      const targetValue = await options[1].getAttribute('value');
      if (targetValue) {
        await catSelect.selectOption(targetValue);
      }
    }
    await page.getByRole('button', { name: '수정 완료' }).click();
    await page.waitForURL('**/transactions');

    // 10. 수정 상태 USER 표시 확인 ('직접 수정')
    await page.getByRole('table').locator('tbody tr', { hasText: TEST_TX_TITLE }).first().click();
    const drawerAfter = page.locator('[role="dialog"]', { hasText: '거래 상세 정보' });
    await expect(drawerAfter).toBeVisible();
    await expect(drawerAfter.getByText('직접 수정')).toBeVisible();
    await drawerAfter.getByRole('button', { name: '닫기' }).click();

    // 11. 은행 연결 페이지 접근
    await page.locator('aside').getByRole('link', { name: '계좌 연동' }).click();
    await page.waitForURL('**/banks');
    await expect(page.getByText('카카오뱅크', { exact: true })).toBeVisible();
    await expect(page.getByText('토스뱅크', { exact: true })).toBeVisible();

    // 12. 새로고침 후 로그인 상태 유지 (HttpOnly Refresh Cookie 복구)
    await page.reload();
    await expect(page).toHaveURL(/\/banks$/);
    await expect(page.getByText('카카오뱅크', { exact: true })).toBeVisible();

    // 13. 로그아웃
    page.once('dialog', (dialog) => dialog.accept());
    await page.locator('aside').getByRole('button', { name: /로그아웃/ }).click();
    await page.waitForURL('**/login');
    await expect(page.getByRole('heading', { name: '로그인' })).toBeVisible();

    // No unexpected severe console errors (filter Vite/React router future warnings or benign 401 on pre-login probe)
    const fatalErrors = consoleErrors.filter((e) => !e.includes('401') && !e.includes('favicon'));
    expect(fatalErrors).toEqual([]);
  });
});
