// 부하 중 서버 자원 지표를 5초마다 읽어 k6 결과(Trend)로 남긴다.
// 앱이 /actuator/metrics를 열어 둬야 한다: scripts/perf/docker-compose.perf.yml 로 앱을 띄운다.
// 엔드포인트가 막혀 있으면 지표 수집만 건너뛰고 부하 시나리오는 그대로 돈다.
import http from 'k6/http';
import { fail, sleep } from 'k6';
import { Trend } from 'k6/metrics';

const poolActive = new Trend('srv_hikari_active');   // 사용 중인 커넥션 수 (최대는 srv_hikari_max)
const poolPending = new Trend('srv_hikari_pending'); // 커넥션을 기다리는 스레드 수. 0이 아니면 풀이 모자란 것
const poolMax = new Trend('srv_hikari_max');
const processCpu = new Trend('srv_process_cpu');     // 앱 JVM의 CPU 사용률, 전체 코어 대비 0~1
const systemCpu = new Trend('srv_system_cpu');       // 앱이 도는 컨테이너가 보는 시스템 CPU, 0~1
const heapMb = new Trend('srv_heap_used_mb');

const INTERVAL_SEC = 5;

// 부하 VU 수에는 포함되지 않는 별도 1 VU. 스크립트는 serverMetrics라는 이름으로 함수를 export해야 한다
export const serverMetricsScenario = {
  executor: 'per-vu-iterations', vus: 1, iterations: 1, exec: 'serverMetrics', maxDuration: '24h',
};

// 요약에 나오게 하는, 항상 통과하는 임계값. avg·p(95)·max를 읽는다
export const serverMetricsThresholds = {};
for (const m of ['srv_hikari_active', 'srv_hikari_pending', 'srv_hikari_max', 'srv_process_cpu', 'srv_system_cpu', 'srv_heap_used_mb']) {
  serverMetricsThresholds[m] = ['max>=0'];
}

function read(base, token, name, query) {
  const res = http.get(`${base}/actuator/metrics/${name}${query || ''}`,
    { headers: { Authorization: `Bearer ${token}` }, tags: { name: 'actuator-metrics' }, responseCallback: http.expectedStatuses(200, 404) });
  if (res.status !== 200) return null;
  return res.json('measurements.0.value');
}

function add(trend, value, scale) {
  if (value !== null && value !== undefined) trend.add(value * (scale || 1));
}

// 5m, 30s, 1h 같은 k6 duration 문자열을 초로 바꾼다(단일 단위만 지원).
function durationSec(text) {
  const m = /^(\d+)(s|m|h)$/.exec(text);
  if (!m) fail(`DURATION은 30s, 5m, 1h 형식이어야 한다: ${text}`);
  return Number(m[1]) * { s: 1, m: 60, h: 3600 }[m[2]];
}

// 부하 시나리오와 같은 시간(DURATION, 기본 5m) 동안 지표를 읽는다.
export function pollServerMetrics(base, token) {
  const end = Date.now() + durationSec(__ENV.DURATION || '5m') * 1000;
  while (Date.now() < end) {
    add(poolActive, read(base, token, 'hikaricp.connections.active'));
    add(poolPending, read(base, token, 'hikaricp.connections.pending'));
    add(poolMax, read(base, token, 'hikaricp.connections.max'));
    add(processCpu, read(base, token, 'process.cpu.usage'));
    add(systemCpu, read(base, token, 'system.cpu.usage'));
    add(heapMb, read(base, token, 'jvm.memory.used', '?tag=area:heap'), 1 / (1024 * 1024));
    sleep(INTERVAL_SEC);
  }
}
