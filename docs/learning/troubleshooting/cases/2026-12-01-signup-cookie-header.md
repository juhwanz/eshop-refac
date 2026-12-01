# 회원가입 API가 브라우저 쿠키 때문에 500을 반환한 문제

- 발생일 2026-12-01
- 상태 원인 확인, 프런트 수정 및 브라우저 재검증 완료
- 환경 Chrome, Docker Compose의 Nginx 프런트와 Spring Boot 백엔드

## 증상과 영향

스토어에서 회원가입을 제출하자 화면에 `서버 내부 오류가 발생했습니다.`가 표시됐다. 같은 시각 백엔드 로그의 `GlobalExceptionHandler`에는 `RequestRejectedException`이 남았고, 예외 메시지는 Spring Security가 `Cookie` 헤더값을 거부했다고 알려줬다. 실제 헤더값은 기록에서 생략했다.

## 재현 조건

오류가 발생한 Chrome 환경에서 `http://127.0.0.1:5173` 스토어를 열고 회원가입을 제출했다. 브라우저는 같은 출처의 `POST /api/users/signup`에 해당 출처의 쿠키를 자동으로 첨부했다. Nginx를 거쳐 요청을 받은 Spring Boot가 해당 헤더값을 거부했다. 어느 쿠키의 어떤 값이 검사에 걸렸는지는 특정하지 않았다.

## 가설과 확인

| 가설 | 확인 근거 | 판단 |
| --- | --- | --- |
| 가입 입력값이 유효성 검사에 걸렸다 | 실패 시점에 `Cookie` 헤더에 대한 `RequestRejectedException`이 기록됐다 | 관찰된 500의 원인으로 기각 |
| 브라우저에서 백엔드까지 요청이 전달되지 않았다 | 백엔드의 전역 예외 처리 로그에 해당 요청의 실패가 남았다 | 기각 |
| API가 사용하지 않는 쿠키가 요청에 첨부됐다 | 공통 API 클라이언트가 `fetch`의 기본 자격 증명 모드를 사용했고, 로그에서 `Cookie` 헤더 거부를 확인했다 | 확인 |

## 원인

- **직접 원인** Spring Security의 `StrictHttpFirewall`이 `Cookie` 헤더값을 허용하지 않아 `RequestRejectedException`을 던졌다. [Spring Security `StrictHttpFirewall`](https://docs.spring.io/spring-security/reference/api/java/org/springframework/security/web/firewall/StrictHttpFirewall.html)
- **요청 구성** 브라우저 `fetch`의 기본 자격 증명 모드인 `same-origin`은 같은 출처로 요청할 때 적용 가능한 쿠키를 첨부한다. 이 프로젝트는 세션을 사용하지 않는 JWT 방식이며, 인증이 필요한 요청은 `Authorization: Bearer <token>`으로 인증한다. [Fetch 표준](https://fetch.spec.whatwg.org/#concept-request-credentials-mode) · [SecurityConfig.java](../../../../src/main/java/com/project/eshop_refact/global/security/SecurityConfig.java) · [JwtAuthenticationFilter.java](../../../../src/main/java/com/project/eshop_refact/global/security/JwtAuthenticationFilter.java)
- **오류 응답** 이 예외는 전역 예외 처리기의 포괄 처리 경로에 잡혀 일반적인 `500 Internal Server Error`로 표시됐다. [GlobalExceptionHandler.java](../../../../src/main/java/com/project/eshop_refact/global/exception/GlobalExceptionHandler.java)

## 해결 또는 대응

공통 API 클라이언트의 `fetch`에 `credentials: 'omit'`을 설정했다. 브라우저는 API 요청에 쿠키를 자동으로 첨부하지 않는다. 인증이 필요한 API에는 클라이언트가 `Authorization` 헤더를 명시적으로 추가하며, 서버는 전달받은 요청을 기존 보안 규칙으로 검사한다. [api.ts](../../../../frontend/src/api.ts) · [Fetch의 HTTP 요청 처리](https://fetch.spec.whatwg.org/#http-network-or-cache-fetch)

Docker Compose에서 프런트만 다시 빌드했다. 수정된 화면에서 형식에 맞지 않는 테스트 비밀번호로 가입을 제출하자 서버가 비밀번호 검증 메시지를 반환했다. 이 확인에는 계정 생성을 수반하지 않는 입력을 사용했다. 공통 클라이언트 호출 검사에서는 인증이 필요한 주문 조회에 `Authorization: Bearer <token>` 헤더가 설정되는 것도 확인했다.

## 재발 방지와 관측

- 후속 테스트 후보는 브라우저에 같은 출처의 테스트 쿠키가 있는 상태에서 공통 API 클라이언트가 이를 전송하지 않고, 인증 요청에는 명시한 Bearer 토큰을 보내는지 확인하는 것이다.
- 백엔드 후속 과제로 `RequestRejectedException`이 처리되는 경로를 확인하고, 요청 거부를 `400 Bad Request`로 응답할 수 있는지 검토한다. 오류 로그에는 쿠키와 토큰 원문을 남기지 않는 방식도 함께 검토한다. [Spring Security `HttpStatusRequestRejectedHandler`](https://docs.spring.io/spring-security/reference/api/java/org/springframework/security/web/firewall/HttpStatusRequestRejectedHandler.html)
- 이번 브라우저 재검증의 범위는 회원가입 요청이 서버 입력 검증까지 도달하는지였다. 가입 성공과 계정 저장은 이 재검증 범위에서 생략했다.

## 면접용 설명

### 30초

회원가입 화면에서 500이 나서 서버 로그를 확인했습니다. Spring Security가 브라우저에서 자동으로 보낸 쿠키 헤더를 거부하고 있었습니다. 이 프로젝트는 Bearer JWT로 인증하므로 공통 API 클라이언트에서 쿠키 자동 전송을 껐습니다. 프런트를 다시 빌드한 뒤 브라우저에서 비밀번호 검증 메시지가 돌아오는 걸 확인했습니다.

### 2분

Docker Compose로 실행한 스토어에서 회원가입을 제출하면 일반적인 500 메시지가 나왔습니다. 입력값 오류와 API 연결 문제를 후보로 두고, 먼저 같은 시각의 백엔드 로그를 봤습니다. 요청이 백엔드에 도착했고 쿠키 헤더에 대한 `RequestRejectedException`이 발생한 것을 확인했습니다.

프런트는 같은 출처의 API를 호출하고 있었고, `fetch` 기본 동작으로 브라우저 쿠키가 따라갔습니다. 코드에서 서버가 세션 없이 Bearer JWT로 인증하는 것을 확인한 뒤, 공통 클라이언트에 `credentials: 'omit'`을 적용했습니다. 인증이 필요한 요청에는 계속 `Authorization` 헤더를 명시합니다.

수정 후에는 브라우저에서 의도적으로 비밀번호 규칙을 위반한 입력을 보내 서버의 검증 메시지를 확인했습니다. 별도 클라이언트 호출 검사로 Bearer 헤더도 확인했습니다. 이 사례를 통해 브라우저가 자동으로 추가하는 헤더도 요청의 일부로 봐야 하고, 요청 거부가 일반적인 500으로 표시되면 원인 파악이 느려질 수 있다는 점을 배웠습니다.
