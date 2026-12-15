# 아키텍처 상세

README에서는 핵심 구조만 빠르게 파악할 수 있도록 요약하고, 이 문서에서 각 설계의 경계와 현재 구현 범위를 설명합니다.

## 백엔드 구조

백엔드는 단일 Gradle 모듈의 Spring Boot 모놀리스입니다. 상품, 주문, 사용자, 대기열 기능을 하나의 애플리케이션으로 빌드하고 배포합니다. 소스는 도메인별 패키지로 묶고, 각 기능 안에서는 컨트롤러가 HTTP 요청과 응답을, 서비스가 비즈니스 규칙과 트랜잭션을, 리포지토리가 데이터 접근을 담당하는 레이어드 구조를 사용합니다.

- **주문과 재고의 정합성**을 하나의 MariaDB 트랜잭션으로 보장할 수 있습니다. `OrderService.order()`는 재고 차감과 주문 저장을 같은 트랜잭션에서 수행하므로 주문 저장이 실패해 롤백되면 재고 차감도 함께 취소됩니다. 주문과 재고를 각각의 데이터 저장소를 가진 서비스로 분리하면 두 변경 사이의 부분 실패와 재시도를 별도로 설계해야 합니다.
- **기능 단위 변경**에 필요한 코드를 같은 패키지에서 찾을 수 있습니다. 예를 들어 주문 API를 변경할 때 `domain/order`에서 `OrderController`, `OrderService`, `OrderRepository`를 함께 살펴볼 수 있습니다. 인증, 예외 처리, 응답 형식 등 여러 기능이 공유하는 코드는 `global`에 둡니다.

## 설계 목표

E-Shop의 주문 경로는 다음 불변조건을 우선합니다.

1. 재고는 음수가 될 수 없고 실제 재고보다 많이 판매할 수 없다.
2. Redis 락 대기 중에는 DB 트랜잭션과 커넥션을 점유하지 않는다.
3. 같은 사용자의 동일 요청은 새 주문을 만들지 않는다.
4. 주문 생성이 DB 커밋 전에 실패하면 같은 멱등성 키로 재시도할 수 있다.
5. DB 커밋 전에는 상품 캐시를 제거하지 않는다.
6. 주문 취소 전에는 요청 사용자와 주문 소유자가 같은지 확인한다.

## 주문 생성 흐름

```mermaid
sequenceDiagram
    actor User
    participant Security as JwtAuthenticationFilter
    participant Queue as WaitingQueueService
    participant Idempotency as OrderIdempotencyService
    participant Redis
    participant Facade as RedissonLockStockFacade
    participant Service as OrderService
    participant DB as MariaDB

    User->>Security: POST /api/orders
    Security->>Idempotency: userId + productId + Idempotency-Key
    Idempotency->>Redis: 완료 응답 조회
    alt 완료 응답 존재
        Idempotency-->>User: 저장된 orderId 반환
    else 새 요청
        Idempotency->>Facade: order(...)
        Facade->>Redis: product:stock:{productId} 락
        Facade->>DB: 완료 주문 재확인
        Facade->>Queue: isAllowed(userId, productId)
        Queue->>Redis: 상품별 active 권한 확인
        alt 활성 권한 없음
            Queue-->>User: QUEUE_WAITING
        else 진입 허용
            Facade->>Service: 락 획득 후 호출
            Service->>DB: 재고 차감 + 주문 저장
            DB-->>Service: 쓰기 결과
            Service->>Redis: commit 이후 상품 캐시 제거
            Service-->>Facade: 트랜잭션 완료
            Facade->>Redis: 락 보유 중 상품 활성 권한 소비
            Facade->>Redis: 락 해제
            Idempotency->>Redis: 완료 응답 저장
            Idempotency-->>User: 201 Created
        end
    end
```

### 락과 트랜잭션 경계

`RedissonLockStockFacade`가 상품 ID 기반 락을 먼저 획득한 뒤 `OrderService.order()`를 호출합니다. DB 트랜잭션은 서비스 메서드에 있으므로 락을 기다리는 동안 HikariCP 커넥션을 점유하지 않습니다.

