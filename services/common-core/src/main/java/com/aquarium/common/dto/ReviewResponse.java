package com.aquarium.common.dto;

import java.time.Instant;

/** Đánh giá hiển thị công khai: chỉ có tên gọi của khách, không lộ họ tên đầy đủ hay id. */
public record ReviewResponse(int rating, String comment, String author, Instant createdAt) {
}
