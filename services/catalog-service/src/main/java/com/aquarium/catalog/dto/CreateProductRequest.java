package com.aquarium.catalog.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Sản phẩm mới luôn kèm biến thể đầu tiên, vì đặt hàng và tồn kho đều tính theo biến thể. */
@Getter
@Setter
@NoArgsConstructor
public class CreateProductRequest extends ProductRequest {

    @Valid
    @NotNull(message = "Sản phẩm cần có ít nhất một biến thể")
    private CreateVariantRequest variant;
}
