// S9. 대시보드 집계 (docs/scenario/performance.md §5 S9)
//
// 한 번에 대시보드 하나(TARGET)를 잰다. 대상별로 부하가 서로 섞이지 않게 하기 위해서다.
//   k6 run -e ADMIN_PW=<비밀번호> -e TARGET=hq-summary scripts/perf/k6/s9_dashboard.js
//   k6 run -e ADMIN_PW=<비밀번호> -e TARGET=wh-summary -e VUS=1 -e DURATION=1m scripts/perf/k6/s9_dashboard.js   # 점검용
//
// 환경 변수: TARGET(필수, 아래 TARGETS의 이름) BASE_URL ADMIN_ID ADMIN_PW(필수) VUS(20) DURATION(5m) WM_USERS(30)
// 앱은 scripts/perf/docker-compose.perf.yml 로 띄운다(SQL 콘솔 출력 끔 + /actuator/metrics 열림).
//
// 창고 관리자 대시보드는 VU마다 부하용 창고 관리자(perfwm01~, 비밀번호는 아이디 + '!')로 로그인해 담당 창고를 본다.
// 대시보드는 Notion에 기준이 없어 단건 조회 기준(P95 1s, P99 2s)을 가정한다.
import http from 'k6/http';
import { check, fail } from 'k6';
import { Counter } from 'k6/metrics';
import { pollServerMetrics } from './lib/server_metrics.js';

const BASE = (__ENV.BASE_URL || 'http://localhost:8080') + '/api/v1';
const ADMIN_ID = __ENV.ADMIN_ID || 'admin';
const ADMIN_PW = __ENV.ADMIN_PW;
const TARGET = __ENV.TARGET;
const WM_USERS = Number(__ENV.WM_USERS || 30);
const RELOGIN_MS = 50 * 60 * 1000;

// 변형은 [이름, 쿼리 파라미터]
const TARGETS = {
  'hq-summary': { path: '/dashboard/hq/summary', role: 'hq', variants: [['default', {}]] },
  'hq-trends': { path: '/dashboard/hq/trends', role: 'hq', variants: [
    ['all', { months: 12 }], ['warehouse', { months: 12, warehouseId: 1 }]] },
  'wh-summary': { path: '/dashboard/warehouse/summary', role: 'wm', variants: [['default', {}]] },
};

const cfg = TARGETS[TARGET];
if (!cfg) fail(`TARGET은 ${Object.keys(TARGETS).join(', ')} 중 하나여야 한다: ${TARGET}`);

const unexpected = new Counter('unexpected_status');

http.setResponseCallback(http.expectedStatuses(200));

const thresholds = {
  // 단건 조회 기준을 가정: P95 1s, P99 2s
  http_req_duration: ['p(95)<1000', 'p(99)<2000'],
  http_req_failed: ['rate<0.001'],
};
for (const [name] of cfg.variants) thresholds[`http_req_duration{variant:${name}}`] = ['max>=0'];
for (const m of ['srv_hikari_active', 'srv_hikari_pending', 'srv_hikari_max', 'srv_process_cpu', 'srv_system_cpu', 'srv_heap_used_mb']) {
  thresholds[m] = ['max>=0'];
}

export const options = {
  scenarios: {
    s9: { executor: 'constant-vus', vus: Number(__ENV.VUS || 20), duration: __ENV.DURATION || '5m' },
    server_metrics: { executor: 'per-vu-iterations', vus: 1, iterations: 1, exec: 'serverMetrics', maxDuration: '24h' },
  },
  thresholds,
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

function login(id, pw) {
  const res = http.post(`${BASE}/auth/login`, JSON.stringify({ loginId: id, password: pw }),
    { headers: { 'Content-Type': 'application/json' }, tags: { name: 'login' } });
  if (res.status !== 200) fail(`로그인 실패 ${id} ${res.status} ${res.body}`);
  return res.json('data.accessToken');
}

function vuLogin() {
  if (cfg.role === 'hq') return login(ADMIN_ID, ADMIN_PW);
  const id = `perfwm${String(((__VU - 1) % WM_USERS) + 1).padStart(2, '0')}`;
  return login(id, `${id}!`);
}

function query(params) {
  return Object.entries(params).map(([k, v]) => `${k}=${encodeURIComponent(v)}`).join('&');
}

export function setup() {
  if (!ADMIN_PW) fail('ADMIN_PW 환경 변수가 필요하다 (-e ADMIN_PW=...)');
}

export function serverMetrics() {
  pollServerMetrics(BASE.replace('/api/v1', ''), login(ADMIN_ID, ADMIN_PW), durationSec(__ENV.DURATION || '5m'));
}

function durationSec(text) {
  const m = /^(\d+)(s|m|h)$/.exec(text);
  if (!m) fail(`DURATION은 30s, 5m, 1h 형식이어야 한다: ${text}`);
  return Number(m[1]) * { s: 1, m: 60, h: 3600 }[m[2]];
}

let token = null;
let loggedAt = 0;

export default function () {
  if (!token || Date.now() - loggedAt > RELOGIN_MS) {
    token = vuLogin();
    loggedAt = Date.now();
  }
  const [name, params] = cfg.variants[Math.floor(Math.random() * cfg.variants.length)];
  const qs = query(params);
  const res = http.get(`${BASE}${cfg.path}${qs ? '?' + qs : ''}`, {
    headers: { Authorization: `Bearer ${token}` },
    timeout: '120s',
    tags: { name: cfg.path, target: TARGET, variant: name },
  });
  if (!check(res, { '200': (r) => r.status === 200 })) unexpected.add(1);
}
