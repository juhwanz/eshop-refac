# Architecture Decision Records

이 디렉터리는 장기간 유지되어야 할 중요한 기술적 의사결정을 기록한다.

## 결정 목록

| 번호 | 결정 | 상태 | 날짜 |
|---|---|---|---|
| [0001](0001-production-credential-management.md) | 운영 자격 증명은 환경변수와 최소 권한 계정으로 관리한다 | 채택 | 2026-09-04 |
| [0002](0002-use-mariadb-and-hibernate-schema-update.md) | MariaDB와 Hibernate 자동 schema 관리를 사용한다 | 채택·일부 대체 | 2026-09-05 |
| [0003](0003-gate-image-publishing-on-ci-verification.md) | CI 검증 성공 후 commit SHA 이미지 게시 | 채택 | 2026-09-06 |
| [0004](0004-protect-stock-with-watchdog-and-check.md) | 재고 보호에 Redisson watchdog과 DB CHECK를 사용한다 | 채택 | 2026-09-08 |
| [0005](0005-persist-order-idempotency-in-database.md) | 주문 멱등성의 최종 기준을 DB에 둔다 | 채택·일부 대체 | 2026-09-08 |
| [0006](0006-use-temporary-login-lockout.md) | 로그인 실패는 별도 트랜잭션의 임시 잠금으로 제한한다 | 채택 | 2026-09-08 |
| [0007](0007-use-product-scoped-redis-admission-queue.md) | 상품 단위 Redis admission queue를 사용한다 | 채택·일부 대체 | 2026-09-08 |
| [0008](0008-manage-load-thresholds-from-repeatable-baselines.md) | 반복 가능한 baseline으로 부하 테스트 기준을 관리한다 | 채택 | 2026-09-09 |
| [0009](0009-use-mariadb-for-integration-tests.md) | 통합 테스트 데이터베이스를 MariaDB로 통일한다 | 채택 | 2026-09-13 |
| [0010](0010-reject-stale-product-writes-with-optimistic-version.md) | 상품 쓰기의 오래된 덮어쓰기를 낙관적 버전으로 거부한다 | 채택 | 2026-12-01 |
| [0011](0011-remove-order-idempotency-processing-marker.md) | 주문 멱등성의 Redis 처리 표시를 제거한다 | 채택 | 2026-12-01 |
| [0012](0012-consume-admission-only-on-created-order.md) | 대기열 입장권은 주문이 생성된 경우에만 상품 락 안에서 소비한다 | 채택 | 2026-12-01 |
| [0013](0013-rotate-hashed-refresh-tokens-atomically.md) | Refresh Token은 해시로 저장하고 원자적으로 교체한다 | 채택 | 2026-12-01 |

## 생성 규칙

- 사용자가 ADR 기록을 승인한 경우에만 생성한다.
- 파일명은 `NNNN-short-kebab-case-title.md` 형식을 사용한다.
- `NNNN`은 기존 ADR의 가장 큰 번호에 1을 더한 4자리 일련번호다. 첫 ADR은 `0001`이다.
- 본문은 한국어로 작성하고 결정의 배경, 대안, 장단점을 간결하게 남긴다.
- 이미 채택된 결정을 바꿀 때는 기존 ADR을 삭제하거나 내용을 덮어쓰지 않고 새 ADR을 추가한다.

## 문서 형식

```markdown
# 제목

- 상태: 채택
- 날짜: YYYY-MM-DD

## 배경

결정이 필요한 이유와 제약을 작성한다.

## 결정

선택한 방안과 적용 범위를 작성한다.

## 검토한 대안

- 대안과 선택하지 않은 이유를 작성한다.

## 결과

- 기대 효과와 감수해야 할 단점 또는 후속 작업을 작성한다.
```