- 락 키: `product:stock:{productId}`
- 최대 대기 시간: 기본 10초
- lease: 지정하지 않고 Redisson watchdog으로 소유 중인 락을 갱신
- 해제 조건: 실제 획득했고 현재 스레드가 소유한 경우
- 인터럽트: `Thread.currentThread().interrupt()`로 상태 복구
- 대기열 권한 소비: 주문이 실제로 생성된 경우에만 락을 보유한 채 소비합니다. 재고 부족 같은 실패는 권한을 남겨 같은 입장권으로 다시 주문할 수 있고, 같은 사용자의 다른 키 요청은 소비 결과를 본 뒤 권한을 확인하므로 입장권 하나로 주문 하나만 생성됩니다.
- 낙관적 버전: `Product`의 `@Version`이 상품 락 밖의 가격 변경이나 락 장애로 겹친 쓰기의 오래된 덮어쓰기를 거부하고 API는 409 `CONCURRENT_UPDATE`로 응답합니다.
- 주문 취소: 요청자가 소유한 주문인지 상품 락 획득 전에 확인하며, 없는 주문과 타인 주문은 같은 404 `ORDER_NOT_FOUND`로 응답합니다.

watchdog과 DB 재고 제약의 결정은 [ADR-0004](adr/0004-protect-stock-with-watchdog-and-check.md), 기존 MariaDB 테이블의 CHECK 확인·적용 절차는 [재고 보호 문서](stock-protection.md)에 기록합니다.

### 멱등성 상태

```text
Redis 조회
  ├─ 완료 JSON → 요청 fingerprint 검증 후 기존 응답 반환
  └─ 키 없음 또는 읽을 수 없는 값 → DB 완료 주문 조회
       ├─ 완료 주문 존재 → 요청 fingerprint 검증 후 기존 응답 반환
       └─ 완료 주문 없음 → 상품 락 경로 진행
            ├─ 주문 성공 → 완료 응답 캐시
            └─ 주문 실패 → Redis에 남는 상태 없음 → 클라이언트 재시도 가능
```

Redis는 완료 응답 캐시일 뿐입니다. 같은 키의 동시 요청은 상품 락 안에서 DB 완료 주문을 다시 확인하고, DB 유일 제약과 저장된 fingerprint로 기존 결과 복구 또는 요청 충돌을 판정합니다. 실제로 중복 요청을 합치지 못하던 `PROCESSING` 처리 표시는 #55에서 제거했습니다.

키 형식, TTL, payload 충돌과 장애 처리 계약은 [주문 멱등성 문서](order-idempotency.md)에 기록합니다. DB 유일 제약을 사용한 배경은 [ADR-0005](adr/0005-persist-order-idempotency-in-database.md), 처리 표시를 제거한 배경은 [ADR-0011](adr/0011-remove-order-idempotency-processing-marker.md)에서 확인할 수 있습니다.

## 주문 취소

취소 요청은 주문에서 상품 ID를 찾고 같은 상품 락을 획득한 뒤 처리합니다. `OrderService.cancelOrder()`는 주문 소유권을 확인하고, 도메인 메서드 `Order.cancel()`을 통해 상태 변경과 재고 복구를 수행합니다.

재고가 바뀐 상품마다 `ProductCacheEvictEvent`를 발행하며, 실제 캐시 제거는 트랜잭션 커밋 이후에 수행됩니다.

## 대기열

대기열은 상품 범위가 드러나는 Redis 키와 대기 상품 인덱스를 사용합니다.

| 키 | 자료구조 | 역할 |
|---|---|---|
| `queue:{productId}:waiting` | Sorted Set | `INCR` sequence를 score로 사용한 상품별 FIFO |
| `queue:{productId}:sequence` | String | 같은 시각에도 순서를 결정하는 단조 증가 번호 |
| `queue:{productId}:active` | Sorted Set | 사용자별 활성 권한과 만료 시각 |
| `queue:waiting-products` | Sorted Set | 대기자가 있는 상품을 bounded하게 순환 처리 |

등록은 `POST /api/products/{productId}/queue`, 상태와 순번 조회는 같은 경로의 `GET`을 사용하며 모두 인증이 필요합니다. 상품이 존재해야 등록할 수 있고, 같은 상품에 중복 등록해도 새 sequence를 발급하지 않습니다.

`QueueScheduler`는 대기 상품과 각 상품의 선두 사용자를 설정된 개수만큼 읽습니다. waiting 제거와 active 권한 발급은 Lua로 원자화하고 ShedLock으로 다중 인스턴스의 중복 스케줄 실행을 막습니다. 활성 권한은 입장 속도 제어이며 동시 실행 수를 보장하지 않습니다. 세부 결정과 Redis Cluster 제약은 [ADR-0007](adr/0007-use-product-scoped-redis-admission-queue.md)에 기록합니다.

