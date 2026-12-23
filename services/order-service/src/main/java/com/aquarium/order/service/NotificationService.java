package com.aquarium.order.service;

import com.aquarium.order.dto.NotificationResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Thông báo trong web. Ghi cùng transaction với thay đổi của đơn: đơn lỗi thì không có thông báo thừa. */
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final JdbcTemplate jdbcTemplate;

    public void toCustomer(UUID userId, String message) {
        jdbcTemplate.update("INSERT INTO notifications (user_id, message) VALUES (?, LEFT(?, 500))", userId, message);
    }

    public void toShop(UUID supplierId, String message) {
        jdbcTemplate.update("""
                INSERT INTO notifications (user_id, message, for_shop) SELECT user_id, LEFT(?, 500), TRUE FROM suppliers WHERE id = ?
                """, message, supplierId);
    }

    // shortcut: 30 thông báo mới nhất và không tự dọn bản cũ, cần job dọn khi bảng lớn
    @Transactional(readOnly = true)
    public List<NotificationResponse> getMine(UUID userId) {
        return jdbcTemplate.query("""
                SELECT id, message, for_shop, read_at IS NOT NULL AS is_read, created_at FROM notifications
                WHERE user_id = ? ORDER BY created_at DESC LIMIT 30
                """, (rs, n) -> new NotificationResponse(rs.getObject("id", UUID.class), rs.getString("message"),
                rs.getBoolean("for_shop"), rs.getBoolean("is_read"), rs.getTimestamp("created_at").toInstant()), userId);
    }

    /** Chỉ đánh dấu tới thông báo mới nhất người dùng đã thấy, cái vừa đến sau đó vẫn là chưa đọc. */
    @Transactional
    public void markRead(UUID userId, Instant upTo) {
        jdbcTemplate.update("UPDATE notifications SET read_at = CURRENT_TIMESTAMP WHERE user_id = ? AND read_at IS NULL AND created_at <= ?",
                userId, Timestamp.from(upTo));
    }
}
