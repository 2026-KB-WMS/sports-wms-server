// S2. 목록 조회 (docs/scenario/performance.md §5 S2)
//
// 한 번에 목록 하나(TARGET)를 잰다. 대상별로 부하가 서로 섞이지 않게 하기 위해서다.
//   k6 run -e ADMIN_PW=<비밀번호> -e TARGET=inventory scripts/perf/k6/s2_list.js
//   k6 run -e ADMIN_PW=<비밀번호> -e TARGET=transactions -e VUS=1 -e DURATION=1m scripts/perf/k6/s2_list.js   # 느린 목록 점검용
//
// 환경 변수: TARGET(필수, 아래 TARGETS의 name) BASE_URL ADMIN_ID ADMIN_PW(필수) VUS(50) DURATION(5m) SIZE(50)
//   PERIOD_END(기본 현재 시각, 예 2026-11-26T00:00:00Z) 기간 필수 목록의 기준 시각. 대량 적재 이력은 적재일 이전에만 있어 그 구간을 잴 때 지정한다
// 앱은 scripts/perf/docker-compose.perf.yml 로 띄운다(SQL 콘솔 출력 끔 + /actuator/metrics 열림).
//
// 변형(variant)마다 요청 모양이 다르다. 결과는 variant 태그별로 나온다.
//   all        필터 없음, 1페이지
//   deep       필터 없음, 뒤쪽 페이지(전체의 80% 지점). offset 비용을 본다
//   next       커서 페이징 목록에서 필터 없이, VU가 앞서 받은 nextCursor로 다음 페이지를 읽는다
//   그 외      필터가 붙은 1페이지
// 필터 값은 setup()에서 실제 데이터로 정한다. 페이징이 없는 목록(low-stock)은 응답 건수·바이트를 기록한다.
import http from 'k6/http';
import { check, fail } from 'k6';
import { Counter, Trend } from 'k6/metrics';
import { pollServerMetrics } from './lib/server_metrics.js';

const BASE = (__ENV.BASE_URL || 'http://localhost:8080') + '/api/v1';
const ADMIN_ID = __ENV.ADMIN_ID || 'admin';
const ADMIN_PW = __ENV.ADMIN_PW;
const TARGET = __ENV.TARGET;
const SIZE = Number(__ENV.SIZE || 50);
const RELOGIN_MS = 50 * 60 * 1000;

// 필터 값이 'sku'면 setup에서 모은 SKU ID 중 하나를, 'section'이면 setup에서 정한 구역 ID를 쓴다.
// 이름, 경로, 페이징 여부, 변형 목록. 변형은 [이름, 필터]
const TARGETS = {
  inventory: { path: '/inventory', cursor: true, variants: [
    ['all', {}], ['next', {}], ['warehouse', { warehouseId: 1 }], ['sku', { skuId: 'sku' }], ['keyword', { keyword: 'PERF-S00001' }]] },
  // 창고·구역이 필수다(#398). 구역은 setup에서 창고 1의 구역 중 하나로 정한다
  'by-section': { path: '/inventory/by-section', cursor: true, variants: [
    ['section', { warehouseId: 1, sectionId: 'section' }], ['next', { warehouseId: 1, sectionId: 'section' }], ['section-sku', { warehouseId: 1, sectionId: 'section', skuId: 'sku' }]] },
  // 커서 페이징(#407). next는 VU마다 앞 응답의 nextCursor로 계속 다음 페이지를 읽는다(깊은 페이지 대신)
  'by-lot': { path: '/inventory/by-lot', cursor: true, variants: [
    ['all', {}], ['next', {}], ['warehouse', { warehouseId: 1 }], ['sku', { skuId: 'sku' }]] },
  // 창고가 필수이고 페이징된다(#397)
  'low-stock': { path: '/inventory/low-stock', cursor: true, variants: [
    ['warehouse', { warehouseId: 1 }], ['warehouse2', { warehouseId: 2 }], ['next', { warehouseId: 1 }]] },
  transactions: { path: '/inventory/transactions', cursor: true, variants: [
    ['all', {}], ['next', {}], ['warehouse', { warehouseId: 1 }], ['sku', { skuId: 'sku' }], ['type', { transactionType: 'INBOUND' }]] },
  orders: { path: '/orders', cursor: true, variants: [
    ['all', {}], ['status', { status: 'REQUESTED' }], ['warehouse', { warehouseId: 1 }]] },
  outbounds: { path: '/outbounds', cursor: true, variants: [
    ['all', {}], ['status', { status: 'PICKING' }], ['warehouse', { warehouseId: 1 }]] },
  allocations: { path: '/allocations', cursor: true, variants: [
    ['all', {}], ['warehouse', { warehouseId: 1 }], ['sku', { skuId: 'sku' }]] },
  inbounds: { path: '/inbounds', cursor: true, variants: [
    ['all', {}], ['status', { status: 'COMPLETED' }], ['warehouse', { warehouseId: 1 }]] },
  'purchase-orders': { path: '/purchase-orders', cursor: true, variants: [
    ['all', {}], ['warehouse', { warehouseId: 1 }]] },
  skus: { path: '/products/skus', cursor: true, variants: [
    ['all', {}], ['next', {}], ['active', { isActive: true }], ['keyword', { keyword: 'PERF-S00001' }]] },
  // 문서 목록에는 없지만 S1 중 느린 것이 관찰돼 함께 잰다
  lots: { path: '/lots', cursor: true, variants: [
    ['all', {}], ['next', {}], ['sku', { skuId: 'sku' }]] },
};

