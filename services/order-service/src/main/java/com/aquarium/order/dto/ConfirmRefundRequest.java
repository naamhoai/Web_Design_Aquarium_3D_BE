package com.aquarium.order.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class ConfirmRefundRequest {

    /** Số tiền admin thấy và đã trả khách; lệch với số server tính thì bị từ chối. */
    @NotNull(message = "Thiếu số tiền đã hoàn")
    private BigDecimal amount;
}
