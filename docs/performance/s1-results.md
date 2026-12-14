# S1 단건 조회 측정 결과

[`scenario/performance.md`](../scenario/performance.md) S1을 k6로 실행한 결과다(#386). 소규모 데이터 기준선이며 검수용 수치가 아니다.

## 결과 요약

- 100 VU, 5분 본 측정에서 **단건 P95 388ms, P99 546ms로 합격**했다(기준 1s / 2s). 오류율은 0%다(18만 3천 건 중 0건).
- SQL 콘솔 출력(`WMS_APILOG_SHOWQUERIES`)을 켠 채 돌리면 서버가 주기적으로 멈춰 P95가 31초까지 나왔다. 측정 전에 반드시 끈다([아래](#sql-콘솔-출력의-영향)).
- 가장 느린 대상은 로트 단건 조회(P95 503ms)다. 다른 대상(P95 약 310ms)의 1.6배다.

## 환경과 방법

| 항목 | 값 |
|---|---|
| 실행일 | 2026-12-14 |
| 브랜치 | `develop` 기준 `feature/#386-perf-s1-k6-script` |
| 앱 | `docker-compose`의 `wms-app`(JDK 21), 커넥션 풀 설정 없음(HikariCP 기본 10), `WMS_APILOG_SHOWQUERIES=false`, `WMS_APILOG_SCREENSEPARATOR=false`(본 측정은 `.env` 덮어쓰기, 자원 지표 재측정은 `docker-compose.perf.yml`) |
| DB | MySQL 8.4.13 (`wms-db`) |
| 호스트 | 로컬 Windows 개발 PC 한 대. CPU 8코어, Docker에 할당된 메모리 약 9.6GB. k6·앱·DB를 같은 PC에서 실행 |
| 도구 | k6 v2.4.0, `scripts/perf/k6/s1_single_get.js` |
| 부하 | 100 VU, 5분, 요청 사이 대기 없음. VU마다 본사 관리자로 한 번 로그인(50분마다 재로그인) |
| 대상 선택 | 7종을 균등 확률로 고르고 ID는 무작위. ID는 목록 API(size=100)에서 전체 페이지에 걸쳐 최대 20페이지를 골고루 읽어 모음 |

데이터 규모(소규모, `scripts/perf/seed_perf_small.py`):

| 대상 | 전체 건수 | 수집한 ID |
|---|---|---|
| 재고(로트별) `/inventory/by-lot` | 9,574 | 1,974 |
| 로트 `/lots` | 8,540 | 1,940 |
| 지점 발주 `/orders` | 210 | 210 |
| 할당 `/allocations` | 486 | 486 |
| 출고 `/outbounds` | 147 | 147 |
| 입고 `/inbounds` | 287 | 287 |

`/inventory/{inventoryId}`의 ID는 `/inventory/by-lot`의 `inventoryLotId`다.

## 본 측정 결과 (2026-12-14, 100 VU로 5분간 부하)

판정은 단건(`/details` 제외)과 `/details`를 따로 하고, 둘 다 P95 ≤ 1s, P99 ≤ 2s다.

| 구분 | 평균 | P95 | P99 | 최대 | 판정 |
|---|---|---|---|---|---|
| 단건 | 173ms | **388ms** | **546ms** | 1.69s | 합격 |
| `/details` | 150ms | **315ms** | **432ms** | 1.29s | 합격 |
| 전체 | 164ms | 359ms | 510ms | 1.74s | |

대상별:

| 대상 | 평균 | P95 | P99 | 최대 |
|---|---|---|---|---|
| `GET /inventory/{id}` | 144ms | 310ms | 421ms | 1.28s |
| `GET /lots/{id}` | 255ms | 503ms | 675ms | 1.69s |
| `GET /orders/{id}` | 147ms | 310ms | 421ms | 1.24s |
| `GET /orders/{id}/details` | 151ms | 317ms | 430ms | 1.29s |
| `GET /allocations/{id}` | 147ms | 310ms | 427ms | 1.35s |
| `GET /outbounds/{id}/details` | 147ms | 313ms | 435ms | 1.26s |
| `GET /inbounds/{id}/details` | 152ms | 315ms | 430ms | 1.23s |

- 요청 183,153건, 처리량 초당 604건, 오류율(200이 아닌 응답) 0.00%.
- 종료 직후 컨테이너 사용량: 앱 메모리 835MiB, DB 메모리 469MiB. 부하 중 CPU·커넥션 풀 사용률은 아래 "서버 자원 지표"에서 따로 쟀다.

## 서버 자원 지표 (같은 날 재측정, 100 VU 5분)

`scripts/perf/docker-compose.perf.yml`로 앱을 띄우고(SQL 콘솔 출력 끔, `/actuator/metrics` 열림) k6가 5초마다 읽은 값이다. 응답시간은 본 측정과 같은 조건의 재실행이다.

| 지표 | 평균 | P95 | 최대 | 해석 |
|---|---|---|---|---|
| 커넥션 풀 사용 중 (`srv_hikari_active`) | 9.5 | 10 | **10 (최대 10)** | 풀이 거의 항상 가득 참 |
| 커넥션을 기다리는 스레드 (`srv_hikari_pending`) | **83.8** | 89 | 90 | 100 VU 중 약 84개 요청이 커넥션을 기다림 |
| 앱 JVM CPU (`srv_process_cpu`) | 48% | 57% | 63% | 전체 코어 대비 |
| 시스템 CPU (`srv_system_cpu`) | 86% | 88% | 89% | k6·앱·DB가 같은 PC를 씀 |
| 힙 사용량 (`srv_heap_used_mb`) | 174MB | 236MB | 247MB | 여유 큼 |

| 구분 | P95 | P99 | 판정 |
|---|---|---|---|
| 단건 | 442ms | 633ms | 합격 |
| `/details` | 359ms | 498ms | 합격 |

- 처리량 초당 532건, 오류율 0% (162,948건). 본 측정(초당 604건, 단건 P95 388ms)보다 약간 느린데, 지표를 읽는 요청과 실행 간 편차 범위로 본다.
- 커넥션 풀이 가득 차고 대기 스레드가 84개인 것은 사실이다. 그러나 이것이 병목의 원인인지는 아래 "커넥션 풀 크기 비교"로 따로 확인했고, **풀을 늘려도 거의 달라지지 않았다.** 풀 대기는 원인이 아니라 CPU 포화의 결과로 보인다.
- 시스템 CPU 86%는 k6·앱·DB가 같은 PC를 쓰는 영향이 섞여 앱이 쓰는 몫만 따로 알 수 없다.
- DB 컨테이너의 CPU는 이번에 수집하지 않았다(`docker stats`를 따로 읽어야 한다).

## 커넥션 풀 크기 비교 (100 VU, 60초)

풀 크기(`spring.datasource.hikari.maximum-pool-size`)만 바꾸고 나머지는 같게 했다. 크기마다 앱을 새로 띄우고 워밍업 20초(20 VU) 뒤 100 VU로 60초 측정했다. MySQL `max_connections`는 151이다.

| 풀 크기 | 단건 P95 | 단건 P99 | `/details` P95 | 처리량 | 풀 사용 중(평균) | 대기 스레드(평균) | 시스템 CPU | 앱 CPU |
|---|---|---|---|---|---|---|---|---|
| 10 (기본) | 649ms | 991ms | 540ms | 359/s | 9.6 | 86 | 89% | 60% |
| 20 | 618ms | 871ms | 516ms | 347/s | 19.0 | 70 | 93% | 63% |
| 40 | 720ms | 1021ms | 676ms | 288/s | 32.2 | 17 | 93% | 67% |
| 80 | 549ms | 762ms | 532ms | 397/s | 52.1 | 0 | 94% | 60% |

- 오류율은 모두 0%다.
- **풀을 10에서 80으로 늘려 대기 스레드가 86개에서 0개가 됐는데도 응답시간과 처리량은 일정한 방향으로 좋아지지 않았다**(P95 549~720ms, 처리량 288~397/s가 풀 크기 순서와 무관하게 섞임). 풀 크기를 바꾼 효과보다 실행 간 편차(같은 조건 5분 측정끼리도 처리량이 532~604/s)가 더 크다.
- 시스템 CPU가 모든 경우에 89~94%라서 한계는 **이 PC의 CPU**로 보인다. k6가 100 VU를 만들고, 앱이 요청을 처리하고, MySQL이 쿼리를 도는 것을 8코어가 함께 맡는다. 풀을 늘려 DB에 보내는 쿼리가 많아져도 CPU가 이미 차 있어 더 처리하지 못한다.
- 따라서 **지금은 풀 크기를 바꿀 근거가 없다.** 앱·DB·k6를 다른 머신으로 나눈 환경(문서 §9 2번)에서 다시 비교한다. 60초 측정이라 편차가 큰 점도 감안한다.

## SQL 콘솔 출력의 영향

같은 스크립트·같은 부하(100 VU)에서 `WMS_APILOG_SHOWQUERIES`만 바꿔 비교했다.

| 실행 | SQL 출력 | 시간 | 단건 P95 / P99 | 처리량 | 비고 |
|---|---|---|---|---|---|
| 1 | 켬 | 5분 | 31.5s / 38.9s | 초당 25건 | 불합격 |
| 2 | 끔 | 60초 | 0.92s / 1.53s | 초당 249건 | 앱 재시작 직후라 JVM이 덜 데워진 상태 |
| 3 | 끔 | 5분 | **0.39s / 0.55s** | 초당 604건 | 본 측정 |

- 1번에서는 완료 건수가 20초 이상 늘지 않다가 한꺼번에 오르는 정지가 반복됐다. 서버 로그(`ApiTimingFilter`)의 처리시간은 P95 864ms, 최대 9.7s였는데 k6는 P95 31s를 쟀으므로, 지연은 요청이 처리되기 전의 대기였다. 로그 출력(Docker 콘솔)이 병목으로 보이며, 끄자 같은 조건에서 사라졌다. 콘솔 출력의 어느 지점에서 막히는지까지는 확인하지 않았다.
- 요청별 한 줄 로그(`ApiTimingFilter`, `queries=N`)는 켜 둔 상태로 2·3번을 측정했고 영향이 작았다.
- 2번과 3번의 차이(P95 0.92s → 0.39s)는 재시작 직후의 워밍업 영향으로 추정하지만 따로 검증하지 않았다. 본 측정 전에 워밍업 구간을 두는 것이 낫다.
- `docker-compose.yml`은 두 옵션의 기본값이 `true`이고 `.env`에도 `true`로 적혀 있다. 측정 때는 `.env`를 바꾸거나 `WMS_APILOG_SHOWQUERIES=false WMS_APILOG_SCREENSEPARATOR=false docker-compose up -d app`으로 덮어쓴다.

## 해석과 한계

- 로컬 PC 한 대에서 k6·앱·DB가 CPU를 나눠 쓰고, 데이터가 소규모(SKU 1천)이므로 **S8의 중규모·목표 규모 비교 기준선**으로만 쓴다.
- 로트 단건 조회는 요청당 쿼리가 6개 이상 나간다(로그의 `queries=N`으로 확인, 사용처별 쿼리 수는 [`n-plus-one.md`](n-plus-one.md) 참고). 다른 대상보다 1.6배 느리고, 데이터가 커지면 가장 먼저 기준에 가까워질 후보다.
- 모든 호출이 본사 관리자 계정이다. 창고 관리자·점주 계정은 조회 범위 제한 쿼리가 추가돼 느릴 수 있으나 이번에 재지 않았다.
- 같은 ID를 반복 조회하는 비율은 대상별로 다르다. 발주·할당·출고·입고는 ID를 전부 쓰므로(147~486개) 캐시 효과(DB 버퍼 풀)가 재고·로트(약 2천 개)보다 클 수 있다.

## 재실행

앱을 `docker-compose -f docker-compose.yml -f scripts/perf/docker-compose.perf.yml up -d app`으로 띄운다(SQL 출력 끔 + 지표 열림).

```powershell
$env:Path = [System.Environment]::GetEnvironmentVariable("Path","Machine") + ";" + [System.Environment]::GetEnvironmentVariable("Path","User")
$pw = (Select-String -Path .env -Pattern '^WMS_ADMIN_PASSWORD=(.*)$').Matches[0].Groups[1].Value.Trim('"')
k6 run -e ADMIN_PW=$pw scripts/perf/k6/s1_single_get.js
```

스크립트 점검은 `-e VUS=10 -e DURATION=30s`를 붙인다. 실행 전에 `docker exec wms-app printenv WMS_APILOG_SHOWQUERIES`가 `false`인지 확인한다.
