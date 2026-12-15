package com.project.eshop_refact.domain.payment;

import org.springframework.http.HttpStatusCode;

public class TossPaymentException extends RuntimeException {

    private final HttpStatusCode status;
    private final String code;

    public TossPaymentException(HttpStatusCode status, String code) {
        super("토스페이먼츠 승인 API가 HTTP " + status.value() + " 응답을 반환했습니다.");
        this.status = status;
        this.code = code;
    }

    public HttpStatusCode getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
