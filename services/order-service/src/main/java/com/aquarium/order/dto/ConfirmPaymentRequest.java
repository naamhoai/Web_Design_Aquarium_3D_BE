package com.aquarium.order.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class ConfirmPaymentRequest {

    @NotNull(message = "Thiếu mã giao dịch ngân hàng")
    @Pattern(regexp = "^[A-Za-z0-9._-]{4,100}$", message = "Mã giao dịch gồm 4-100 chữ, số, dấu chấm hoặc gạch, không có khoảng trắng")
    private String transactionCode;
}
