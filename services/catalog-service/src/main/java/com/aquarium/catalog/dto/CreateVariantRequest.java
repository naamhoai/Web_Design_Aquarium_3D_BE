package com.aquarium.catalog.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** SKU chỉ nhập lúc tạo và không sửa được: Studio 3D, giỏ hàng và BOM đều tra theo SKU. */
@Getter
@Setter
@NoArgsConstructor
public class CreateVariantRequest extends VariantRequest {

    @NotBlank(message = "Vui lòng nhập mã SKU")
    @Pattern(regexp = "^[A-Z0-9][A-Z0-9-]{2,49}$", message = "SKU gồm 3-50 ký tự: chữ in hoa, số và dấu gạch ngang")
    private String sku;
}
