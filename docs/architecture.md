# 시스템 아키텍처

## 1. 전체 구성

```mermaid
flowchart LR
    user["본사 · 창고 · 점주<br/>브라우저"]
    client["sports-wms-client<br/>React Router"]
    subgraph compose["docker-compose"]
        app["wms-app<br/>Spring Boot :8080<br/>Caffeine 캐시 내장"]
        db[("wms-db<br/>MySQL 8.4 :3306")]
    end
    user --> client
    client -->|"/api/v1 · JSON · Bearer JWT"| app
    app -->|"JPA · JDBC · Flyway"| db
```

- 서버 앱 1개와 DB 1개로 된 모놀리스다. Redis, 메시지 큐, 스케줄러는 없다.
- 클라이언트는 별도 레포다. 개발 중에는 Vite 프록시가 `/api`를 서버로 넘긴다. **서버에는 CORS 설정이 없어**, 다른 도메인에서 직접 호출하려면 설정을 추가하거나 같은 도메인으로 묶어야 한다.
- 스키마는 앱이 시작할 때 Flyway가 적용하고, Hibernate는 검증만 한다(`ddl-auto: validate`).

## 2. 앱 내부 구조

도메인별 패키지로 나누고 각 도메인 안은 헥사고날 구조다. 패키지 트리는 루트 [`README.md`](../README.md)에 있다.

```mermaid
flowchart LR
    web["adapter/in/web<br/>Controller"] --> pin["application/port/in<br/>UseCase"]
    svc["application/service"] -->|구현| pin
    svc --> dom["domain<br/>모델 · 상태"]
    svc --> pout["application/port/out"]
    per["adapter/out/persistence<br/>JPA"] -->|구현| pout
    per --> db[("MySQL")]
    other["다른 도메인"] -.->|여기로만 호출| pin
```

아래 규칙은 `ArchitectureTest`(ArchUnit)가 테스트로 검사한다.

- `domain`은 Spring, JPA, 어댑터에 의존하지 않는다.
- `application`은 어댑터에 의존하지 않는다.
- 다른 도메인의 클래스는 `application.port.in`만 쓸 수 있다.
- JPA 연관관계를 쓰지 않는다. 참조는 `Long xxxId`다([ADR-005](adr/005-entity-reference-by-id.md)).

### 도메인 간 연동

| 종류 | 방식 | 예 |
|---|---|---|
| 쓰기 | 상대 도메인의 in port를 **같은 트랜잭션에서 동기 호출** | 입고 완료 → 재고 `receive`, 피킹 완료 → 재고 `ship` |
| 조회 | ID 기준 읽기 전용 쿼리 조인([ADR-007](adr/007-inventory-query-jpql-cross-domain-join.md)) | 출고 목록의 지점명·SKU |

- 재고 수량은 재고 도메인만 바꾼다. 입고와 출고는 `InventoryStockUseCase`로 요청하고, 수동 조정은 `InventoryAdjustmentUseCase`를 쓴다.
- `storeorder`와 `outbound`는 서로의 in port를 부른다. 발주 취소는 출고·할당을 정리해야 하고, 피킹·배송 완료는 발주 수량과 상태를 바꿔야 하기 때문이다.
- 이벤트를 쓰지 않으므로 한 곳이 실패하면 전체가 롤백된다. 대신 두 도메인을 따로 배포할 수 없다.

## 3. 요청 처리와 인증

1. `JwtAuthenticationFilter`가 토큰에서 사용자 ID를 꺼내 역할·상태·소속을 **요청마다 DB에서** 읽는다. 비활성화나 소속 변경이 다음 요청부터 적용된다([ADR-016](adr/016-reload-user-per-request.md)).
2. 역할은 `SecurityConfig`가, 담당 창고·지점과 작성자는 서비스가 검사한다([ADR-012](adr/012-authorization-check-placement.md)).
3. 응답은 `ApiResponse`로 감싸고, 예외는 `GlobalExceptionHandler`가 공통 형식으로 바꾼다([공통 API 규칙](api/conventions.md)).

액세스 토큰만 있고 만료는 1시간이다. 세션과 리프레시 토큰은 없다([ADR-011](adr/011-jwt-access-token-only.md)).

## 4. 핵심 흐름: 지점 발주 → 할당 → 출고

정상 흐름만 그렸다. 보류·취소·부분 종결은 [`domain/store-order.md`](domain/store-order.md)와 [`domain/outbound.md`](domain/outbound.md)를 본다.

```mermaid
sequenceDiagram
    actor S as 점주
    actor H as 본사
    actor W as 창고 관리자
    participant O as storeorder
    participant B as outbound
    participant I as inventory

    S->>O: 발주 등록 (REQUESTED)
    H->>O: 승인 (APPROVED), 창고 배정 (ASSIGNED)
    W->>B: 재고 할당
    B->>I: allocate (유통기한 빠른 로트부터)
    Note over I: 할당 수량 증가, 보유 수량은 그대로
    B->>O: 발주 항목 할당 수량 증가
    W->>B: 출고 생성 (READY), 피킹 시작 (PICKING)
    W->>B: 피킹 완료 (PICKED)
    B->>I: ship
    Note over I: 보유 수량을 차감하는 시점
    B->>O: 할당 수량 감소, 출고 수량 증가
    W->>B: 배송 시작 (SHIPPED), 배송 완료 (DELIVERED)
    B->>O: 전량 출고면 발주 COMPLETED
```

