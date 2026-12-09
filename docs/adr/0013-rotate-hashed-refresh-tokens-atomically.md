# Refresh Token은 해시로 저장하고 원자적으로 교체한다

- 상태: 채택
- 날짜: 2026-12-01

## 배경

Refresh Token 재발급은 Redis에서 `GET → 문자열 비교 → SET` 순서로 실행됐다. 같은 토큰으로 동시에 요청하면 모두 비교를 통과해 각자 새 토큰을 받을 수 있었다. JWT에 고유 식별자가 없어 같은 사용자·같은 초에 발급한 토큰이 같아질 수 있었고, Redis에는 토큰 원문이 저장됐다. 저장 TTL은 14일로 고정돼 JWT 만료 설정과 따로 관리됐다.

## 결정

- 모든 JWT에 고유 `jti`를 부여한다.
- Redis `RT:{email}`에는 Refresh Token 원문 대신 SHA-256 해시를 저장한다. TTL은 JWT 만료와 같은 설정값(`jwt.refresh-expiration-time`)을 사용한다.
- 재발급은 저장된 해시와 요청 토큰 해시가 같을 때만 새 해시로 교체하는 Lua compare-and-set으로 원자 처리한다.
- 같은 토큰의 동시 재발급은 하나만 성공하고 나머지는 401 `INVALID_TOKEN`으로 거절한다. 교체된 이전 토큰은 재사용할 수 없다.
- 사용자당 Refresh Token 하나라는 기존 모델을 유지한다.

## 검토한 대안

- 기존 GET-비교-SET 유지: 구현은 단순하지만 동시 재발급에서 같은 토큰이 여러 번 교체될 수 있다.
- Redis `WATCH`/`MULTI` 트랜잭션: 원자성은 얻지만 충돌 시 재시도 루프가 필요하고 Lua보다 흐름이 복잡하다.
- token family와 재사용 탐지: 탈취된 토큰의 재사용을 감지해 family 전체를 폐기할 수 있지만, 상태 모델과 복구 정책이 커져 현재 범위를 넘는다.
- 다중 디바이스 세션: 기기별 토큰을 허용하지만 세션 관리 기능이 새로 필요하다.

## 결과

- 동시 재발급 결과가 결정적이고, Redis 저장소가 유출돼도 Refresh Token 원문이 노출되지 않는다.
- 배포 직후 기존 원문 형식으로 저장된 `RT:` 값은 일치하지 않으므로, 기존 사용자는 한 번 다시 로그인해야 한다.
- 다른 기기에서 로그인하면 기존 기기의 Refresh Token이 무효화되는 단일 토큰 모델은 그대로다.
- 이전 토큰 재사용은 거절만 하고, 탈취 탐지나 전체 세션 폐기는 하지 않는다.
- `RefreshTokenRotationIntegrationTest`가 Testcontainers Redis에서 동시 10건 중 1건만 성공하는 것과 해시 저장·TTL을 검증한다.
- 구현은 [#52](https://github.com/juhwanz/eshop-refac/issues/52)에서 추적한다.
