package com.aquarium.order.repository;

import com.aquarium.order.entity.Order;
import com.aquarium.order.entity.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface OrderRepository extends JpaRepository<Order, UUID> {
    Optional<Order> findByOrderNumber(String orderNumber);
    List<Order> findTop50ByUserIdOrderByCreatedAtDesc(UUID userId);
    List<Order> findByStatusOrderByCreatedAtDesc(OrderStatus status);
    boolean existsByOrderNumber(String orderNumber);

    /** Đơn chuyển khoản admin phải xử lý: chờ nhận tiền, hoặc đã nhận tiền nhưng đơn bị hủy nên phải hoàn. */
    @Query(nativeQuery = true, value = """
            SELECT * FROM orders
            WHERE payment_method = 'BANK_TRANSFER'
              AND ((payment_status = 'PENDING' AND status <> 'CANCELLED')
                OR (payment_status = 'SUCCESS' AND status = 'CANCELLED'))
            ORDER BY created_at DESC
            LIMIT 200
            """)
    List<Order> findTransfersToHandle();

    /** Khóa đơn hàng khi đổi trạng thái để tránh hai thao tác hủy/xử lý chạy chồng nhau. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") UUID id);
}
