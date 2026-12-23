package com.aquarium.order.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ResolveClaimRequest {

    /** APPROVED (hoàn tiền), REPLACED (gửi hàng thay thế) hoặc REJECTED. */
    @NotNull(message = "Thiếu cách xử lý")
    private ClaimStatus status;

    @Size(max = 1000, message = "Ghi chú tối đa 1000 ký tự")
    private String notes;
}
