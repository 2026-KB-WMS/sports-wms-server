// S1. 단건 조회 (docs/scenario/performance.md §5 S1)
//
// 실행 (서버가 떠 있고 본사 관리자 계정이 있어야 한다)
//   k6 run -e ADMIN_PW=<비밀번호> scripts/perf/k6/s1_single_get.js
//   k6 run -e ADMIN_PW=<비밀번호> -e VUS=10 -e DURATION=30s scripts/perf/k6/s1_single_get.js   # 스크립트 점검용
//
// 환경 변수: VUS(100) DURATION(5m), 나머지는 lib/common.js
// 앱은 scripts/perf/docker-compose.perf.yml 로 띄운다(SQL 콘솔 출력 끔 + /actuator/metrics 열림).
//
// 대상 ID는 setup()에서 목록 API로 모은다. 첫 페이지만 쓰면 같은 행만 반복 조회해 캐시 효과가 생긴다.
// 목록이 커서 페이징이라 페이지를 건너뛸 수 없으므로, 정렬을 바꿔 가며 앞쪽 페이지를 읽어 서로 다른 행을 모은다.
import http from 'k6/http';
import { fail } from 'k6';
import {
  BASE, SERVER, adminLogin, auth, buildOptions, checkOk, periodParams, pick, requireAdminPw, url, vuToken,
} from './lib/common.js';
import { pollServerMetrics } from './lib/server_metrics.js';

const PAGES_PER_SORT = 5; // 정렬 하나당 최대로 읽을 페이지 수(size=100)

// ID를 모을 목록: 항목의 ID 필드와 정렬 필드(오름차순·내림차순을 모두 읽는다)
const LISTS = {
  '/inventory/by-lot': { idField: 'inventoryLotId', sorts: ['expiryDate', 'lotNumber'] },
  '/lots': { idField: 'lotId', sorts: ['expiryDate', 'lotNumber'] },
  '/orders': { idField: 'storeOrderId', sorts: ['requestedAt', 'orderNo'] },
  '/allocations': { idField: 'allocationId', sorts: ['allocatedAt', 'skuCode'] },
  '/outbounds': { idField: 'outboundId', sorts: ['createdAt', 'outboundNo'] },
  '/inbounds': { idField: 'inboundId', sorts: ['arrivedAt', 'inboundNo'] },
};

// 이름, ID를 가져올 목록, 단건 경로 템플릿, 구분(single | details)
const TARGETS = [
  { name: 'inventory', list: '/inventory/by-lot', path: '/inventory/{id}', kind: 'single' },
  { name: 'lot', list: '/lots', path: '/lots/{id}', kind: 'single' },
  { name: 'order', list: '/orders', path: '/orders/{id}', kind: 'single' },
  { name: 'order-details', list: '/orders', path: '/orders/{id}/details', kind: 'details' },
  { name: 'allocation', list: '/allocations', path: '/allocations/{id}', kind: 'single' },
  { name: 'outbound-details', list: '/outbounds', path: '/outbounds/{id}/details', kind: 'details' },
  { name: 'inbound-details', list: '/inbounds', path: '/inbounds/{id}/details', kind: 'details' },
];

export const options = buildOptions('s1', 100, {
  // 단건 조회 기준: P95 1s, P99 2s. /details는 상태 이력을 포함하므로 따로 판정한다.
  'http_req_duration{kind:single}': ['p(95)<1000', 'p(99)<2000'],
  'http_req_duration{kind:details}': ['p(95)<1000', 'p(99)<2000'],
}, TARGETS.map((t) => `http_req_duration{target:${t.name}}`));

function collectIds(path, token) {
  const { idField, sorts } = LISTS[path];
  const ids = [];
  for (const sort of sorts.flatMap((s) => [`${s},asc`, `${s},desc`])) {
    let cursor = null;
    for (let i = 0; i < PAGES_PER_SORT; i++) {
      const params = { size: 100, sort, ...periodParams(path), ...(cursor ? { cursor } : {}) };
      const res = http.get(url(path, params), auth(token));
      if (res.status !== 200) fail(`${path} 조회 실패 ${res.status} ${res.body}`);
      for (const item of res.json('data.items')) ids.push(item[idField]);
      cursor = res.json('data.cursorInfo.nextCursor');
      if (!cursor) break;
    }
  }
  if (ids.length === 0) fail(`${path}에 데이터가 없다. 시드를 먼저 실행한다.`);
  console.log(`${path}: ID ${ids.length}개 수집(정렬끼리 겹친 ID 포함)`);
  return ids;
}

export function setup() {
  requireAdminPw();
  const token = adminLogin();
  const idsByList = {};
  for (const path of Object.keys(LISTS)) idsByList[path] = collectIds(path, token);
  return { idsByList };
}

export function serverMetrics() {
  pollServerMetrics(SERVER, adminLogin());
}

export default function (data) {
  const token = vuToken(adminLogin);
  const t = pick(TARGETS);
  const id = pick(data.idsByList[t.list]);
  checkOk(http.get(`${BASE}${t.path.replace('{id}', id)}`, {
    ...auth(token),
    tags: { name: t.path, target: t.name, kind: t.kind },
  }));
}
