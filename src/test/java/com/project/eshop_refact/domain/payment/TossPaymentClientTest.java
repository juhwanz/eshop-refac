package com.project.eshop_refact.domain.payment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class TossPaymentClientTest {

    private static final String CONFIRM_URL = "https://api.tosspayments.com/v1/payments/confirm";
    private static final TossPaymentDto.ConfirmRequest REQUEST =
            new TossPaymentDto.ConfirmRequest("sample-payment", "sample-order", 15000);

    private MockRestServiceServer server;
    private TossPaymentClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new TossPaymentClient(builder, "test_sk_example");
    }

    @Test
    void sendsBasicAuthAndParsesApproval() {
        server.expect(requestTo(CONFIRM_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Basic dGVzdF9za19leGFtcGxlOg=="))
                .andExpect(content().json("""
                        {"paymentKey":"sample-payment","orderId":"sample-order","amount":15000}
                        """))
                .andRespond(withSuccess("""
                        {"paymentKey":"sample-payment","orderId":"sample-order",
                         "totalAmount":15000,"status":"DONE","currency":"KRW"}
                        """, MediaType.APPLICATION_JSON));

        assertThat(client.confirm(REQUEST)).isEqualTo(
                new TossPaymentDto.ConfirmResponse("sample-payment", "sample-order", 15000L, "DONE"));
        server.verify();
    }

    @Test
    void preservesProviderStatusAndErrorCode() {
        server.expect(requestTo(CONFIRM_URL))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("""
                                {"code":"REJECT_CARD_PAYMENT","message":"결제가 거절되었습니다."}
                                """));

        assertThatThrownBy(() -> client.confirm(REQUEST))
                .isInstanceOfSatisfying(TossPaymentException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(exception.getCode()).isEqualTo("REJECT_CARD_PAYMENT");
                });
        server.verify();
    }

    @Test
    void preservesHttpStatusWhenErrorBodyIsNotJson() {
        server.expect(requestTo(CONFIRM_URL))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY).contentType(MediaType.TEXT_HTML)
                        .body("<html>Bad gateway</html>"));

        assertThatThrownBy(() -> client.confirm(REQUEST))
                .isInstanceOfSatisfying(TossPaymentException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(exception.getCode()).isNull();
                });
        server.verify();
    }
}
