// S2. 목록 조회 (docs/scenario/performance.md §5 S2)
//
// 한 번에 목록 하나(TARGET)를 잰다. 대상별로 부하가 서로 섞이지 않게 하기 위해서다.
//   k6 run -e ADMIN_PW=<비밀번호> -e TARGET=inventory scripts/perf/k6/s2_list.js
//   k6 run -e ADMIN_PW=<비밀번호> -e TARGET=transactions -e VUS=1 -e DURATION=1m scripts/perf/k6/s2_list.js   # 느린 목록 점검용
//
// 환경 변수: TARGET(필수, 아래 TARGETS의 이름) VUS(50) DURATION(5m) SIZE(50), 나머지는 lib/common.js
// 앱은 scripts/perf/docker-compose.perf.yml 로 띄운다(SQL 콘솔 출력 끔 + /actuator/metrics 열림).
//
// 변형(variant)마다 요청 모양이 다르다. 결과는 variant 태그별로 나온다.
//   all        필터 없음, 1페이지
//   next       VU가 앞서 받은 nextCursor로 다음 페이지를 읽는다(깊은 페이지 비용 확인)
//   그 외      필터가 붙은 1페이지
// 필터 값은 setup()에서 실제 데이터로 정한다.
import http from 'k6/http';
import { fail } from 'k6';
import { Trend } from 'k6/metrics';
import {
  SERVER, adminLogin, auth, buildOptions, checkOk, periodParams, pick, requireAdminPw, selectTarget, url, vuToken,
} from './lib/common.js';
import { pollServerMetrics } from './lib/server_metrics.js';

const SIZE = Number(__ENV.SIZE || 50);
const TIMEOUT = '120s';

// 이름: 경로, 변형 목록. 변형은 [이름, 필터]
const TARGETS = {
  inventory: { path: '/inventory', variants: [
    ['all', {}], ['next', {}], ['warehouse', { warehouseId: 1 }], ['sku', { skuId: 'sku' }], ['keyword', { keyword: 'PERF-S00001' }]] },
  // 창고·구역이 필수다(#398). 구역은 setup에서 창고 1의 구역 중 하나로 정한다
  'by-section': { path: '/inventory/by-section', variants: [
    ['section', { warehouseId: 1, sectionId: 'section' }], ['next', { warehouseId: 1, sectionId: 'section' }], ['section-sku', { warehouseId: 1, sectionId: 'section', skuId: 'sku' }]] },
  'by-lot': { path: '/inventory/by-lot', variants: [
    ['all', {}], ['next', {}], ['warehouse', { warehouseId: 1 }], ['sku', { skuId: 'sku' }]] },
  // 창고가 필수다(#397)
  'low-stock': { path: '/inventory/low-stock', variants: [
    ['warehouse', { warehouseId: 1 }], ['warehouse2', { warehouseId: 2 }], ['next', { warehouseId: 1 }]] },
  transactions: { path: '/inventory/transactions', variants: [
    ['all', {}], ['next', {}], ['warehouse', { warehouseId: 1 }], ['sku', { skuId: 'sku' }], ['type', { transactionType: 'INBOUND' }]] },
  orders: { path: '/orders', variants: [
    ['all', {}], ['status', { status: 'REQUESTED' }], ['warehouse', { warehouseId: 1 }]] },
  outbounds: { path: '/outbounds', variants: [
    ['all', {}], ['status', { status: 'PICKING' }], ['warehouse', { warehouseId: 1 }]] },
  allocations: { path: '/allocations', variants: [
    ['all', {}], ['warehouse', { warehouseId: 1 }], ['sku', { skuId: 'sku' }]] },
  inbounds: { path: '/inbounds', variants: [
    ['all', {}], ['status', { status: 'COMPLETED' }], ['warehouse', { warehouseId: 1 }]] },
  'purchase-orders': { path: '/purchase-orders', variants: [
    ['all', {}], ['warehouse', { warehouseId: 1 }]] },
  skus: { path: '/products/skus', variants: [
    ['all', {}], ['next', {}], ['active', { isActive: true }], ['keyword', { keyword: 'PERF-S00001' }]] },
  // 문서 목록에는 없지만 S1 중 느린 것이 관찰돼 함께 잰다
  lots: { path: '/lots', variants: [
    ['all', {}], ['next', {}], ['sku', { skuId: 'sku' }]] },
};

const cfg = selectTarget(TARGETS);

const respItems = new Trend('resp_items'); // 응답 항목 수
const respBytes = new Trend('resp_bytes'); // 응답 본문 바이트

export const options = buildOptions('s2', 50, {
  // 목록 조회 기준: P95 2s, P99 3s
  http_req_duration: ['p(95)<2000', 'p(99)<3000'],
}, ['resp_items', 'resp_bytes', ...cfg.variants.map(([name]) => `http_req_duration{variant:${name}}`)]);

function usesFilter(value) {
  return cfg.variants.some(([, filter]) => Object.values(filter).includes(value));
}

function getItems(path, params, token) {
  const res = http.get(url(path, params), { ...auth(token), timeout: TIMEOUT });
  if (res.status !== 200) fail(`${path} 조회 실패 ${res.status}`);
  return res.json('data.items');
}

export function setup() {
  requireAdminPw();
  const token = adminLogin();

  const skuIds = [];
  if (usesFilter('sku')) {
    // SKU 목록은 커서 방식이라 페이지로 건너뛸 수 없다. SKU 코드 순과 역순 앞쪽, 등록순 앞뒤를 섞어 고른다.
    for (const sort of ['skuCode,asc', 'skuCode,desc', 'createdAt,asc', 'createdAt,desc']) {
      for (const item of getItems('/products/skus', { size: 100, sort }, token)) skuIds.push(item.skuId);
    }
  }
  const sectionId = usesFilter('section') ? getItems('/warehouses/1/sections', {}, token)[0].sectionId : null;
  return { skuIds, sectionId };
}

export function serverMetrics() {
  pollServerMetrics(SERVER, adminLogin());
}

let nextCursor = null; // next 변형이 이어서 읽을 커서(VU마다)

export default function (data) {
  const token = vuToken(adminLogin);
  const [name, filter] = pick(cfg.variants);
  const params = { ...periodParams(cfg.path), ...filter, size: SIZE };
  if (params.skuId === 'sku') params.skuId = pick(data.skuIds);
  if (params.sectionId === 'section') params.sectionId = data.sectionId;
  if (name === 'next' && nextCursor) params.cursor = nextCursor;

  const res = http.get(url(cfg.path, params), {
    ...auth(token),
    timeout: TIMEOUT,
    tags: { name: cfg.path, target: __ENV.TARGET, variant: name },
  });
  if (!checkOk(res)) return;
  if (name === 'all' || name === 'next') nextCursor = res.json('data.cursorInfo.nextCursor') || null;
  const items = res.json('data.items');
  respItems.add(Array.isArray(items) ? items.length : 0);
  respBytes.add(res.body.length);
}