## 캐시 정합성

상품 단건 조회는 `@Cacheable("products")`를 사용합니다. 상품 가격이나 재고가 변경되면 서비스는 캐시를 직접 지우지 않고 이벤트를 발행합니다.

```text
DB 변경 시도
  ├─ rollback → 이벤트 listener 실행 안 함 → 기존 캐시 유지
  └─ commit   → AFTER_COMMIT listener → products 캐시 제거
```

이 구조는 DB 변경이 실패했는데 캐시만 먼저 사라지는 순서 문제를 피합니다.

## 조회 전략

### 상품 목록

- Offset 방식: `Page<Product>`, 조건 검색과 전체 개수 제공
- No-Offset 방식: `id < lastProductId`, `id DESC`, `Slice<Product>`
- `pageSize + 1`건을 조회해 다음 페이지 존재 여부를 판단

No-Offset 커서는 마지막으로 받은 상품 ID입니다. 정렬 방향이 내림차순이므로 다음 요청은 이전 마지막 ID보다 작은 행을 조회합니다.

### 주문 목록

주문은 사용자별 `Page<Order>`로 조회하고 DTO 변환 과정에서 주문 항목을 읽습니다. 컬렉션 fetch join과 pageable을 결합하지 않고 Hibernate `default_batch_fetch_size=100`을 사용해 연관 컬렉션 조회를 IN 절 단위로 묶습니다.

## 인증과 토큰 생명주기

- Access Token과 Refresh Token을 분리하고 토큰 type claim을 확인합니다.
- 로그인 실패는 계정별로 기록하며 연속 5회 실패 시 기본 15분 동안 임시 잠금합니다. 잠금 상태는 별도 트랜잭션과 사용자 행 락으로 갱신하고 만료 후 자동으로 새 시도를 허용합니다. 세부 결정은 [ADR-0006](adr/0006-use-temporary-login-lockout.md)에 기록합니다.
- 사용자 없음, 비밀번호 불일치, 잠금과 비활성 상태는 로그인 API에서 같은 실패 응답으로 처리합니다.
- Access Token 인증과 Refresh Token 재발급은 현재 계정 상태를 확인합니다. `LOCKED`·`DELETED` 계정과 사라진 사용자의 토큰은 같은 401 `INVALID_TOKEN`으로 거절합니다.
- 모든 토큰에 고유 `jti`를 부여합니다. Refresh Token은 원문 대신 SHA-256 해시를 `RT:{email}`에 JWT 만료와 같은 TTL로 저장합니다.
- 재발급은 저장된 해시 비교와 새 해시 교체를 Lua로 원자 처리합니다. 같은 토큰의 동시 재발급은 하나만 성공하고 교체된 이전 토큰은 재사용할 수 없습니다.
- 로그아웃 시 Refresh Token을 제거하고 남은 Access Token 수명만큼 blacklist를 유지합니다.
- 상품 조회와 인증 진입 API 외의 요청은 기본적으로 인증이 필요합니다.
- 상품 등록과 가격 수정은 `ADMIN` 역할이 필요합니다.

## 관련 코드

- [OrderIdempotencyService](../src/main/java/com/project/eshop_refact/domain/order/OrderIdempotencyService.java)
- [RedissonLockStockFacade](../src/main/java/com/project/eshop_refact/domain/order/RedissonLockStockFacade.java)
- [OrderService](../src/main/java/com/project/eshop_refact/domain/order/OrderService.java)
- [WaitingQueueService](../src/main/java/com/project/eshop_refact/domain/queue/WaitingQueueService.java)
- [ProductCacheEventListener](../src/main/java/com/project/eshop_refact/domain/product/ProductCacheEventListener.java)
- [ProductRepositoryImpl](../src/main/java/com/project/eshop_refact/domain/product/ProductRepositoryImpl.java)
- [JwtAuthenticationFilter](../src/main/java/com/project/eshop_refact/global/security/JwtAuthenticationFilter.java)

## 관련 문서

- [API 안내](api.md)
- [주문 멱등성](order-idempotency.md)
- [재고 보호](stock-protection.md)
- [테스트와 검증](testing.md)
