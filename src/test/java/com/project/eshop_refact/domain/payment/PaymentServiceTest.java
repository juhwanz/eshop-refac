package com.project.eshop_refact.domain.payment;

import com.project.eshop_refact.domain.order.Order;
import com.project.eshop_refact.domain.order.OrderItem;
import com.project.eshop_refact.domain.order.OrderRepository;
import com.project.eshop_refact.domain.product.Product;
import com.project.eshop_refact.domain.user.User;
import com.project.eshop_refact.domain.user.UserRoleEnum;
import com.project.eshop_refact.global.exception.BusinessException;
import com.project.eshop_refact.global.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    private static final long ORDER_ID = 10L;
    private static final long OWNER_ID = 20L;

    @Mock
    private OrderRepository orderRepository;

    @InjectMocks
    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        User owner = new User("test@test.com", "1234", "tester", UserRoleEnum.USER);
        ReflectionTestUtils.setField(owner, "id", OWNER_ID);
        Product product = new Product("신발", 5_000, 100);
        OrderItem orderItem = OrderItem.createOrderItem(product, 3);
        Order order = Order.createOrder(owner, List.of(orderItem));
        given(orderRepository.findById(ORDER_ID)).willReturn(Optional.of(order));
    }

    @Test
    void rejectsAmountThatDiffersFromOrderTotal() {
        TossPaymentDto.ConfirmRequest request =
                new TossPaymentDto.ConfirmRequest("sample-payment", "sample-order", 14_000L);

        assertThatThrownBy(() -> paymentService.confirm(OWNER_ID, ORDER_ID, request))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_INPUT_VALUE);
    }

    @Test
    void rejectsAnotherUsersOrder() {
        TossPaymentDto.ConfirmRequest request =
                new TossPaymentDto.ConfirmRequest("sample-payment", "sample-order", 15_000L);

        assertThatThrownBy(() -> paymentService.confirm(30L, ORDER_ID, request))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ORDER_NOT_FOUND);
    }

    @Test
    void acceptsOwnersRequestWithMatchingAmount() {
        TossPaymentDto.ConfirmRequest request =
                new TossPaymentDto.ConfirmRequest("sample-payment", "sample-order", 15_000L);

        paymentService.confirm(OWNER_ID, ORDER_ID, request);
    }
}
