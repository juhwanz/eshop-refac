package com.project.eshop_refact.domain.payment;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

public final class TossPaymentDto {

    private TossPaymentDto() {
    }

    public record ConfirmRequest(String paymentKey, String orderId, long amount) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ConfirmResponse(String paymentKey, String orderId, Long totalAmount, String status) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ErrorResponse(String code) {
    }
}
