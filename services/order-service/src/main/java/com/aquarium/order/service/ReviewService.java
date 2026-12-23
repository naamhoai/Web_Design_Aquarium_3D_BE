package com.aquarium.order.service;

import com.aquarium.common.exception.AppException;
import com.aquarium.common.exception.ErrorCode;
import com.aquarium.common.security.AuthenticatedUser;
import com.aquarium.order.dto.MyReviewResponse;
import com.aquarium.order.dto.ReviewRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** Đánh giá sản phẩm và shop, chỉ dành cho người đã nhận hàng. Đánh giá lại là sửa bài cũ. */
@Service
@RequiredArgsConstructor
public class ReviewService {

    private static final String BOUGHT_FROM_SUB_ORDER = """
            FROM sub_orders s JOIN orders o ON o.id = s.order_id JOIN suppliers sp ON sp.id = s.supplier_id
            """;

    private final JdbcTemplate jdbcTemplate;

    private record Purchase(UUID targetId, boolean delivered, boolean ownShop) {
    }

    @Transactional
    public void reviewProduct(AuthenticatedUser user, UUID orderItemId, ReviewRequest request) {
        UUID productId = requireReceived("SELECT v.product_id AS target_id, s.status, sp.user_id AS owner_id " + BOUGHT_FROM_SUB_ORDER + """
                JOIN order_items i ON i.sub_order_id = s.id JOIN product_variants v ON v.id = i.product_variant_id
                WHERE i.id = ? AND o.user_id = ?
                """, orderItemId, user);
        // Khóa sản phẩm để điểm trung bình tính đủ các đánh giá gửi cùng lúc
        jdbcTemplate.queryForList("SELECT id FROM products WHERE id = ? FOR UPDATE", productId);
        jdbcTemplate.update("""
                INSERT INTO product_reviews (product_id, user_id, order_item_id, rating, comment) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (order_item_id) DO UPDATE SET rating = EXCLUDED.rating, comment = EXCLUDED.comment, created_at = CURRENT_TIMESTAMP
                """, productId, user.id(), orderItemId, request.getRating(), comment(request));
        jdbcTemplate.update("UPDATE products SET rating = (SELECT ROUND(AVG(rating), 2) FROM product_reviews WHERE product_id = ?) WHERE id = ?",
                productId, productId);
    }

    @Transactional
    public void reviewShop(AuthenticatedUser user, UUID subOrderId, ReviewRequest request) {
        UUID supplierId = requireReceived("SELECT s.supplier_id AS target_id, s.status, sp.user_id AS owner_id " + BOUGHT_FROM_SUB_ORDER
                + "WHERE s.id = ? AND o.user_id = ?", subOrderId, user);
        jdbcTemplate.queryForList("SELECT id FROM suppliers WHERE id = ? FOR UPDATE", supplierId);
        jdbcTemplate.update("""
                INSERT INTO supplier_reviews (supplier_id, user_id, rating, comment) VALUES (?, ?, ?, ?)
                ON CONFLICT (supplier_id, user_id) DO UPDATE SET rating = EXCLUDED.rating, comment = EXCLUDED.comment, created_at = CURRENT_TIMESTAMP
                """, supplierId, user.id(), request.getRating(), comment(request));
        jdbcTemplate.update("""
                UPDATE suppliers SET (rating, review_count) =
                    (SELECT ROUND(AVG(rating), 2), COUNT(*) FROM supplier_reviews WHERE supplier_id = ?) WHERE id = ?
                """, supplierId, supplierId);
    }

    @Transactional(readOnly = true)
    public List<MyReviewResponse> getMine(AuthenticatedUser user) {
        return jdbcTemplate.query("""
                SELECT order_item_id AS target_id, rating, comment FROM product_reviews WHERE user_id = ? AND order_item_id IS NOT NULL
                UNION ALL SELECT supplier_id, rating, comment FROM supplier_reviews WHERE user_id = ?
                """, (rs, n) -> new MyReviewResponse(rs.getObject("target_id", UUID.class), rs.getInt("rating"), rs.getString("comment")),
                user.id(), user.id());
    }

    private UUID requireReceived(String sql, UUID id, AuthenticatedUser user) {
        Purchase purchase = jdbcTemplate.query(sql, (rs, n) -> new Purchase(rs.getObject("target_id", UUID.class),
                List.of("DELIVERED", "COMPLETED", "DISPUTED").contains(rs.getString("status")),
                user.id().equals(rs.getObject("owner_id", UUID.class))), id, user.id()).stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Không tìm thấy hàng này trong đơn của bạn"));
        if (!purchase.delivered()) {
            throw new AppException(ErrorCode.CONFLICT, "Chỉ đánh giá được sau khi đã nhận hàng");
        }
        if (purchase.ownShop()) {
            throw new AppException(ErrorCode.CONFLICT, "Không thể tự đánh giá shop của mình");
        }
        return purchase.targetId();
    }

    private static String comment(ReviewRequest request) {
        return request.getComment() == null || request.getComment().isBlank() ? null : request.getComment().trim();
    }
}
