# 성능 테스트 스크립트

시나리오와 기준은 [`docs/scenario/performance.md`](../../docs/scenario/performance.md), 측정 결과는 `docs/performance/`에 있다.
각 파일의 옵션과 주의점은 파일 맨 위 설명을 본다. 모든 명령은 레포 루트에서 실행한다.

| 경로 | 하는 일 | 결과 문서 |
|---|---|---|
| `data/` | 측정용 데이터 만들기(아래 순서) | |
| `docker-compose.perf.yml` | 측정용 앱 설정(SQL 콘솔 출력 끔, 지표 열림, DB 선택) | |
| `k6/s1_single_get.js` | S1 단건 조회 부하 | `s1-results.md` |
| `k6/s2_list.js` | S2 목록 조회 부하 | `s2-results.md` |
| `k6/s9_dashboard.js` | S9 대시보드 부하 | `s9-results.md` |
| `k6/lib/` | k6 스크립트 공통 코드 | |
| `s4_concurrency.py` | S4 동시성 정합성(k6 대신 파이썬 스레드) | `s4-mysql-results.md` |
| `measure_api.py` | API별 쿼리 횟수·처리시간 전후 비교 | `n-plus-one.md` |

## 데이터 만들기

소규모는 1번만, 중규모는 1~4번을 순서대로 실행한다. 2~4번은 개발 DB가 아닌 측정 전용 DB(`wms_perf`)에서만 실행한다.

1. `data/seed_perf_small.py`: 서버 API로 소규모 데이터(SKU 1천, 이력 1만)를 만든다. 중규모면 앱을 `PERF_DB=wms_perf`로 띄운 뒤 실행한다.
2. `data/bulk_load_medium.sql`: SKU 5만, 재고 이력 1천만 건까지 SQL로 채운다. 같은 DB에 두 번 실행하지 않는다.
3. `data/bulk_load_medium_orders.sql`: 발주·배정·출고·입고 문서를 채운다. 같은 DB에 두 번 실행하지 않는다.
4. `data/rebuild_derived.sql`: 합계·재고 부족 같은 파생 데이터를 다시 만든다. **빼먹으면 목록이 틀린 결과를 낸다.** 여러 번 실행해도 된다.
