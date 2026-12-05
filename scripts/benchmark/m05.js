import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import { Counter } from 'k6/metrics';
import exec from 'k6/execution';
import crypto from 'k6/crypto';

const BASE_URL = (__ENV.BASE_URL || 'http://web:3000').replace(/\/+$/, '');
const BENCH_PASSWORD = __ENV.BENCH_PASSWORD || '';
const BENCH_FULL_SET_ID = 'e5100000-0030-4000-8000-000000000001';
const BURST_VUS = Number(__ENV.BURST_VUS || 10);
const STEADY_VUS = Number(__ENV.STEADY_VUS || 15);
const STEADY_DURATION = __ENV.STEADY_DURATION || '5m';

const versionConflicts = new Counter('put_version_conflicts');

export const options = {
  scenarios: {
    burst: {
      executor: 'per-vu-iterations',
      exec: 'burstFlow',
      vus: BURST_VUS,
      iterations: 1,
      startTime: '0s',
      gracefulStop: '30s',
    },
    steady: {
      executor: 'constant-vus',
      exec: 'steadyFlow',
      vus: STEADY_VUS,
      duration: STEADY_DURATION,
      startTime: '60s',
      gracefulStop: '60s',
    },
  },
  thresholds: {
    'http_req_duration{name:get_full}': ['p(95)<200'],
    'http_req_duration{name:catalog}': ['p(95)<200'],
    'http_req_duration{name:results}': ['p(95)<200'],
    'http_req_duration{name:submit}': ['p(95)<500'],
    'http_req_duration{name:start_full}': ['p(95)<800'],
    'checks{check:no_5xx}': ['rate==1'],
    'checks{check:expected_status}': ['rate==1'],
    'checks{check:gzip_full}': ['rate==1'],
  },
};