const cfg = TARGETS[TARGET];
if (!cfg) fail(`TARGET은 ${Object.keys(TARGETS).join(', ')} 중 하나여야 한다: ${TARGET}`);

// 시간 기록 목록은 기간이 필수다(업무 문서 최대 92일, 재고 이력 최대 30일). 최근 기간을 모든 변형에 붙인다.
const PERIODS = {
  '/orders': ['requestedFrom', 'requestedTo', 89],
  '/outbounds': ['createdFrom', 'createdTo', 89],
  '/allocations': ['allocatedFrom', 'allocatedTo', 89],
  '/inbounds': ['arrivedFrom', 'arrivedTo', 89],
  '/purchase-orders': ['createdFrom', 'createdTo', 89],
  '/inventory/transactions': ['createdFrom', 'createdTo', 29],
};

function periodParams(path) {
  const p = PERIODS[path];
  if (!p) return {};
  const iso = (d) => d.toISOString().slice(0, 19);
  const now = __ENV.PERIOD_END ? new Date(__ENV.PERIOD_END) : new Date();
  return { [p[0]]: iso(new Date(now.getTime() - p[2] * 86400000)), [p[1]]: iso(new Date(now.getTime() + 86400000)) };
}

const unexpected = new Counter('unexpected_status');
const respItems = new Trend('resp_items'); // 응답 항목 수
const respBytes = new Trend('resp_bytes'); // 응답 본문 바이트

http.setResponseCallback(http.expectedStatuses(200));

const thresholds = {
  // 목록 조회 기준: P95 2s, P99 3s
  http_req_duration: ['p(95)<2000', 'p(99)<3000'],
  http_req_failed: ['rate<0.001'],
  resp_items: ['max>=0'],
  resp_bytes: ['max>=0'],
};
for (const [name] of cfg.variants) thresholds[`http_req_duration{variant:${name}}`] = ['max>=0'];
for (const m of ['srv_hikari_active', 'srv_hikari_pending', 'srv_hikari_max', 'srv_process_cpu', 'srv_system_cpu', 'srv_heap_used_mb']) {
  thresholds[m] = ['max>=0'];
}

