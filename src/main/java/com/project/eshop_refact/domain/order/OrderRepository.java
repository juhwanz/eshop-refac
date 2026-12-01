package com.project.eshop_refact.domain.order;

import com.project.eshop_refact.domain.user.User;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {

    Optional<Order> findByUserIdAndIdempotencyKey(Long userId, byte[] idempotencyKey);

    Page<Order> findAllByUser(User user, Pageable pageable);

    /**
     * 요청자가 소유한 주문의 상품 ID만 조회합니다. 타인 주문과 없는 주문은 빈 결과입니다.
     */
    @Query("select oi.product.id from OrderItem oi where oi.order.id = :orderId and oi.order.user.id = :userId")
    List<Long> findProductIdsByOrderIdAndUserId(@Param("orderId") Long orderId, @Param("userId") Long userId);

    /**
     * 같은 주문의 동시 취소 요청을 직렬화하고 잠금 획득 후 최신 상태를 다시 확인합니다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "10000"))
    @Query("select o from Order o where o.id = :orderId")
    Optional<Order> findByIdForUpdate(@Param("orderId") Long orderId);
}
