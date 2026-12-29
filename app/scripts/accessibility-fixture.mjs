// Rendered layout stress tests with local data only. Text zoom is synthetic,
// not an accessibility-service run or evidence from an Android device.
import assert from 'node:assert/strict';
import path from 'node:path';

async function enlarge(page) {
  await page.evaluate(() => {
    const nodes = Array.from(document.querySelectorAll('body *')).filter(el => el instanceof HTMLElement
      && (el.matches('button, input, select, textarea') || Array.from(el.childNodes).some(n =>
        n.nodeType === Node.TEXT_NODE && n.textContent.trim())));
    const sizes = nodes.map(el => parseFloat(getComputedStyle(el).fontSize));
    nodes.forEach((el, i) => {
      el.style.fontSize = Math.min(46, sizes[i] * 1.5) + 'px';
      el.style.lineHeight = '1.4';
    });
  });
  await page.evaluate(() => document.fonts.ready);
}

async function checkBounds(page) {
  const errors = await page.evaluate(() => {
    const problems = [];
    if (document.documentElement.scrollWidth > innerWidth + 1) problems.push('page wider than viewport');
    for (const el of document.querySelectorAll('button, a, h1, input, select, summary, [role="switch"]')) {
      const box = el.getBoundingClientRect();
      if (!box.width || !box.height || !el.checkVisibility({ visibilityProperty: true })) continue;
      if (el.closest('[aria-hidden="true"]')) continue;
      if (box.left < -2 || box.right > innerWidth + 2 || (el.matches('button,h1,summary')
        && (el.scrollHeight > el.clientHeight + 2 || el.scrollWidth > el.clientWidth + 2))) {
        problems.push([el.tagName, el.getAttribute('aria-label') || el.textContent.slice(0, 26),
          Math.round(box.left), Math.round(box.right), el.clientHeight, el.scrollHeight]);
      }
    }
    return problems;
  });
  assert.deepEqual(errors, [], 'Clipped controls: ' + JSON.stringify(errors));
}

async function nativeFixture(context, mode = 'paused') {
  await context.addInitScript(mode => {
    const quiet = mode === 'quiet';
    const active = mode === 'standard';
    localStorage.setItem('fb_profile', JSON.stringify({ onboardingDone: true, targetApps: [] }));
    const settings = { migrated: true, limitMinutes: 25, restDuration: 120, allowEmergencyUnlock: true,
      strongBlockingEnabled: false, allowNaturalRest: true, monitoringEnabled: active, nativeSetup: true, reminderEnabled: quiet, channel: 'domestic', targetApps: active ? ['com.example.clock'] : [] };
    const permissions = { hasUsageStats: true, hasOverlay: true, protectionRuntimeAvailable: true, isDomestic: true };
    const summary = { points: 0, streak: 0, earlyStopCount: quiet ? 0 : 3, localBreakCount: 1, naturalRestCount: quiet ? 0 : 1,
      reminderStopCount: quiet ? 2 : 0, restCount: quiet ? 0 : 2, interventionCount: quiet ? 0 : 4,
      blockCount: quiet ? 0 : 1, screenTimeSeconds: quiet ? 0 : 1800, reflectionValue: 0 };
    const values = {
      loadSettings: settings, consumePendingNavigation: { path: '' }, getUsageStats: summary,
      getProtectionStatus: { status: active ? 'ACTIVE' : 'PAUSED', coreProtectionOperational: active, permissions,
        targetCount: active ? 1 : 0, monitoringEnabled: active, reminderEnabled: quiet, monitoringConfigured: active },
      getStatisticsHistory: { days: [{ date: '2026-10-17', ...summary }] }, getAppUsageList: { apps: [] },
      getCurrentApp: { packageName: '' }, getBlockState: { state: 'IDLE', sessionSeconds: 0, graceUntil: 0 },
      getDashboardSummary: summary, reportReady: {}, checkPermissions: permissions,
      getValidationSummary: { days: 7, restCount: 3, outcomeCount: 2, successfulPullbackCount: 1, postRestReturnCount: 1,
        postRestTargetSeconds: 65, helpedDays: 2, neutralDays: 1, notHelpedDays: 0 },
      getDiagnostics: { state: 'IDLE', protectionRuntimeAvailable: true, serviceAlive: false,
        monitoringEnabled: true, monitoringConfigured: true, targetCount: 2, databaseVersion: 4,
        databaseSchemaCurrent: true, runtimeTracking: { monitorThreadAlive: true, monitorLooperIsMain: false },
        timingObservation: 'TIMER_STALLED', permissions },
      chooseBackup: { token: 'fixture', apps: 3, skipped: 2, usage: 15, days: 5, events: 22, checked: true,
        channel: 'domestic', limitMinutes: 25, restDuration: 120 }, discardBackup: {},
      restoreBackup: { id: 'fixture', profile: { name: '测试', onboardingDone: true, targetApps: ['com.example.clock'] } },
      acknowledgeBackup: {},
    };
    window.androidBridge = {};
    window.Capacitor = {
      PluginHeaders: [{ name: 'NativeFlow', methods: [
        ...Object.keys(values).map(name => ({ name, rtype: 'promise' })),
        { name: 'addListener', rtype: 'callback' }, { name: 'removeListener', rtype: 'callback' },
      ] }],
      nativeCallback: () => Promise.resolve('fixture-listener'),
      nativePromise: async (_, method) => values[method],
    };
  }, mode);
}

