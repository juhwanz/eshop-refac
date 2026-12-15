# 기술 스택

E-Shop은 Java 21과 Spring Boot 기반의 단일 모듈 백엔드입니다. MariaDB는 주문·재고의 영속 상태를 관리하고, Redis는 조회 캐시와 주문 진입 제어에 사용합니다. React 프런트엔드는 기존 REST API로 주문 흐름을 시연합니다.

| 영역 | 기술 | 프로젝트에서 하는 일 |
|---|---|---|
| 백엔드 | Java 21, Spring Boot, Spring MVC, Gradle | REST API를 제공하고 애플리케이션을 빌드합니다. |
| 저장·조회 | MariaDB, Spring Data JPA, Hibernate, QueryDSL | 상품·주문·사용자 데이터를 저장합니다. QueryDSL로 조건에 따른 상품 검색과 Offset·No-Offset 페이지 조회를 구현합니다. |
| 캐시·멱등성 | Spring Cache, Spring Data Redis, Redis | 상품 상세와 완료된 주문 응답을 캐시합니다. 주문 중복 여부는 MariaDB에 저장한 멱등성 키와 유일 제약을 기준으로 판정합니다. |
| 락·대기열 | Redisson, Redis Sorted Set, Lua, ShedLock | Redisson은 상품별 분산 락을 획득합니다. Redis Sorted Set은 대기 순서를 관리하고, Lua는 대기 상태 제거와 입장 권한 발급을 하나의 연산으로 묶습니다. ShedLock은 여러 인스턴스에서 대기열 스케줄러가 중복 실행되는 것을 막습니다. |
| 인증·인가 | Spring Security, JWT | JWT로 사용자를 인증하고 API 접근 권한을 제어합니다. |
| API 문서·헬스 체크 | SpringDoc OpenAPI, Swagger UI, Spring Boot Actuator | API 명세를 탐색하고 요청을 보내 볼 수 있으며, `/actuator/health`에서 애플리케이션 상태를 확인할 수 있습니다. |
| 테스트·부하 검증 | JUnit Jupiter, Mockito, MockMvc, Testcontainers, k6 | 단위·MVC 테스트를 작성하고, 컨테이너에서 MariaDB·Redis 통합 테스트를 실행하며, 주문·조회 부하를 검증합니다. |
| 컨테이너·CI | Docker, Docker Compose, GitHub Actions, Docker Hub | 로컬 시연 환경을 구성하고, CI 검증을 통과한 `main` 빌드의 Docker 이미지를 게시합니다. |
| 시연 프런트엔드 | React, TypeScript, Vite, Nginx | 상품 검색, 대기열, 주문·취소를 시연합니다. Compose에서는 Nginx가 화면을 제공하고 `/api` 요청을 백엔드로 전달합니다. |

## 기술 선택 배경

- **Java**는 서버 개발에 안정적인 언어라는 평판을 바탕으로 선택했습니다. 현재 프로젝트는 Java 21을 사용합니다.
- **Spring Boot**는 Java 백엔드에서 널리 쓰이는 프레임워크라는 점을 고려해 선택했습니다. 현재 코드에서는 REST API, 인증·인가, DB 트랜잭션을 구성하는 기반입니다.
- **Spring Data JPA와 Hibernate**는 Java 백엔드에서 널리 쓰이고 기본 조회·저장·수정에 필요한 SQL을 직접 작성하는 부담을 줄여 준다는 점에서 선택했습니다. 예를 들어 `Product`의 가격을 바꾸면 Hibernate가 트랜잭션에서 관리 중인 객체의 변경을 감지해 `UPDATE`를 실행합니다.
- **QueryDSL**은 상품 검색에서 이름이나 가격 범위처럼 입력된 조건에 따라 쿼리를 조합하기 편해서 선택했습니다.
- **MariaDB 전환**은 MySQL 8.0에서 스키마 관리 방식을 단순화하는 작업과 함께 이루어졌습니다. 당시 이관할 운영 데이터가 없어서 빈 MariaDB에서 시작했고, Flyway 대신 Hibernate의 `ddl-auto: update`로 스키마를 관리했습니다. MariaDB 엔진 자체를 고른 별도 기준은 결정 기록에서 확인되지 않습니다. [ADR-0002](adr/0002-use-mariadb-and-hibernate-schema-update.md) · [전환 이슈 #33](https://github.com/juhwanz/eshop-refac/issues/33)
- **통합 테스트의 MariaDB**는 H2 호환 모드에서 실제 MariaDB로 전환한 결과입니다. 음수 재고를 막는 `CHECK` 제약, 중복 주문을 막는 유일 인덱스, 동시 주문 시 트랜잭션 동작을 애플리케이션과 같은 DB 엔진에서 검증하려는 선택입니다. [ADR-0009](adr/0009-use-mariadb-for-integration-tests.md)
- **Redis**는 백엔드 채용 공고에서 자주 접해 프로젝트에 적용해 보았습니다. 현재는 상품 조회 및 완료 주문 응답의 캐시, 상품별 분산 락, 대기열에 사용합니다.
- **Redisson**의 최초 도입 계기는 개발자의 기억으로는 AI의 추천이었습니다. 현재는 상품별 Redis 분산 락을 관리하고, watchdog이 락 만료 시간을 갱신해 주문·취소 처리 도중 같은 상품의 다른 요청이 락을 획득할 위험을 줄입니다. [ADR-0004](adr/0004-protect-stock-with-watchdog-and-check.md)
- **ShedLock**의 최초 도입 계기는 확인되지 않았습니다. 현재는 애플리케이션 인스턴스가 여러 대일 때 대기열 스케줄러가 중복 실행되는 것을 막는 데 사용합니다. [ADR-0007](adr/0007-use-product-scoped-redis-admission-queue.md)

## 주문에서 함께 쓰이는 기술

1. Redis의 상품별 대기열에서 입장 권한을 발급합니다.
2. 이전에 완료된 주문이 확인되면 기존 응답을 반환합니다. 새 주문을 처리할 때는 Redisson으로 상품별 락을 획득하고, DB에서 완료 주문을 다시 확인한 뒤 입장 권한을 검사합니다.
3. `OrderService.order()`가 하나의 MariaDB 트랜잭션에서 재고를 차감하고 주문을 저장합니다.
4. DB가 커밋되면 상품 조회 캐시를 제거합니다. 완료된 주문 응답은 Redis에 캐시해 재시도에 활용합니다.

## 관련 문서

- [아키텍처 상세](architecture.md)
- [테스트와 검증](testing.md)
- [이미지 게시와 참고용 배포](deployment.md)
- [프런트엔드 실행 가이드](../frontend/README.md)
