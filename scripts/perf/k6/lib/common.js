// 시나리오 스크립트가 함께 쓰는 설정·로그인·실행 옵션.
//
// 공통 환경 변수: BASE_URL(http://localhost:8080) ADMIN_ID(admin) ADMIN_PW(필수) VUS·DURATION(기본값은 스크립트마다 다름)
//   PERIOD_END(기본 현재 시각, 예 2026-11-26T00:00:00Z) 기간 필수 목록의 기준 시각. 대량 적재 이력은 적재일 이전에만 있어 그 구간을 잴 때 지정한다
import http from 'k6/http';
import { check, fail } from 'k6';
import { Counter } from 'k6/metrics';
import { serverMetricsScenario, serverMetricsThresholds } from './server_metrics.js';

export const SERVER = __ENV.BASE_URL || 'http://localhost:8080';
export const BASE = `${SERVER}/api/v1`;

const ADMIN_ID = __ENV.ADMIN_ID || 'admin';
const ADMIN_PW = __ENV.ADMIN_PW;
const RELOGIN_MS = 50 * 60 * 1000; // 토큰 만료 1시간보다 먼저 재로그인

const unexpected = new Counter('unexpected_status'); // 200이 아닌 응답(오류율 판정용)

http.setResponseCallback(http.expectedStatuses(200));

// k6 options를 만든다. tagged는 태그별 수치도 요약에 나오게 할 지표 이름 목록(항상 통과하는 임계값을 건다).
export function buildOptions(scenario, defaultVus, thresholds, tagged) {
  const all = { ...thresholds, http_req_failed: ['rate<0.001'], ...serverMetricsThresholds };
  for (const metric of tagged) all[metric] = ['max>=0'];
  return {
    scenarios: {
      [scenario]: { executor: 'constant-vus', vus: Number(__ENV.VUS || defaultVus), duration: __ENV.DURATION || '5m' },
      server_metrics: serverMetricsScenario,
    },
    thresholds: all,
    setupTimeout: '10m', // 중규모 이상에서는 setup의 ID 수집이 기본 1분을 넘길 수 있다
    summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
  };
}

export function requireAdminPw() {
  if (!ADMIN_PW) fail('ADMIN_PW 환경 변수가 필요하다 (-e ADMIN_PW=...)');
}

export function login(id, pw) {
  const res = http.post(`${BASE}/auth/login`, JSON.stringify({ loginId: id, password: pw }),
    { headers: { 'Content-Type': 'application/json' }, tags: { name: 'login' } });
  if (res.status !== 200) fail(`로그인 실패 ${id} ${res.status} ${res.body}`);
  return res.json('data.accessToken');
}

export function adminLogin() {
  return login(ADMIN_ID, ADMIN_PW);
}

// 아래 두 변수는 VU마다 따로 있다(k6는 VU마다 모듈을 새로 읽는다).
let token = null;
let loggedAt = 0;

// 이 VU의 토큰. 없거나 만료가 가까우면 loginFn으로 다시 로그인한다.
export function vuToken(loginFn) {
  if (!token || Date.now() - loggedAt > RELOGIN_MS) {
    token = loginFn();
    loggedAt = Date.now();
  }
  return token;
}

export function auth(accessToken) {
  return { headers: { Authorization: `Bearer ${accessToken}` } };
}

// 응답이 200인지 확인하고, 아니면 unexpected_status에 센다.
export function checkOk(res) {
  const ok = check(res, { '200': (r) => r.status === 200 });
  if (!ok) unexpected.add(1);
  return ok;
}

export function url(path, params) {
  const qs = Object.entries(params || {}).map(([k, v]) => `${k}=${encodeURIComponent(v)}`).join('&');
  return `${BASE}${path}${qs ? `?${qs}` : ''}`;
}

export function pick(list) {
  return list[Math.floor(Math.random() * list.length)];
}

// 한 번에 하나만 재는 스크립트에서 -e TARGET=... 의 설정을 꺼낸다.
export function selectTarget(targets) {
  const cfg = targets[__ENV.TARGET];
  if (!cfg) fail(`TARGET은 ${Object.keys(targets).join(', ')} 중 하나여야 한다: ${__ENV.TARGET}`);
  return cfg;
}

// 시간 기록 목록은 기간이 필수다(업무 문서 최대 92일, 재고 이력 최대 30일).
const PERIODS = {
  '/orders': ['requestedFrom', 'requestedTo', 89],
  '/outbounds': ['createdFrom', 'createdTo', 89],
  '/allocations': ['allocatedFrom', 'allocatedTo', 89],
  '/inbounds': ['arrivedFrom', 'arrivedTo', 89],
  '/purchase-orders': ['createdFrom', 'createdTo', 89],
  '/inventory/transactions': ['createdFrom', 'createdTo', 29],
};

// 목록에 붙일 최근 기간 파라미터. 기간이 필요 없는 목록이면 빈 객체다.
export function periodParams(path) {
  const p = PERIODS[path];
  if (!p) return {};
  const iso = (ms) => new Date(ms).toISOString().slice(0, 19);
  const end = __ENV.PERIOD_END ? new Date(__ENV.PERIOD_END).getTime() : Date.now();
  return { [p[0]]: iso(end - p[2] * 86400000), [p[1]]: iso(end + 86400000) };
}
