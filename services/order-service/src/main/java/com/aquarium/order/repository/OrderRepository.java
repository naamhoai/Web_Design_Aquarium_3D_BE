package com.aquarium.order.repository;

import com.aquarium.order.entity.Order;
import com.aquarium.order.entity.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface OrderRepository extends JpaRepository<Order, UUID> {
    Optional<Order> findByOrderNumber(String orderNumber);
    List<Order> findTop50ByUserIdOrderByCreatedAtDesc(UUID userId);
    List<Order> findByStatusOrderByCreatedAtDesc(OrderStatus status);
    boolean existsByOrderNumber(String orderNumber);

    /** Đơn chuyển khoản admin phải xử lý: chờ nhận tiền, hoặc đã nhận tiền mà phần bị hủy chưa hoàn đủ.
     * Đơn đã hủy còn hiện 14 ngày vì tiền có thể về muộn. Thứ tự: cần hoàn, đang chờ, đã hủy. */
    @Query(nativeQuery = true, value = """
            SELECT o.* FROM orders o
            WHERE o.payment_method = 'BANK_TRANSFER'
              AND ((o.payment_status = 'PENDING' AND (o.status <> 'CANCELLED' OR o.created_at > CURRENT_TIMESTAMP - INTERVAL '14 days'))
                OR (o.payment_status = 'SUCCESS'
                    AND (SELECT COALESCE(SUM(s.subtotal + s.shipping_fee), 0) FROM sub_orders s
                         WHERE s.order_id = o.id AND s.status = 'CANCELLED')
                      > (SELECT COALESCE(SUM(t.amount), 0) FROM payment_transactions t
                         WHERE t.order_id = o.id AND t.status = 'REFUNDED' AND t.payload->>'claimId' IS NULL)))
            ORDER BY (o.payment_status = 'SUCCESS') DESC, (o.status = 'CANCELLED'), o.created_at DESC
            LIMIT 200
            """)
    List<Order> findTransfersToHandle();

    /** Đơn chưa giao, chưa trả tiền, tạo trước mốc thời gian. */
    @Query(nativeQuery = true, value = """
            SELECT o.id FROM orders o
            WHERE o.payment_method = 'BANK_TRANSFER' AND o.payment_status = 'PENDING'
              AND o.status IN ('PENDING_PAYMENT', 'PROCESSING') AND o.created_at < :createdBefore
            """)
    List<UUID> findUnpaidTransferIds(@Param("createdBefore") Instant createdBefore);

    /** Khóa đơn hàng khi đổi trạng thái để tránh hai thao tác hủy/xử lý chạy chồng nhau. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.orderNumber = :orderNumber")
    Optional<Order> findByOrderNumberForUpdate(@Param("orderNumber") String orderNumber);
}