export const options = {
  scenarios: {
    s2: { executor: 'constant-vus', vus: Number(__ENV.VUS || 50), duration: __ENV.DURATION || '5m' },
    server_metrics: { executor: 'per-vu-iterations', vus: 1, iterations: 1, exec: 'serverMetrics', maxDuration: '24h' },
  },
  thresholds,
  setupTimeout: '10m', // 중규모 이상에서는 느린 목록의 총 건수 확인만으로도 오래 걸린다
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

function login() {
  const res = http.post(`${BASE}/auth/login`, JSON.stringify({ loginId: ADMIN_ID, password: ADMIN_PW }),
    { headers: { 'Content-Type': 'application/json' }, tags: { name: 'login' } });
  if (res.status !== 200) fail(`로그인 실패 ${res.status} ${res.body}`);
  return res.json('data.accessToken');
}

function auth(token) {
  return { headers: { Authorization: `Bearer ${token}` }, timeout: '120s' };
}

function query(params) {
  return Object.entries(params).map(([k, v]) => `${k}=${encodeURIComponent(v)}`).join('&');
}

export function setup() {
  if (!ADMIN_PW) fail('ADMIN_PW 환경 변수가 필요하다 (-e ADMIN_PW=...)');
  const token = login();

  // SKU 필터용 ID: 전체 범위에 퍼진 SKU 100페이지 중 일부에서 뽑는다
  const skuIds = [];
  if (cfg.variants.some(([, f]) => Object.values(f).includes('sku'))) {
    // SKU 목록은 커서 방식이라 페이지로 건너뛸 수 없다. SKU 코드 순과 역순 앞쪽, 등록순 앞쪽을 섞어 고른다.
    for (const sort of ['skuCode,asc', 'skuCode,desc', 'createdAt,asc', 'createdAt,desc']) {
      const res = http.get(`${BASE}/products/skus?size=100&sort=${sort}`, auth(token));
      if (res.status !== 200) fail(`SKU 조회 실패 ${res.status}`);
      for (const item of res.json('data.items')) skuIds.push(item.skuId);
    }
  }

  // deep 변형의 페이지: 필터 없는 목록의 총 페이지 수를 한 번 읽어 80% 지점으로 정한다
  let deepPage = 1;
  if (cfg.paged && cfg.variants.some(([n]) => n === 'deep')) {
    const res = http.get(`${BASE}${cfg.path}?${query({ ...periodParams(cfg.path), size: SIZE, page: 1 })}`, auth(token));
    if (res.status !== 200) fail(`${cfg.path} 조회 실패 ${res.status}`);
    const totalPages = res.json('data.pageInfo.totalPages');
    deepPage = Math.max(1, Math.floor(totalPages * 0.8));
    console.log(`${cfg.path}: 총 ${res.json('data.pageInfo.totalElements')}건, ${totalPages}페이지(size=${SIZE}), deep=${deepPage}페이지`);
  }
  let sectionId = null;
  if (cfg.variants.some(([, f]) => Object.values(f).includes('section'))) {
    const res = http.get(`${BASE}/warehouses/1/sections`, auth(token));
    if (res.status !== 200) fail(`구역 조회 실패 ${res.status}`);
    sectionId = res.json('data.items')[0].sectionId;
  }
  return { skuIds, deepPage, sectionId };
}

export function serverMetrics() {
  pollServerMetrics(BASE.replace('/api/v1', ''), login(), durationSec(__ENV.DURATION || '5m'));
}

function durationSec(text) {
  const m = /^(\d+)(s|m|h)$/.exec(text);
  if (!m) fail(`DURATION은 30s, 5m, 1h 형식이어야 한다: ${text}`);
  return Number(m[1]) * { s: 1, m: 60, h: 3600 }[m[2]];
}

let token = null;
let loggedAt = 0;
let nextCursor = null; // 커서 페이징 목록의 next 변형이 이어서 읽을 커서(VU마다)

export default function (data) {
  if (!token || Date.now() - loggedAt > RELOGIN_MS) {
    token = login();
    loggedAt = Date.now();
  }
  const [name, filter] = cfg.variants[Math.floor(Math.random() * cfg.variants.length)];
  const params = { ...periodParams(cfg.path) };
  for (const [k, v] of Object.entries(filter)) {
    params[k] = v === 'sku' ? data.skuIds[Math.floor(Math.random() * data.skuIds.length)]
      : v === 'section' ? data.sectionId : v;
  }
  if (cfg.paged) {
    params.size = SIZE;
    params.page = name === 'deep' ? data.deepPage : 1;
  }
  if (cfg.cursor) {
    params.size = SIZE;
    if (name === 'next' && nextCursor) params.cursor = nextCursor;
  }
  const res = http.get(`${BASE}${cfg.path}?${query(params)}`, {
    ...auth(token),
    tags: { name: cfg.path, target: TARGET, variant: name },
  });
  if (!check(res, { '200': (r) => r.status === 200 })) {
    unexpected.add(1);
    return;
  }
  if (cfg.cursor && (name === 'all' || name === 'next')) {
    nextCursor = res.json('data.cursorInfo.nextCursor') || null;
  }
  const items = res.json('data.items');
  respItems.add(Array.isArray(items) ? items.length : 0);
  respBytes.add(res.body.length);
}
