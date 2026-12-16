// S1. 단건 조회 (docs/scenario/performance.md §5 S1)
//
// 실행 (서버가 떠 있고 본사 관리자 계정이 있어야 한다)
//   k6 run -e ADMIN_PW=<비밀번호> scripts/perf/k6/s1_single_get.js
//   k6 run -e ADMIN_PW=<비밀번호> -e VUS=10 -e DURATION=30s scripts/perf/k6/s1_single_get.js   # 스크립트 점검용
//
// 환경 변수: BASE_URL(http://localhost:8080) ADMIN_ID(admin) ADMIN_PW(필수) VUS(100) DURATION(5m)
// 앱은 scripts/perf/docker-compose.perf.yml 로 띄운다(SQL 콘솔 출력 끔 + /actuator/metrics 열림).
//
// 대상 ID는 setup()에서 목록 API를 여러 페이지에 걸쳐 읽어 모은다. 첫 페이지만 쓰면 같은 행만
// 반복 조회해 캐시 효과가 생기므로 전체 페이지에서 고르게 뽑는다.
import http from 'k6/http';
import { check, fail } from 'k6';
import { Counter } from 'k6/metrics';
import { pollServerMetrics } from './lib/server_metrics.js';

const BASE = (__ENV.BASE_URL || 'http://localhost:8080') + '/api/v1';
const ADMIN_ID = __ENV.ADMIN_ID || 'admin';
const ADMIN_PW = __ENV.ADMIN_PW;
const PAGES_PER_LIST = 20; // 목록당 최대로 읽을 페이지 수(size=100)
// 커서 페이징 목록의 ID 수집에 쓸 정렬. 정렬마다 앞쪽 몇 페이지를 읽어 서로 다른 행을 모은다
const CURSOR_SORTS = ['expiryDate,asc', 'expiryDate,desc', 'lotNumber,asc', 'lotNumber,desc'];
const RELOGIN_MS = 50 * 60 * 1000; // 토큰 만료 1시간보다 먼저 재로그인

// 이름, 목록 경로, 목록 항목의 ID 필드, 단건 경로 템플릿, 구분(single | details)
const TARGETS = [
  { name: 'inventory', list: '/inventory/by-lot', idField: 'inventoryLotId', path: '/inventory/{id}', kind: 'single' },
  { name: 'lot', list: '/lots', idField: 'lotId', path: '/lots/{id}', kind: 'single' },
  { name: 'order', list: '/orders', idField: 'storeOrderId', path: '/orders/{id}', kind: 'single' },
  { name: 'order-details', list: '/orders', idField: 'storeOrderId', path: '/orders/{id}/details', kind: 'details' },
  { name: 'allocation', list: '/allocations', idField: 'allocationId', path: '/allocations/{id}', kind: 'single' },
  { name: 'outbound-details', list: '/outbounds', idField: 'outboundId', path: '/outbounds/{id}/details', kind: 'details' },
  { name: 'inbound-details', list: '/inbounds', idField: 'inboundId', path: '/inbounds/{id}/details', kind: 'details' },
];

const unexpected = new Counter('unexpected_status'); // 200이 아닌 응답(오류율 판정용)

http.setResponseCallback(http.expectedStatuses(200));

const thresholds = {
  // 단건 조회 기준: P95 1s, P99 2s. /details는 상태 이력을 포함하므로 따로 판정한다.
  'http_req_duration{kind:single}': ['p(95)<1000', 'p(99)<2000'],
  'http_req_duration{kind:details}': ['p(95)<1000', 'p(99)<2000'],
  http_req_failed: ['rate<0.001'],
};
// 대상별 수치도 결과에 나오도록 빈 임계값(항상 통과)을 건다.
for (const t of TARGETS) thresholds[`http_req_duration{target:${t.name}}`] = ['max>=0'];
// 서버 자원 지표도 같은 방식으로 요약에 나오게 한다. avg·p(95)·max를 읽는다.
for (const m of ['srv_hikari_active', 'srv_hikari_pending', 'srv_hikari_max', 'srv_process_cpu', 'srv_system_cpu', 'srv_heap_used_mb']) {
  thresholds[m] = ['max>=0'];
}

