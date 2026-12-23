package com.aquarium.order.dto;

import jakarta.validation.constraints.*;
import lombok.Data;

import java.util.UUID;

@Data
public class CreateClaimRequest {

    @NotNull(message = "Thiếu sản phẩm cần khiếu nại")
    private UUID orderItemId;

    @NotNull(message = "Vui lòng chọn loại khiếu nại")
    private ClaimType claimType;

    @NotNull(message = "Thiếu số lượng bị lỗi")
    @Min(value = 1, message = "Số lượng bị lỗi phải từ 1")
    private Integer quantity;

    @NotBlank(message = "Vui lòng mô tả vấn đề")
    @Size(max = 1000, message = "Mô tả tối đa 1000 ký tự")
    private String reason;

    @NotBlank(message = "Vui lòng gửi link video hoặc ảnh làm bằng chứng")
    @Size(max = 2048, message = "Đường dẫn bằng chứng quá dài")
    @Pattern(regexp = "^https://[^\\s\"'<>]+$", message = "Bằng chứng phải là đường dẫn https")
    private String proofUrl;
}
