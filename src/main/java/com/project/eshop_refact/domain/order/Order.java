package com.project.eshop_refact.domain.order;

import com.project.eshop_refact.domain.user.User;
import com.project.eshop_refact.global.exception.BusinessException;
import com.project.eshop_refact.global.exception.ErrorCode;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 주문(Order) 도메인 엔티티
 */
@Entity
@Getter
@NoArgsConstructor
@EntityListeners(AuditingEntityListener.class)
@Table(name = "orders", uniqueConstraints = @UniqueConstraint(
        name = "uk_orders_user_idempotency", columnNames = {"user_id", "idempotency_key"}))
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL)
    private List<OrderItem> orderItems = new ArrayList<>();

    @CreatedDate
    @Column(nullable = false, updatable = false)
    private LocalDateTime orderDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private OrderStatus status;

    @Column(name = "idempotency_key", length = 128, updatable = false)
    private byte[] idempotencyKey;

    @Column(name = "request_fingerprint", length = 64, updatable = false)
    private String requestFingerprint;

    public void identifyRequest(OrderRequestIdentity identity) {
        if (idempotencyKey != null) {
            throw new IllegalStateException("요청 식별자는 변경할 수 없습니다.");
        }
        idempotencyKey = identity.keyBytes();
        requestFingerprint = identity.fingerprint();
    }

    // 연관관계 편의 메서드
    public void addOrderItem(OrderItem orderItem){
        orderItems.add(orderItem);
        orderItem.setOrder(this);
    }

    /**
     * 주문 생성 정적 팩토리 메서드
     * 연관관계 매핑 및 초기 상태 설정을 캡슐화합니다.
     */
    public static Order createOrder(User user, List<OrderItem> orderItems){
        Order order = new Order();
        order.user = user;
        for(OrderItem orderItem : orderItems){
            order.addOrderItem(orderItem);
        }
        order.status = OrderStatus.ORDER;

        return order;
    }


    /**
     * 주문 취소
     * 주문 상태를 검증한 후 취소 처리 및 하위 주문 상품의 재고를 복구합니다.
     */
    public void cancel(){
        if(this.status != OrderStatus.ORDER){
            throw new BusinessException(ErrorCode.CANNOT_CANCEL_ORDER);
        }

        this.status = OrderStatus.CANCEL;

        for(OrderItem orderItem : orderItems){
            orderItem.getProduct().addStock(orderItem.getCount());
        }
    }

    public boolean isCancelled() {
        return this.status == OrderStatus.CANCEL;
    }

    public long calculateTotalAmount(){
        return orderItems.stream()
                .mapToLong(item -> (long) item.getOrderPrice() * item.getCount())
                .sum();
    }
}