export async function checkAccessibleScreens(browser, url, output, observe, record) {
  const routes = ['onboarding', 'permissions', 'personalize', 'dashboard', 'stats', 'profile',
    'profile-preferences', 'blocking-settings', 'target-apps', 'privacy', 'help', 'rest', 'validation', 'backup'];
  const context = await browser.newContext({
    viewport: { width: 320, height: 568 }, reducedMotion: 'reduce', locale: 'zh-CN', timezoneId: 'Asia/Shanghai',
  });
  await context.addInitScript(() => {
    localStorage.setItem('fb_profile', JSON.stringify({ name: '给自己一点休息的时间', onboardingDone: true,
      targetApps: ['com.ss.android.ugc.aweme', 'tv.danmaku.bili'], restDuration: 120 }));
    localStorage.setItem('fb_monitoring_enabled', 'false');
  });
  const page = await context.newPage();
  page.setDefaultTimeout(12000);
  observe(page);
  for (const route of routes) {
    const label = 'large-' + route + '-320';
    try {
      if (route === 'validation') await nativeFixture(context);
      await page.goto(url + '/' + route);
      await page.waitForLoadState('networkidle');
      if (route === 'validation') await page.getByText('连续使用时计时没有推进').waitFor();
      if (route === 'backup') {
        await page.getByRole('button', { name: '选择备份文件' }).click();
        await page.getByText('确认恢复内容').waitFor();
        await page.locator('h2:focus').filter({ hasText: '确认恢复内容' }).waitFor();
        await page.evaluate(() => window.scrollTo(0, 0));
      }
      await enlarge(page);
      await page.screenshot({ path: path.join(output, label + '.png'), fullPage: true });
      await checkBounds(page);
      if (route === 'rest') {
        const exit = page.getByRole('button', { name: /提前结束/ });
        await exit.scrollIntoViewIfNeeded();
        await exit.click({ trial: true });
        await page.screenshot({ path: path.join(output, label + '-actions.png') });
        await exit.click();
        await page.getByRole('button', { name: '继续休息' }).click();
      }
      if (route === 'backup') {
        const confirm = page.getByRole('button', { name: '确认合并并恢复' });
        await confirm.scrollIntoViewIfNeeded();
        await confirm.click({ trial: true });
        await page.screenshot({ path: path.join(output, label + '-actions.png') });
        await page.getByRole('button', { name: '取消，保留现状' }).click();
        await page.locator('button:focus').filter({ hasText: '选择备份文件' }).waitFor();
        await page.keyboard.press('Enter');
        await page.locator('h2:focus').filter({ hasText: '确认恢复内容' }).waitFor();
        await confirm.click();
        const feedback = page.locator('[role="status"]:focus').filter({ hasText: '恢复完成，保护尚未开启' });
        await feedback.waitFor();
        await feedback.getByRole('button', { name: '前往首页' }).waitFor();
        await page.screenshot({ path: path.join(output, label + '-restored.png') });
      }
      record({ viewport: 320, route: label, status: 'PASS' });
    } catch (error) {
      record({ viewport: 320, route: label, status: 'FAIL', error: error.message });
    }
  }
  await context.close();
}

