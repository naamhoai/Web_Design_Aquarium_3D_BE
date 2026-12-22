package com.aquarium.catalog.dto;

import jakarta.validation.constraints.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

@Getter
@Setter
@NoArgsConstructor
public class VariantRequest {

    @NotBlank(message = "Vui lòng nhập tên biến thể")
    @Size(max = 200, message = "Tên biến thể tối đa 200 ký tự")
    private String name;

    @NotNull(message = "Vui lòng nhập giá bán")
    @DecimalMin(value = "1000", message = "Giá bán tối thiểu 1.000₫")
    @DecimalMax(value = "1000000000", message = "Giá bán tối đa 1 tỷ đồng")
    @Digits(integer = 10, fraction = 0, message = "Giá bán phải là số nguyên")
    private BigDecimal price;

    /** Giá gạch ngang, để trống nếu không giảm giá. */
    @DecimalMax(value = "1000000000", message = "Giá gốc tối đa 1 tỷ đồng")
    @Digits(integer = 10, fraction = 0, message = "Giá gốc phải là số nguyên")
    private BigDecimal originalPrice;
}
