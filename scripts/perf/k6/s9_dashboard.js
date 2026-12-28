// S9. 대시보드 집계 (docs/scenario/performance.md §5 S9)
//
// 한 번에 대시보드 하나(TARGET)를 잰다. 대상별로 부하가 서로 섞이지 않게 하기 위해서다.
//   k6 run -e ADMIN_PW=<비밀번호> -e TARGET=hq-summary scripts/perf/k6/s9_dashboard.js
//   k6 run -e ADMIN_PW=<비밀번호> -e TARGET=wh-summary -e VUS=1 -e DURATION=1m scripts/perf/k6/s9_dashboard.js   # 점검용
//
// 환경 변수: TARGET(필수, 아래 TARGETS의 이름) VUS(20) DURATION(5m) WM_USERS(30), 나머지는 lib/common.js
// 앱은 scripts/perf/docker-compose.perf.yml 로 띄운다(SQL 콘솔 출력 끔 + /actuator/metrics 열림).
//
// 창고 관리자 대시보드는 VU마다 부하용 창고 관리자(perfwm01~, 비밀번호는 아이디 + '!')로 로그인해 담당 창고를 본다.
// 대시보드는 Notion에 기준이 없어 단건 조회 기준(P95 1s, P99 2s)을 가정한다.
import http from 'k6/http';
import {
  SERVER, adminLogin, auth, buildOptions, checkOk, login, pick, requireAdminPw, selectTarget, url, vuToken,
} from './lib/common.js';
import { pollServerMetrics } from './lib/server_metrics.js';

const WM_USERS = Number(__ENV.WM_USERS || 30);

// 변형은 [이름, 쿼리 파라미터]
const TARGETS = {
  'hq-summary': { path: '/dashboard/hq/summary', login: adminLogin, variants: [['default', {}]] },
  'hq-trends': { path: '/dashboard/hq/trends', login: adminLogin, variants: [
    ['all', { months: 12 }], ['warehouse', { months: 12, warehouseId: 1 }]] },
  'wh-summary': { path: '/dashboard/warehouse/summary', login: warehouseManagerLogin, variants: [['default', {}]] },
};

const cfg = selectTarget(TARGETS);

export const options = buildOptions('s9', 20, {
  // 단건 조회 기준을 가정: P95 1s, P99 2s
  http_req_duration: ['p(95)<1000', 'p(99)<2000'],
}, cfg.variants.map(([name]) => `http_req_duration{variant:${name}}`));

function warehouseManagerLogin() {
  const id = `perfwm${String(((__VU - 1) % WM_USERS) + 1).padStart(2, '0')}`;
  return login(id, `${id}!`);
}

export function setup() {
  requireAdminPw();
}

export function serverMetrics() {
  pollServerMetrics(SERVER, adminLogin());
}

export default function () {
  const token = vuToken(cfg.login);
  const [name, params] = pick(cfg.variants);
  checkOk(http.get(url(cfg.path, params), {
    ...auth(token),
    timeout: '120s',
    tags: { name: cfg.path, target: __ENV.TARGET, variant: name },
  }));
}