- **출고 과정에서 보유 재고가 줄어드는 시점은 피킹 완료 한 번뿐이다.** 할당은 예약이고 배송은 재고를 바꾸지 않는다.
- 재고가 모자라면 가용만큼만 할당하고 부족분을 응답으로 알린다([ADR-019](adr/019-allocation-partial-and-sku-select.md)).
- 재고가 들어오는 흐름(창고 발주 → 공급처 발주서 → 입고 검수·완료)은 [`domain/inbound.md`](domain/inbound.md)에 있다. 보유 수량은 입고 완료 때 늘어난다.

## 5. 정합성과 동시성

재고·할당·발주처럼 수량이나 상태가 바뀌는 업무 행은 비관적 락(`SELECT ... FOR UPDATE`)으로 잠근다. 낙관적 락은 쓰지 않는다([ADR-006](adr/006-inventory-pessimistic-lock.md)).

**재고 쪽 잠금 순서**: 구역 → 로트 → 재고 행 → (커밋 직전) SKU(공유 잠금) → SKU×창고 합계 → 구역 합계 → 재고 부족

- 경로마다 필요한 것만 잠그되 순서는 지킨다. 여러 행은 ID 오름차순이다. 반대로 잠그면 데드락이 난다.
- 출고·할당·발주 취소 경로는 지점 발주 헤더를 먼저 잠근 뒤 재고로 내려간다.
- 서비스별 락 목록과 데드락 점검 기록은 [`performance/concurrency-locks.md`](performance/concurrency-locks.md)에 있다.
- 업무 번호는 종류별 번호표 행을 잠가 발급한다([ADR-034](adr/034-document-no-sequence.md)).
- 잠금 실패는 409 `LOCK_CONFLICT`이며, 같은 요청을 다시 보내면 성공할 수 있다([ADR-035](adr/035-lock-conflict-error-code.md)).
- DB 격리 수준은 READ COMMITTED다([ADR-046](adr/046-read-committed-isolation.md)).
- H2에서는 드러나지 않고 MySQL에서만 나는 문제가 있었다. 락을 바꾸면 MySQL에서도 확인한다([S4 결과](performance/s4-mysql-results.md)).

## 6. 조회 성능

큰 목록과 대시보드는 원본을 매번 집계하지 않는다.

| 수단 | 대상 | 지연 |
|---|---|---|
| 합계·파생 테이블 | SKU×창고 재고([ADR-036](adr/036-inventory-sku-summary.md)), 재고 부족([040](adr/040-inventory-low-stock-table.md)), 구역×SKU 재고([041](adr/041-inventory-section-summary.md)), 월별 입출고([042](adr/042-monthly-flow-summary.md)) | 없음. 원본과 같은 트랜잭션에서 갱신 |
| 앱 메모리 캐시(Caffeine) | 본사 대시보드 요약·추이([045](adr/045-hq-dashboard-cache.md)) | 최대 30초 |
| 커서 페이징 | 재고 이력 등 큰 목록([032](adr/032-pagination-and-sorting.md)) | 없음 |

- 합계 테이블은 앱 코드가 맞춘다. **DB에서 원본 재고를 직접 고치면 합계가 어긋난다.**
- 캐시는 서버마다 따로다. 서버를 여러 대로 늘리면 새로고침할 때 본사 대시보드 값이 잠깐 달라 보일 수 있다.

측정 결과는 [`performance/`](performance/)에 있다.

## 7. 실행 환경

| 항목 | 현재 상태 |
|---|---|
| 로컬 실행 | 있음. `docker-compose.yml`로 앱과 MySQL 실행 |
| 이미지 빌드 | 있음. `Dockerfile` |
| 프로파일 | 기본(로컬)과 `prod`. `prod`는 DB 접속 정보와 `JWT_SECRET`을 환경 변수로 받는다 |
| 상태 확인 | `/actuator/health`. 요청별 처리 시간과 SQL 횟수는 앱 로그 |
| CI/CD | **없음.** 레포에 워크플로 파일이 없다 |
| 운영 배포, 백업, 모니터링·알림 | 레포에 설정이나 문서가 없음 |

`docker-compose.yml`은 로컬용이다. `prod` 프로파일을 켜지 않으므로 그대로 배포하면 **로컬 개발용 JWT 키를 쓰게 된다.**

## 8. 미결 항목

Notion 문서에서 넘어온 항목과 작성하며 확인한 공백이다. 결정하면 ADR을 쓰고 여기서 지운다.

- [ ] 운영 배포 플랫폼. Notion 초안은 EC2 + Docker Compose로 시작하고 필요하면 ECS로 옮기는 안이다.
- [ ] CI/CD 도입. Notion 초안은 GitHub Actions로 빌드 → 테스트 → 이미지 푸시다.
- [ ] 클라이언트와 서버를 같은 도메인으로 묶을지, 서버에 CORS를 열지
- [ ] 도메인 간 연동 일부를 이벤트나 메시지 큐로 분리할지. 현재는 전부 동기 호출이다.
- [ ] 리프레시 토큰·로그아웃 도입 시점
- [ ] Redis 도입 시점. 서버를 늘리거나 다른 기능에 필요해지면 다시 본다([ADR-045](adr/045-hq-dashboard-cache.md)).
