package com.aquarium.catalog.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Thông tin sản phẩm do shop nhập. Mã shop lấy từ JWT, giá nằm ở biến thể. */
@Getter
@Setter
@NoArgsConstructor
public class ProductRequest {

    @NotBlank(message = "Vui lòng nhập tên sản phẩm")
    @Size(max = 255, message = "Tên sản phẩm tối đa 255 ký tự")
    private String name;

    @NotNull(message = "Vui lòng chọn danh mục")
    private Integer categoryId;

    @Size(max = 500, message = "Mô tả ngắn tối đa 500 ký tự")
    private String shortDescription;

    @Size(max = 5000, message = "Mô tả tối đa 5000 ký tự")
    private String description;

    /** Để trống => không có ảnh. */
    @Size(max = 1000, message = "Đường dẫn ảnh tối đa 1000 ký tự")
    @Pattern(regexp = "^$|^https://\\S+$", message = "Đường dẫn ảnh phải bắt đầu bằng https://")
    private String imageUrl;

    private boolean livestock;

    private boolean fragileGlass;
}
