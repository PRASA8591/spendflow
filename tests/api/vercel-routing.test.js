const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const adminRouterMod = require('../../api/admin');
const authRouterMod = require('../../api/auth');
const { normalizeRouteKey, resolveRouteKey, createAllowlistRouter } = require('../../api/_lib/routerUtils');

const ROOT = path.resolve(__dirname, '..', '..');

function collectVercelFunctions(dir, relBase = '') {
  const results = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (entry.name.startsWith('_') || entry.name.startsWith('.')) continue;
    const full = path.join(dir, entry.name);
    const rel = path.join(relBase, entry.name).replace(/\\/g, '/');
    if (entry.isDirectory()) {
      results.push(...collectVercelFunctions(full, rel));
    } else if (/\.(js|cjs|mjs|ts)$/i.test(entry.name)) {
      results.push(`api/${rel}`);
    }
  }
  return results.sort();
}

function makeRes() {
  let body = '';
  const headers = {};
  const res = {
    statusCode: 200,
    setHeader(k, v) { headers[k.toLowerCase()] = v; },
    getHeader(k) { return headers[k.toLowerCase()]; },
    end(chunk) { if (chunk) body += String(chunk); }
  };
  return {
    res,
    headers,
    getJson: () => (body ? JSON.parse(body) : null)
  };
}

test('Vercel Hobby Plan Serverless Function count is <= 12 (exactly 2 consolidated routers)', () => {
  const fns = collectVercelFunctions(path.join(ROOT, 'api'));
  assert.deepEqual(fns, ['api/admin.js', 'api/auth.js']);
  assert.ok(fns.length <= 12, `Expected <= 12 Vercel functions, found ${fns.length}: ${fns.join(', ')}`);
});

test('vercel.json preserves every public API URL before the SPA fallback rewrite', () => {
  const config = JSON.parse(fs.readFileSync(path.join(ROOT, 'vercel.json'), 'utf8'));
  const rewrites = config.rewrites || [];
  const spaIdx = rewrites.findIndex((r) => r.destination === '/index.html');
  assert.ok(spaIdx >= 0, 'Missing SPA fallback rewrite');

  const expectedSources = [
    ['/api/admin/promote-super-admin', '/api/admin?__route=promote-super-admin'],
    ['/api/admin/verify-access', '/api/admin?__route=verify-access'],
    ['/api/admin/users', '/api/admin?__route=users'],
    ['/api/admin/roles', '/api/admin?__route=roles'],
    ['/api/admin/security', '/api/admin?__route=security'],
    ['/api/admin/:path*', '/api/admin?__route=:path*'],
    ['/api/auth/password-reset', '/api/auth?__route=password-reset'],
    ['/api/auth/send-verification', '/api/auth?__route=send-verification'],
    ['/api/auth/register/request-otp', '/api/auth?__route=register/request-otp'],
    ['/api/auth/register/verify-otp', '/api/auth?__route=register/verify-otp'],
    ['/api/auth/:path*', '/api/auth?__route=:path*']
  ];

  for (const [source, destination] of expectedSources) {
    const idx = rewrites.findIndex((r) => r.source === source && r.destination === destination);
    assert.ok(idx >= 0, `Missing rewrite for ${source} -> ${destination}`);
    assert.ok(idx < spaIdx, `Rewrite ${source} must appear before SPA fallback`);
  }
});

test('Route key normalization blocks traversal and unexpected characters', () => {
  assert.equal(normalizeRouteKey('/register/request-otp/'), 'register/request-otp');
  assert.equal(normalizeRouteKey('promote-super-admin'), 'promote-super-admin');
  assert.equal(normalizeRouteKey('../_lib/firebaseAdmin'), '');
  assert.equal(normalizeRouteKey('users%2f..%2fsecrets'), '');
  assert.equal(normalizeRouteKey('a\\b'), '');
  assert.equal(normalizeRouteKey('users\0.js'), '');
  assert.equal(normalizeRouteKey(''), '');

  assert.equal(resolveRouteKey({ query: { __route: ['register', 'verify-otp'] } }, '/api/auth'), 'register/verify-otp');
  assert.equal(resolveRouteKey({ url: '/api/admin/users?page=2' }, '/api/admin'), 'users');
  assert.equal(resolveRouteKey({ url: '/api/auth?__route=password-reset' }, '/api/auth'), 'password-reset');
});

