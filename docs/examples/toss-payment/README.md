# 토스페이먼츠 단건 결제 연습

## 결제창 열기

1. 토스페이먼츠 개발자센터에서 같은 상점에 발급된 **API 개별 연동 테스트 키**를 준비한다. `test_ck` 클라이언트 키는 테스트 페이지에 입력하고, `test_sk` 시크릿 키는 서버 환경변수 `TOSS_PAYMENTS_SECRET_KEY`에 설정한다.
2. 저장소 루트에서 아래 명령을 실행하고 브라우저에서 `http://localhost:8000/`을 연다.

   ```bash
   python3 -m http.server 8000 --bind 127.0.0.1 --directory docs/examples/toss-payment
   ```

3. 새 토스 주문번호와 원화 금액을 입력하고 결제창에서 인증한다. 예를 들어 `UUID`로 토스 주문번호를 만들 수 있다. eShop과 연동할 때는 서버에서 발급한 토스 주문번호를 기존 eShop 주문에 매핑한다.
4. 페이지에 표시된 `paymentKey`, `orderId`, `amount`로 승인 흐름을 연습한다. 인증에 성공한 거래는 10분 이내에 승인해야 한다. [카드 결제창 연동 가이드](https://docs.tosspayments.com/guides/v2/payment-window/integration)

## 토스 API 요청 확인

HTTP 요청을 단독으로 확인하고 싶다면 별도 테스트 거래를 만들어 다음 예시를 실행한다. 아래 값은 결제창을 통해 받은 값으로 바꾼다. 같은 거래를 Java 승인 서비스에서 연습하려면 새로 결제 인증을 진행한다.

```bash
curl --include --user "${TOSS_PAYMENTS_SECRET_KEY}:" \
  -H 'Content-Type: application/json' \
  --data '{"paymentKey":"REPLACE_WITH_PAYMENT_KEY","orderId":"REPLACE_WITH_ORDER_ID","amount":15000}' \
  https://api.tosspayments.com/v1/payments/confirm
```

## Java 승인 서비스 실습

- `TossPaymentClient.confirm`은 토스 승인 요청을 보내고 승인 응답을 반환한다. 호출 전에 인증된 사용자의 주문인지 확인하고, 주문 당시 단가와 수량으로 계산한 금액을 비교하는 코드는 승인 서비스에서 작성한다.
- HTTP 오류를 받으면 `TossPaymentException`에서 HTTP 상태와 토스 오류 코드를 확인한다. 전송 오류는 Spring의 `ResourceAccessException`으로 구분할 수 있다. 타임아웃이나 5xx는 승인 결과가 불명확하므로 결제 실패로 단정할 수 없다. [토스페이먼츠 FAQ](https://docs.tosspayments.com/resources/faq)
- 실패 진단 때는 AI 없이 15분 동안 HTTP 응답, 서버 로그, DB 주문 상태를 대조한다. 이때 사용한 오류 코드, 어디서 실패했는지 판단한 근거, 다음 조치를 #73에 남긴다. [테스트 환경의 오류 재현 방법](https://docs.tosspayments.com/blog/how-to-test-toss-payments)
