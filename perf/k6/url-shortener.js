import http from 'k6/http';
import { check } from 'k6';

const BASE = __ENV.BASE_URL || 'http://url-shortener:8080';
const AUTH = __ENV.AUTH_URL || 'http://auth-server:9500';
const SCENARIO = __ENV.SCENARIO || 'cache-hits';
const VUS = Number(__ENV.VUS || 20);
const DURATION = __ENV.DURATION || '1m';
const ALPHABET = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz';

export const options = {
  // Never follow the 302, or we would hammer the real target sites on the internet
  maxRedirects: 0,
  scenarios: {
    main: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '15s', target: VUS },
        { duration: DURATION, target: VUS },
        { duration: '10s', target: 0 },
      ],
    },
  },
  thresholds: {
    // Safety: abort automatically if more than 10% of requests fail
    http_req_failed: [{ threshold: 'rate<0.10', abortOnFail: true, delayAbortEval: '10s' }],
  },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'],
};

// 404 is an expected answer for unknown codes, not a failure
http.setResponseCallback(http.expectedStatuses(200, 302, 404));

export function setup() {
  const token = http.post(`${AUTH}/token`, JSON.stringify({ username: 'k6' }),
    { headers: { 'Content-Type': 'application/json' } }).json('access_token');

  const codes = [];
  for (let i = 0; i < 50; i++) {
    const res = http.post(`${BASE}/shorten`, JSON.stringify({ url: `https://example.com/${i}` }),
      { headers: authHeaders(token) });
    codes.push(res.json('code'));
  }
  return { token, codes };
}

export default function (data) {
  switch (SCENARIO) {
    case 'cache-hits': return cacheHit(data);
    case 'db-reads':   return dbRead();
    case 'writes':     return write(data);
    case 'mixed': {
      const roll = Math.random();
      if (roll < 0.8) return cacheHit(data);
      if (roll < 0.9) return dbRead();
      return write(data);
    }
    default: throw new Error(`unknown SCENARIO ${SCENARIO}`);
  }
}

// Known code -> answered by Redis, Postgres not touched
function cacheHit(data) {
  const code = data.codes[Math.floor(Math.random() * data.codes.length)];
  const res = http.get(`${BASE}/${code}`, { tags: { kind: 'cache-hit', name: 'GET /{code}' } });
  check(res, { 'cache-hit 302': (r) => r.status === 302 });
}

// Unknown code -> Redis MISS -> SELECT in Postgres -> 404 (misses are not cached)
function dbRead() {
  const res = http.get(`${BASE}/${randomCode()}`, { tags: { kind: 'db-read', name: 'GET /{code}' } });
  check(res, { 'db-read 404': (r) => r.status === 404 });
}

// New short URL -> INSERT in Postgres
function write(data) {
  const res = http.post(`${BASE}/shorten`, JSON.stringify({ url: `https://example.com/${randomCode()}` }),
    { headers: authHeaders(data.token), tags: { kind: 'write' } });
  check(res, { 'write 200': (r) => r.status === 200 });
}

function authHeaders(token) {
  return { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` };
}

function randomCode() {
  let code = '';
  for (let i = 0; i < 6; i++) code += ALPHABET[Math.floor(Math.random() * ALPHABET.length)];
  return code;
}
