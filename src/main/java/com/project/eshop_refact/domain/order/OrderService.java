package com.project.eshop_refact.domain.order;

import com.project.eshop_refact.domain.product.Product;
import com.project.eshop_refact.domain.product.ProductCacheEvictEvent;
import com.project.eshop_refact.domain.product.ProductService;
import com.project.eshop_refact.domain.user.User;
import com.project.eshop_refact.global.exception.BusinessException;
import com.project.eshop_refact.global.exception.ErrorCode;
import com.project.eshop_refact.domain.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;
    private final UserRepository userRepository;
    private final ProductService productService;
    private final ApplicationEventPublisher eventPublisher;

    public Optional<Long> findCompletedOrder(Long userId, OrderRequestIdentity identity) {
        return orderRepository.findByUserIdAndIdempotencyKey(userId, identity.keyBytes())
                .map(order -> {
                    identity.verifyFingerprint(order.getRequestFingerprint());
                    return order.getId();
                });
    }

    /**
     * 주문 생성
     * 상품 락은 호출자인 RedissonLockStockFacade가 트랜잭션 진입 전에 획득합니다.
     */
    @Transactional
    public Long order(Long userId, Long productId, int count, OrderRequestIdentity identity) {
        Optional<Long> completed = findCompletedOrder(userId, identity);
        if (completed.isPresent()) {
            return completed.get();
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));

        Product product = productService.decreaseStock(productId, count);

        OrderItem orderItem = OrderItem.createOrderItem(product, count);
        Order order = Order.createOrder(user, List.of(orderItem));
        order.identifyRequest(identity);

        orderRepository.save(order);
        orderRepository.flush();
        return order.getId();
    }

    /**
     * 주문 목록 조회
     * 컬렉션 Fetch Join과 페이징을 결합하지 않고 연관 항목은 batch fetch로 묶어서 조회합니다.
     */
    public Page<OrderDto.Response> getOrders(Long userId, Pageable pageable){
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));

        Page<Order> orderPage = orderRepository.findAllByUser(user, pageable);

        return orderPage.map(OrderDto.Response::new);
    }

    /**
     * 주문 취소 시 분산 락 획득 기준이 되는 상품 ID 조회
     * 요청자가 소유한 주문만 조회하며, 없는 주문과 타인 주문은 같은 응답으로 거절해 존재 여부를 노출하지 않습니다.
     * 현재 주문 API는 상품 하나로 구성된 주문만 생성합니다.
     */
    public Long getProductIdForCancellation(Long orderId, Long userId) {
        return orderRepository.findProductIdsByOrderIdAndUserId(orderId, userId).stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.ORDER_NOT_FOUND));
    }

    @Transactional
    public void cancelOrder(Long orderId, Long userId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ORDER_NOT_FOUND));

        // 락 획득 전 검증과 별개로 상태 변경 직전에 소유권을 다시 확인합니다.
        if(!order.getUser().getId().equals(userId)){
            throw new BusinessException(ErrorCode.ORDER_NOT_FOUND);
        }

        if (order.isCancelled()) {
            return;
        }

        order.cancel();

        // 재고 복구 후, 변경된 상품의 캐시를 무효화하기 위해 이벤트를 발행합니다.
        order.getOrderItems().forEach(orderItem ->
                eventPublisher.publishEvent(new ProductCacheEvictEvent(orderItem.getProduct().getId()))
        );
    }
}
