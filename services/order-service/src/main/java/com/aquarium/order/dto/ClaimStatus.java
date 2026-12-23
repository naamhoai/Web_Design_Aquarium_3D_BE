package com.aquarium.order.dto;

/** Trùng với warranty_status_enum trong DB. APPROVED là đã đồng ý hoàn tiền nhưng chưa chuyển trả. */
public enum ClaimStatus {
    PENDING, APPROVED, REJECTED, REFUNDED, REPLACED
}