export const options = {
  scenarios: {
    s1: { executor: 'constant-vus', vus: Number(__ENV.VUS || 100), duration: __ENV.DURATION || '5m' },
    // 커넥션 풀·CPU·힙을 5초마다 읽는다(결과의 srv_* 지표). 부하 VU 수에는 포함되지 않는 별도 1 VU
    server_metrics: { executor: 'per-vu-iterations', vus: 1, iterations: 1, exec: 'serverMetrics', maxDuration: '24h' },
  },
  thresholds,
  setupTimeout: '10m', // 중규모 이상에서는 목록 한 페이지가 2~3초라 ID 수집에 1분을 넘긴다
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

function login() {
  const res = http.post(`${BASE}/auth/login`, JSON.stringify({ loginId: ADMIN_ID, password: ADMIN_PW }),
    { headers: { 'Content-Type': 'application/json' }, tags: { name: 'login' } });
  if (res.status !== 200) fail(`로그인 실패 ${res.status} ${res.body}`);
  return res.json('data.accessToken');
}

function auth(token) {
  return { headers: { Authorization: `Bearer ${token}` } };
}

// 페이지 번호를 전체 범위에 고르게 퍼뜨려 최대 PAGES_PER_LIST개 고른다.
function spreadPages(totalPages) {
  const n = Math.min(totalPages, PAGES_PER_LIST);
  const pages = [];
  for (let i = 0; i < n; i++) pages.push(n === 1 ? 1 : 1 + Math.round((i * (totalPages - 1)) / (n - 1)));
  return pages;
}

// 시간 기록 목록은 기간이 필수다(최대 92일). 최근 89일을 붙인다.
const PERIOD_PARAMS = {
  '/orders': ['requestedFrom', 'requestedTo'],
  '/outbounds': ['createdFrom', 'createdTo'],
  '/allocations': ['allocatedFrom', 'allocatedTo'],
  '/inbounds': ['arrivedFrom', 'arrivedTo'],
};

function periodQuery(list) {
  const p = PERIOD_PARAMS[list];
  if (!p) return '';
  const iso = (d) => d.toISOString().slice(0, 19);
  const now = Date.now();
  return `&${p[0]}=${iso(new Date(now - 89 * 86400000))}&${p[1]}=${iso(new Date(now + 86400000))}`;
}

export function setup() {
  if (!ADMIN_PW) fail('ADMIN_PW 환경 변수가 필요하다 (-e ADMIN_PW=...)');
  const token = login();
  const idsByList = {};
  for (const t of TARGETS) {
    if (idsByList[t.list]) continue;
    const first = http.get(`${BASE}${t.list}?size=100&page=1${periodQuery(t.list)}`, auth(token));
    if (first.status !== 200) fail(`${t.list} 조회 실패 ${first.status}`);
    const ids = [];
    if (first.json('data.cursorInfo')) {
      // 커서 페이징 목록(#407)은 페이지 번호로 건너뛸 수 없다. 정렬을 바꿔 가며 앞쪽 페이지를 읽어 범위를 넓힌다.
      for (const sort of CURSOR_SORTS) {
        let cursor = null;
        for (let i = 0; i < PAGES_PER_LIST / CURSOR_SORTS.length; i++) {
          const res = http.get(`${BASE}${t.list}?size=100&sort=${sort}${cursor ? `&cursor=${cursor}` : ''}`, auth(token));
          for (const item of res.json('data.items')) ids.push(item[t.idField]);
          cursor = res.json('data.cursorInfo.nextCursor');
          if (!cursor) break;
        }
      }
    } else {
      const totalPages = first.json('data.pageInfo.totalPages');
      for (const p of spreadPages(totalPages)) {
        const res = p === 1 ? first : http.get(`${BASE}${t.list}?size=100&page=${p}${periodQuery(t.list)}`, auth(token));
        for (const item of res.json('data.items')) ids.push(item[t.idField]);
      }
    }
    if (ids.length === 0) fail(`${t.list}에 데이터가 없다. 시드를 먼저 실행한다.`);
    idsByList[t.list] = ids;
    console.log(`${t.list}: ID ${ids.length}개 수집`);
  }
  return { idsByList };
}

export function serverMetrics() {
  pollServerMetrics(BASE.replace('/api/v1', ''), login(), durationSec(__ENV.DURATION || '5m'));
}

// 5m, 30s, 1h 같은 k6 duration 문자열을 초로 바꾼다(단일 단위만 지원).
function durationSec(text) {
  const m = /^(\d+)(s|m|h)$/.exec(text);
  if (!m) fail(`DURATION은 30s, 5m, 1h 형식이어야 한다: ${text}`);
  return Number(m[1]) * { s: 1, m: 60, h: 3600 }[m[2]];
}

let token = null;
let loggedAt = 0;

export default function (data) {
  if (!token || Date.now() - loggedAt > RELOGIN_MS) {
    token = login();
    loggedAt = Date.now();
  }
  const t = TARGETS[Math.floor(Math.random() * TARGETS.length)];
  const ids = data.idsByList[t.list];
  const id = ids[Math.floor(Math.random() * ids.length)];
  const res = http.get(`${BASE}${t.path.replace('{id}', id)}`, {
    ...auth(token),
    tags: { name: t.path, target: t.name, kind: t.kind },
  });
  if (!check(res, { '200': (r) => r.status === 200 })) unexpected.add(1);
}
