package com.aquarium.order.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Địa chỉ và cách thanh toán chỉ điền cho nhà cung cấp/admin để liên hệ và hoàn tiền. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ClaimResponse(UUID id, UUID orderItemId, String orderNumber, String storeName, String productName, String variantName,
                            ClaimType claimType, int quantity, BigDecimal amount, String reason, String proofUrl, ClaimStatus status,
                            String resolutionNotes, Instant createdAt, String shippingAddress, String paymentMethod) {
}