// Exercise the production monitor with the browser's virtual clock. No native evidence is generated.
export async function checkInterventionJourney(browser, url, output, observe, record) {
  for (const width of [320, 393]) {
    const context = await browser.newContext({
      viewport: { width, height: width === 320 ? 568 : 852 }, reducedMotion: 'reduce', locale: 'zh-CN',
    });
    const page = await context.newPage();
    observe(page);
    page.setDefaultTimeout(6500);
    await page.clock.install();
    await page.addInitScript(() => {
      localStorage.setItem('fb_profile', JSON.stringify({ name: '平常心', onboardingDone: true, dailyGoal: 120,
        allowNaturalRest: true, restDuration: 120, sessionLimit: 5, targetApps: ['com.example.clock'] }));
      localStorage.setItem('fb_monitoring_enabled', 'true');
    });
    let step = 'hint';
    try {
      await page.goto(url + '/dashboard');
      await page.waitForLoadState('networkidle');
      async function useFor(minutes) {
        for (let i = 0; i < minutes * 2; i++) {
          await page.mouse.move(25, 12 + i);
          await page.clock.runFor(30000);
        }
      }
      for (const [minutes, name, text] of [[4, 'hint', /已用 4 分钟 · 还有 1 分钟/],
        [1, 'choice', /5 分钟到了，歇一下吗/], [1, 'pause', '先在这里停一下']]) {
        step = name;
        await useFor(minutes);
        const title = page.getByText(text);
        await title.waitFor();
        if (width === 320 && name === 'choice') await enlarge(page);
        await checkBounds(page);
        await page.screenshot({ path: path.join(output, width + '-stage-' + name + '.png') });
        if (name === 'hint') {
          assert.equal(await title.evaluate(el => getComputedStyle(el).pointerEvents), 'none');
        } else if (name === 'choice') {
          await page.getByRole('button', { name: '现在休息 2 分钟' }).click({ trial: true });
          await page.getByRole('button', { name: '用最后 1 分钟收尾' }).click();
          await title.waitFor({ state: 'hidden' });
        } else {
          await page.getByRole('button', { name: '开始休息 2 分钟' }).click();
          await page.waitForURL('**/rest');
          await page.getByRole('timer', { name: '剩余休息时间' }).waitFor();
          await page.getByRole('button', { name: '取消静音' }).waitFor();
        }
        record({ viewport: width, route: 'browser-stage-' + name, status: 'PASS' });
      }
    } catch (error) {
      record({ viewport: width, route: 'browser-stage-' + step, status: 'FAIL', error: error.message });
    } finally { await context.close(); }
  }
}

export async function checkPauseFeedback(browser, url, output, observe, record) {
  for (const quiet of [false, true]) {
    const context = await browser.newContext({
      viewport: { width: 320, height: 568 }, reducedMotion: 'reduce', locale: 'zh-CN',
    });
    await nativeFixture(context, quiet ? 'quiet' : 'standard');
    const page = await context.newPage();
    observe(page);
    page.setDefaultTimeout(6500);
    for (const route of ['dashboard', 'stats']) {
      const name = 'fixture-' + (quiet ? 'quiet-' : 'standard-') + route;
      try {
        await page.goto(url + '/' + route);
        await page.waitForLoadState('networkidle');
        const value = page.getByText(quiet ? '提醒后停下' : '拦截前停下', { exact: true });
        await value.waitFor();
        assert.equal(await value.evaluate(el => el.nextElementSibling.textContent), quiet ? '2次' : '3次');
        if (quiet) {
          assert.equal(await page.getByText('今日阻断').count(), 0);
          assert.equal(await page.getByText('使用时间趋势').count(), 0);
        }
        await enlarge(page);
        await checkBounds(page);
        await page.screenshot({ path: path.join(output, name + '.png'), fullPage: true });
        record({ viewport: 320, route: name, status: 'PASS' });
      } catch (error) {
        record({ viewport: 320, route: name, status: 'FAIL', error: error.message });
      }
    }
    await context.close();
  }
}
