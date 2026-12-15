package com.project.eshop_refact.domain.payment;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;

@Component
public class TossPaymentClient {

    private final RestClient restClient;
    private final String secretKey;

    @Autowired
    public TossPaymentClient(@Value("${TOSS_PAYMENTS_SECRET_KEY:}") String secretKey) {
        this(RestClient.builder().requestFactory(requestFactory()), secretKey);
    }

    TossPaymentClient(RestClient.Builder builder, String secretKey) {
        this.restClient = builder.baseUrl("https://api.tosspayments.com").build();
        this.secretKey = secretKey;
    }

    public TossPaymentDto.ConfirmResponse confirm(TossPaymentDto.ConfirmRequest request) {
        if (!secretKey.startsWith("test_sk")) {
            throw new IllegalStateException("토스페이먼츠 테스트 시크릿 키를 설정하세요.");
        }

        try {
            TossPaymentDto.ConfirmResponse response = restClient.post()
                    .uri("/v1/payments/confirm")
                    .headers(headers -> headers.setBasicAuth(secretKey, ""))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(TossPaymentDto.ConfirmResponse.class);
            if (response == null) {
                throw new RestClientException("토스페이먼츠 승인 응답 본문이 비어 있습니다.");
            }
            return response;
        } catch (RestClientResponseException exception) {
            throw new TossPaymentException(exception.getStatusCode(), readErrorCode(exception));
        }
    }

    private static String readErrorCode(RestClientResponseException exception) {
        try {
            TossPaymentDto.ErrorResponse error = exception.getResponseBodyAs(TossPaymentDto.ErrorResponse.class);
            return error == null ? null : error.code();
        } catch (RestClientException | IllegalStateException ignored) {
            return null;
        }
    }

    private static JdkClientHttpRequestFactory requestFactory() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(60));
        return factory;
    }
}