test('All consolidated admin and auth routes are registered and preserve req/res forwarding', async () => {
  const expectedAdmin = ['promote-super-admin', 'verify-access', 'users', 'roles', 'security'];
  const expectedAuth = ['password-reset', 'send-verification', 'register/request-otp', 'register/verify-otp'];

  assert.deepEqual(Object.keys(adminRouterMod.ADMIN_ROUTES).sort(), expectedAdmin.sort());
  assert.deepEqual(Object.keys(authRouterMod.AUTH_ROUTES).sort(), expectedAuth.sort());

  // Removed temporary-login endpoint must return 404
  const removedRes = makeRes();
  await adminRouterMod({ method: 'POST', url: '/api/admin/temporary-login', query: { __route: 'temporary-login' }, headers: {}, body: {} }, removedRes.res);
  assert.equal(removedRes.res.statusCode, 404);

  // Verify forwarding of method/headers/query & 404 on unknown/traversal routes
  const router = createAllowlistRouter('/api/admin', {
    users: (req, res) => {
      res.statusCode = 200;
      res.end(JSON.stringify({ ok: true, method: req.method, header: req.headers['x-test-header'] }));
    }
  });

  const okCall = makeRes();
  await router({ method: 'POST', url: '/api/admin/users', headers: { 'x-test-header': 'preserved' } }, okCall.res);
  assert.equal(okCall.res.statusCode, 200);
  assert.deepEqual(okCall.getJson(), { ok: true, method: 'POST', header: 'preserved' });

  const notFound = makeRes();
  await router({ method: 'POST', url: '/api/admin/nonexistent', headers: {} }, notFound.res);
  assert.equal(notFound.res.statusCode, 404);
  assert.equal(notFound.getJson().error, 'not_found');

  const traversal = makeRes();
  await router({ method: 'POST', url: '/api/admin/..%2f_lib%2ffirebaseAdmin', headers: {} }, traversal.res);
  assert.equal(traversal.res.statusCode, 404);

  const preflight = makeRes();
  await router({ method: 'OPTIONS', url: '/api/admin/unknown', headers: {} }, preflight.res);
  assert.equal(preflight.res.statusCode, 204);

  // Confirm real exported routers enforce auth (401) rather than returning 404 on preserved URLs
  for (const route of expectedAdmin) {
    const r = makeRes();
    await adminRouterMod({ method: 'POST', url: `/api/admin/${route}`, query: { __route: route }, headers: {}, body: {} }, r.res);
    assert.notEqual(r.res.statusCode, 404, `/api/admin/${route} returned 404`);
  }
  for (const route of expectedAuth) {
    const r = makeRes();
    await authRouterMod({ method: 'POST', url: `/api/auth/${route}`, query: { __route: route }, headers: {}, body: {} }, r.res);
    assert.notEqual(r.res.statusCode, 404, `/api/auth/${route} returned 404`);
  }
});

test('All frontend ES module imports resolve to valid exports (prevents infinite loading screen)', () => {
  const jsDir = path.join(ROOT, 'js');
  const files = fs.readdirSync(jsDir).filter((f) => f.endsWith('.js'));
  const exportsMap = new Map();

  for (const f of files) {
    const src = fs.readFileSync(path.join(jsDir, f), 'utf8');
    const ex = new Set();
    for (const m of src.matchAll(/export\s+(?:async\s+)?(?:function|const|let|var|class)\s+([A-Za-z0-9_$]+)/g)) {
      ex.add(m[1]);
    }
    for (const m of src.matchAll(/export\s*\{([^}]+)\}/g)) {
      for (const part of m[1].split(',')) {
        const clean = part.trim().split(/\s+as\s+/);
        const name = (clean[1] || clean[0]).trim();
        if (name) ex.add(name);
      }
    }
    exportsMap.set(`./${f}`, ex);
  }

  const missing = [];
  for (const f of files) {
    const src = fs.readFileSync(path.join(jsDir, f), 'utf8');
    for (const m of src.matchAll(/import\s*\{([^}]+)\}\s*from\s*['"](\.[^'"]+)['"]/g)) {
      const target = m[2].replace(/\?.*$/, '');
      const avail = exportsMap.get(target);
      if (!avail) {
        missing.push(`${f} -> missing file ${target}`);
        continue;
      }
      for (const part of m[1].split(',')) {
        const name = part.trim().split(/\s+as\s+/)[0].trim();
        if (name && !avail.has(name)) {
          missing.push(`${f} imports missing export '${name}' from ${target}`);
        }
      }
    }
  }

  assert.deepEqual(missing, [], `Broken ES module imports found: ${missing.join('; ')}`);

  // Confirm startup code never triggers Admin Panel API calls before auth/role verification
  const appSrc = fs.readFileSync(path.join(jsDir, 'app.js'), 'utf8');
  assert.equal(appSrc.includes('adminApi'), false, 'app.js must not invoke adminApi during startup');
  assert.ok(appSrc.includes('window.__spendflowBooted = true'));
});