function randomUuidV4() {
  const bytes = new Uint8Array(crypto.randomBytes(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  let hex = '';
  for (let i = 0; i < 16; i++) {
    hex += bytes[i].toString(16).padStart(2, '0');
  }
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

function hasGzipEncoding(res) {
  for (const key of Object.keys(res.headers || {})) {
    if (key.toLowerCase() === 'content-encoding') {
      return String(res.headers[key]).toLowerCase().includes('gzip');
    }
  }
  return false;
}

function cookieValue(jarCookies, name, fallback) {
  if (jarCookies && jarCookies[name] && jarCookies[name].length > 0) {
    return jarCookies[name][0];
  }
  return fallback;
}

export function setup() {
  if (!BENCH_PASSWORD) {
    fail('BENCH_PASSWORD environment variable is required.');
  }
  const users = [];
  for (let i = 1; i <= 25; i++) {
    const num = String(i).padStart(2, '0');
    const email = `bench-${num}@bench.invalid`;
    const jar = new http.CookieJar();

    const csrfRes = http.get(`${BASE_URL}/api/v1/auth/csrf`, {
      headers: { 'Accept-Encoding': 'gzip' },
      tags: { phase: 'setup', name: 'setup_csrf' },
      jar,
    });
    if (csrfRes.status !== 200) {
      fail(`CSRF fetch failed for ${email}: status=${csrfRes.status} body=${csrfRes.body}`);
    }
    const csrfJson = csrfRes.json();
    const csrfHeader = csrfJson.headerName || 'X-XSRF-TOKEN';
    const csrfToken = csrfJson.token;

    const loginRes = http.post(
      `${BASE_URL}/api/v1/auth/login`,
      JSON.stringify({ email, password: BENCH_PASSWORD }),
      {
        headers: {
          'Content-Type': 'application/json',
          'Accept-Encoding': 'gzip',
          [csrfHeader]: csrfToken,
        },
        tags: { phase: 'setup', name: 'setup_login' },
        jar,
      },
    );
    if (loginRes.status !== 200) {
      fail(`Login failed for ${email}: status=${loginRes.status} body=${loginRes.body}`);
    }

    const cookies = jar.cookiesForURL(BASE_URL);
    const accessToken = cookieValue(
      cookies,
      'access_token',
      loginRes.cookies && loginRes.cookies.access_token ? loginRes.cookies.access_token[0].value : '',
    );
    const xsrfCookie = cookieValue(
      cookies,
      'XSRF-TOKEN',
      csrfRes.cookies && csrfRes.cookies['XSRF-TOKEN']
        ? csrfRes.cookies['XSRF-TOKEN'][0].value
        : csrfToken,
    );
    if (!accessToken) {
      fail(`Missing access_token cookie after login for ${email}`);
    }
    users.push({ email, accessToken, xsrfCookie, csrfHeader, csrfToken: xsrfCookie });
  }
  return { users };
}

function bindSessionCookies(session) {
  const jar = http.cookieJar();
  jar.set(BASE_URL, 'access_token', session.accessToken);
  const existing = jar.cookiesForURL(BASE_URL);
  if (!existing['XSRF-TOKEN'] || existing['XSRF-TOKEN'].length === 0) {
    jar.set(BASE_URL, 'XSRF-TOKEN', session.xsrfCookie);
  }
}

function currentCsrfToken(session) {
  const cookies = http.cookieJar().cookiesForURL(BASE_URL);
  if (cookies && cookies['XSRF-TOKEN'] && cookies['XSRF-TOKEN'].length > 0) {
    return cookies['XSRF-TOKEN'][cookies['XSRF-TOKEN'].length - 1];
  }
  return session.csrfToken;
}

function checkResponse(res, expectedStatuses, checkGzip) {
  const expected = Array.isArray(expectedStatuses) ? expectedStatuses : [expectedStatuses];
  check(
    res,
    {
      no_5xx: (r) => r.status > 0 && r.status < 500,
    },
    { check: 'no_5xx' },
  );
  check(
    res,
    {
      expected_status: (r) => expected.includes(r.status),
    },
    { check: 'expected_status' },
  );
  if (checkGzip) {
    check(
      res,
      {
        gzip_full: (r) => hasGzipEncoding(r),
      },
      { check: 'gzip_full' },
    );
  }
}

function postAttemptStart(session) {
  const idemKey = randomUuidV4();
  const payload = JSON.stringify({
    source: { type: 'PRACTICE_SET', practiceSetId: BENCH_FULL_SET_ID },
    mode: 'PRACTICE',
  });
  const params = {
    headers: {
      'Content-Type': 'application/json',
      'Accept-Encoding': 'gzip',
      'Idempotency-Key': idemKey,
      [session.csrfHeader]: currentCsrfToken(session),
    },
    tags: { name: 'start_full' },
  };
  let res = http.post(`${BASE_URL}/api/v1/attempts`, payload, params);
  if (res.status === 0) {
    res = http.post(`${BASE_URL}/api/v1/attempts`, payload, params);
  }
  checkResponse(res, [200, 201], false);
  return res;
}

export function burstFlow(data) {
  const session = data.users[(exec.vu.idInTest - 1) % data.users.length];
  bindSessionCookies(session);

  const catRes = http.get(`${BASE_URL}/api/v1/practice-sets?category=TOEIC`, {
    headers: { 'Accept-Encoding': 'gzip' },
    tags: { name: 'catalog' },
  });
  checkResponse(catRes, 200, false);

  const startRes = postAttemptStart(session);
  if (startRes.status !== 200 && startRes.status !== 201) {
    return;
  }
  const attemptId = startRes.json('id');

  const getRes = http.get(`${BASE_URL}/api/v1/attempts/${attemptId}`, {
    headers: { 'Accept-Encoding': 'gzip' },
    tags: { name: 'get_full' },
  });
  checkResponse(getRes, 200, true);
}

export function steadyFlow(data) {
  const session = data.users[(exec.vu.idInTest - 1) % data.users.length];
  bindSessionCookies(session);

  const startRes = postAttemptStart(session);
  if (startRes.status !== 200 && startRes.status !== 201) {
    sleep(1);
    return;
  }
  const attemptId = startRes.json('id');

  const getRes = http.get(`${BASE_URL}/api/v1/attempts/${attemptId}`, {
    headers: { 'Accept-Encoding': 'gzip' },
    tags: { name: 'get_full' },
  });
  checkResponse(getRes, 200, true);
  if (getRes.status !== 200) {
    sleep(1);
    return;
  }

  const questions = getRes.json('questions') || [];
  const limit = Math.min(40, questions.length);
  for (let i = 0; i < limit; i++) {
    const q = questions[i];
    const opts = q.options || [];
    if (opts.length === 0) {
      continue;
    }
    const chosen = opts[(exec.vu.iterationInInstance * 31 + i) % opts.length];
    const putKey = randomUuidV4();
    const putPayload = JSON.stringify({
      selectedOptionId: chosen.optionId,
      expectedVersion: 0,
    });
    const putParams = {
      headers: {
        'Content-Type': 'application/json',
        'Accept-Encoding': 'gzip',
        'Idempotency-Key': putKey,
        [session.csrfHeader]: currentCsrfToken(session),
      },
      tags: { name: 'autosave' },
    };
    let putRes = http.put(
      `${BASE_URL}/api/v1/attempts/${attemptId}/answers/${q.snapshotId}`,
      putPayload,
      putParams,
    );
    if (putRes.status === 0) {
      putRes = http.put(
        `${BASE_URL}/api/v1/attempts/${attemptId}/answers/${q.snapshotId}`,
        putPayload,
        putParams,
      );
    }
    if (putRes.status === 409) {
      try {
        if (putRes.json('code') === 'VERSION_CONFLICT') {
          versionConflicts.add(1);
        }
      } catch (_) {}
    }
    checkResponse(putRes, 200, false);

    const think = 1.0 + (((exec.vu.idInTest * 17 + i * 13) % 11) / 10.0);
    sleep(think);
  }

  const submitRes = http.post(`${BASE_URL}/api/v1/attempts/${attemptId}/submit`, '', {
    headers: {
      'Accept-Encoding': 'gzip',
      [session.csrfHeader]: currentCsrfToken(session),
    },
    tags: { name: 'submit' },
  });
  checkResponse(submitRes, 200, false);

  const resultsRes = http.get(`${BASE_URL}/api/v1/attempts/${attemptId}/results`, {
    headers: { 'Accept-Encoding': 'gzip' },
    tags: { name: 'results' },
  });
  checkResponse(resultsRes, 200, true);
}
