# 상품 쓰기의 오래된 덮어쓰기를 낙관적 버전으로 거부한다

- 상태: 채택
- 날짜: 2026-12-01
- 보완: [ADR-0004](0004-protect-stock-with-watchdog-and-check.md)의 재고 보호

## 배경

ADR-0004는 주문·취소를 상품별 Redisson 락으로 직렬화하고, 락이 깨질 때의 갱신 유실을 알려진 한계로 남겼다. 이후 재리뷰에서 락 장애가 없어도 갱신 유실이 생기는 경로를 확인했다. 가격 변경은 상품 락 없이 상품을 읽어 수정하는데, Hibernate는 변경 감지 UPDATE에 모든 컬럼을 포함하므로 읽은 시점의 재고도 함께 기록한다.

MariaDB 11.8 Testcontainers 실측 결과는 다음과 같다.

- `READ COMMITTED`: 가격 변경이 주문으로 차감된 재고를 되돌렸다(1 → 2).
- 기본 `REPEATABLE READ`: DB가 오래된 행 쓰기를 오류 1020으로 거부했지만, 처리기가 없어 500으로 응답했다.

## 결정

- `Product`에 `@Version` 낙관적 버전을 둔다. 모든 상품 쓰기가 읽은 버전을 조건으로 UPDATE하므로, 그 사이 다른 쓰기가 커밋됐으면 거부된다.
- 기존 테이블에 `ddl-auto: update`가 추가하는 `version` 컬럼은 기본값 0으로 기존 행도 유효하게 한다.
- 버전 충돌(`OptimisticLockingFailureException`)과 MariaDB의 오래된 행 쓰기 거부(오류 1020)를 모두 409 `CONCURRENT_UPDATE`로 응답한다. 클라이언트가 최신 상태로 다시 시도한다.
- 그 밖의 락 대기 실패는 일시적 혼잡으로 보고 503 `LOCK_ACQUISITION_FAILED`로 응답한다.
- 주문·취소의 Redisson 락 경계와 DB CHECK는 그대로 유지한다. 낙관적 버전은 락을 대체하지 않는 마지막 방어선이다.

## 검토한 대안

- 가격 UPDATE에서 재고 컬럼 제외(`@DynamicUpdate` 또는 JPQL 단일 컬럼 UPDATE): 변경은 작지만 이 경로만 막고, ADR-0004의 락 장애 시 갱신 유실은 그대로 남는다.
- 가격 변경에도 상품 Redisson 락 적용: 정상 경합은 직렬화되지만 락 장애 시에는 보호하지 못한다.
- 격리 수준을 `REPEATABLE READ`로 고정해 DB 거부에만 의존: MariaDB 11.8의 기본 동작에 기대며, 격리 수준이나 DB 설정이 바뀌면 보호가 사라진다.
- 조건부 UPDATE(`stock = stock - ? WHERE stock >= ?`): 재고 차감의 초과 판매는 막지만 가격 변경 같은 다른 쓰기의 덮어쓰기는 막지 못하고, 도메인 메서드 대신 SQL에 규칙이 흩어진다.

## 결과

- 격리 수준과 무관하게 오래된 상품 상태로 재고·가격을 덮어쓰지 못한다. 락이 깨져 두 주문이 겹쳐도 늦은 쓰기가 거부되므로, ADR-0004의 갱신 유실 한계가 줄어든다.
- 충돌한 요청은 실패한다. 주문은 같은 멱등성 키로, 가격 변경은 최신 상태로 다시 시도해야 한다. 주문은 상품 락으로 직렬화되므로 충돌은 락 밖 쓰기나 락 장애에서만 생긴다.
- 모든 상품 UPDATE에 버전 조건과 증가가 추가된다.
- `ProductWriteConflictIntegrationTest`가 `REPEATABLE READ`와 `READ COMMITTED` 모두에서 재고·가격 정합성을 검증한다.
- 구현과 회귀 검증은 [#62](https://github.com/juhwanz/eshop-refac/issues/62)에서 추적한다.
