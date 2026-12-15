package com.project.eshop_refact.controller;

import com.project.eshop_refact.domain.order.*;
import com.project.eshop_refact.global.security.JwtUtil;
import com.project.eshop_refact.global.security.RestAuthenticationEntryPoint;
import com.project.eshop_refact.global.security.SecurityConfig;
import com.project.eshop_refact.global.security.UserDetailsImpl;
import com.project.eshop_refact.domain.user.User;
import com.project.eshop_refact.domain.user.UserRoleEnum;
import com.project.eshop_refact.global.exception.BusinessException;
import com.project.eshop_refact.global.exception.ErrorCode;
import com.project.eshop_refact.domain.order.RedissonLockStockFacade;
import com.project.eshop_refact.global.security.UserDetailsServiceImpl;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultHandlers.print;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * OrderController 웹 계층 슬라이스 테스트
 * Spring Security와 멱등성 검증 등 컨트롤러 진입 전후의 인프라적 제어를 포함하여 테스트합니다.
 */
@ActiveProfiles("test")
@Import(RestAuthenticationEntryPoint.class)
@WebMvcTest(controllers = OrderController.class,
        excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = SecurityConfig.class))
class OrderControllerTest {

    @Autowired MockMvc mockMvc;
    @Autowired JsonMapper objectMapper;

    @MockitoBean
    OrderService orderService;
    @MockitoBean RedissonLockStockFacade redissonLockStockFacade;
    @MockitoBean
    OrderIdempotencyService orderIdempotencyService;

    // @WebMvcTest 환경에서 로드되는 Security Filter Chain을 통과하기 위한 의존성 Mocking
    @MockitoBean
    JwtUtil jwtUtil;
    @MockitoBean
    UserDetailsServiceImpl userDetailsServiceImpl;
    @MockitoBean
    RedisTemplate<String, String> redisTemplate;

    private UserDetailsImpl testUserDetails;

    @BeforeEach
    void setUp() {
        // 테스트 간 격리를 위해 매번 새로운 인증 객체 생성
        User user = new User("user@test.com", "pw", "user", UserRoleEnum.USER);
        ReflectionTestUtils.setField(user, "id", 1L);
        testUserDetails = new UserDetailsImpl(user);

    }

    @Test
    @DisplayName("[실패] 대기열 토큰 없이 주문 요청 시 429 Too Many Requests 반환")
    void createOrder_Fail_When_Queue_Token_Invalid() throws Exception {
        // given
        OrderDto.CreateRequest request = new OrderDto.CreateRequest();
        request.setProductId(100L);
        request.setCount(1);

        given(orderIdempotencyService.processOrderWithIdempotency(anyString(), anyLong(), anyLong(), anyInt()))
                .willThrow(new BusinessException(ErrorCode.QUEUE_WAITING));

        // when & then
        mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .with(csrf())
                        .with(user(testUserDetails))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("QUEUE_WAITING"))
                .andDo(print());
    }

    @Test
    @DisplayName("주문 생성 API 성공 테스트")
    void createOrder() throws Exception {
        // given
        OrderDto.CreateRequest request = new OrderDto.CreateRequest();
        request.setProductId(100L);
        request.setCount(2);

        OrderDto.CreateResponse responseDto = new OrderDto.CreateResponse(500L);
        given(orderIdempotencyService.processOrderWithIdempotency(anyString(), eq(1L), eq(100L), eq(2)))
                .willReturn(responseDto);

        // when & then
        mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .with(csrf()) // Spring Security 환경의 POST 요청 검증을 위한 CSRF 토큰 주입
                        .with(user(testUserDetails))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.orderId").value(500L)) // 반환된 ID 확인
                .andDo(print());
    }

    @Test
    @DisplayName(" 실패 : 주문 생성 : 수량이 0 이하일 경우 400 Bad Reques")
    void createOrder_fail() throws Exception{
        //given
        OrderDto.CreateRequest request = new OrderDto.CreateRequest();
        request.setProductId(100L);
        request.setCount(0);

        //when & Then
        mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .with(csrf())
                        .with(user(testUserDetails))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andDo(print());
    }

    @Test
    @DisplayName("[실패] 주문 생성: 재고 부족 시 비즈니스 예외 발생")
    void createOrder_Fail_Out_Of_Stock() throws Exception {
        // given
        OrderDto.CreateRequest request = new OrderDto.CreateRequest();
        request.setProductId(100L);
        request.setCount(10); // 요청 수량

        // Mock 대상 수정 (Facade -> IdempotencyService)
        given(orderIdempotencyService.processOrderWithIdempotency(anyString(), anyLong(), anyLong(), anyInt()))
                .willThrow(new BusinessException(ErrorCode.OUT_OF_STOCK));
        // when & then
        mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .with(csrf())
                        .with(user(testUserDetails))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest()) // ErrorCode에 정의된 상태 코드에 맞게 변경
                .andDo(print());
    }
    @Test
    @DisplayName("주문 목록 조회 API 성공 테스트")
    void getOrders() throws Exception {
        // given
        Order order = new Order();

        ReflectionTestUtils.setField(order, "id", 10L);
        ReflectionTestUtils.setField(order, "status", OrderStatus.ORDER);

        // 순수 엔티티 상태(Mock)에서의 지연 로딩(N+1) 관련 예외를 방지하기 위해 명시적으로 빈 리스트 할당
        ReflectionTestUtils.setField(order, "orderItems", new ArrayList<>()); // N+1 방지용 빈 리스트

        Page<OrderDto.Response> pageResponse = new PageImpl<>(List.of(new OrderDto.Response(order)));

        given(orderService.getOrders(eq(1L), any())).willReturn(pageResponse);

        // when & then
        mockMvc.perform(get("/api/orders")
                        .with(user(testUserDetails)))// GET 요청은 CSRF 토큰 불필요 (조회니까)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].orderId").value(10L))
                .andExpect(jsonPath("$.data.content[0].orderStatus").value("ORDER"))
                .andDo(print());
    }


    @Test
    @DisplayName("[실패] Idempotency-Key 헤더 누락 시 500이 아닌 400을 반환한다")
    void createOrder_Fail_When_Idempotency_Key_Missing() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .with(csrf())
                        .with(user(testUserDetails))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":100,\"count\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT_VALUE"))
                .andExpect(jsonPath("$.message").value("필수 요청 헤더가 없습니다: Idempotency-Key"));
    }

    @Test
    @DisplayName("[실패] 읽을 수 없는 JSON 본문은 400을 반환한다")
    void createOrder_Fail_When_Body_Malformed() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", "malformed-body")
                        .with(csrf())
                        .with(user(testUserDetails))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT_VALUE"));
    }

    @Test
    @DisplayName("[실패] 서버 내부 상태 예외는 내부 메시지를 노출하지 않는다")
    void createOrder_Fail_Does_Not_Expose_Internal_Message() throws Exception {
        given(orderIdempotencyService.processOrderWithIdempotency(anyString(), eq(1L), eq(100L), eq(1)))
                .willThrow(new IllegalStateException("Redis 대기열 스크립트 결과가 없습니다."));

        mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", "internal")
                        .with(csrf())
                        .with(user(testUserDetails))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":100,\"count\":1}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value(ErrorCode.INTERNAL_SERVER_ERROR.getMessage()));
    }
}
