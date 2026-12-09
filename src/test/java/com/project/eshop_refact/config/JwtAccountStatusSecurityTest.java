package com.project.eshop_refact.config;

import com.project.eshop_refact.domain.queue.QueueController;
import com.project.eshop_refact.domain.queue.QueueDto;
import com.project.eshop_refact.domain.queue.QueueStatus;
import com.project.eshop_refact.domain.queue.WaitingQueueService;
import com.project.eshop_refact.domain.user.User;
import com.project.eshop_refact.domain.user.UserRoleEnum;
import com.project.eshop_refact.domain.user.UserStatus;
import com.project.eshop_refact.global.security.JwtAuthenticationFilter;
import com.project.eshop_refact.global.security.JwtUtil;
import com.project.eshop_refact.global.security.RestAccessDeniedHandler;
import com.project.eshop_refact.global.security.RestAuthenticationEntryPoint;
import com.project.eshop_refact.global.security.SecurityConfig;
import com.project.eshop_refact.global.security.UserDetailsImpl;
import com.project.eshop_refact.global.security.UserDetailsServiceImpl;
import io.jsonwebtoken.Claims;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * JWT 인증 시 현재 계정 상태를 강제하는지 검증합니다.
 * 서명이 유효한 Access Token이라도 ACTIVE가 아니거나 사라진 계정은 보호된 자원에서 401로 거절됩니다.
 */
@WebMvcTest(controllers = QueueController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class
})
class JwtAccountStatusSecurityTest {

    private static final String TOKEN = "valid-access-token";
    private static final String EMAIL = "status@test.com";

    @Autowired MockMvc mockMvc;
    @Autowired SecurityFilterChain securityFilterChain;
    @MockitoBean WaitingQueueService waitingQueueService;
    @MockitoBean JwtUtil jwtUtil;
    @MockitoBean UserDetailsServiceImpl userDetailsService;
    @MockitoBean RedisTemplate<String, String> redisTemplate;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        Claims claims = mock(Claims.class);
        given(claims.get("type")).willReturn("ACCESS");
        given(claims.getSubject()).willReturn(EMAIL);
        given(jwtUtil.getClaimsIfValid(TOKEN)).willReturn(claims);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        given(redisTemplate.opsForValue()).willReturn(values);
    }

    @Test
    @DisplayName("실제 보안 필터 순서를 출력하고 JWT 인증이 인가보다 먼저 실행되는지 확인한다")
    void printSecurityFilterChainOrder() {
        List<Filter> filters = securityFilterChain.getFilters();

        System.out.println("Spring Security 필터 실행 순서");
        for (int index = 0; index < filters.size(); index++) {
            System.out.printf("%2d. %s%n", index + 1, filters.get(index).getClass().getSimpleName());
        }

        assertThat(filters).extracting(Object::getClass)
                .containsSubsequence(JwtAuthenticationFilter.class, AuthorizationFilter.class);
    }

    @Test
    @DisplayName("ACTIVE 계정의 유효한 Access Token은 인증된다")
    void activeAccountIsAuthenticated() throws Exception {
        given(userDetailsService.loadUserByUsername(EMAIL)).willReturn(userDetails(UserStatus.ACTIVE));
        given(waitingQueueService.getStatus(10L, 1L))
                .willReturn(new QueueDto.Response(QueueStatus.NOT_REGISTERED, null));

        mockMvc.perform(get("/api/products/10/queue").header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @EnumSource(value = UserStatus.class, names = {"LOCKED", "DELETED"})
    @DisplayName("LOCKED·DELETED 계정의 기존 Access Token은 401로 거절된다")
    void inactiveAccountIsRejected(UserStatus status) throws Exception {
        given(userDetailsService.loadUserByUsername(EMAIL)).willReturn(userDetails(status));

        mockMvc.perform(get("/api/products/10/queue").header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));

        verifyNoInteractions(waitingQueueService);
    }

    @Test
    @DisplayName("사라진 사용자의 Access Token도 500이 아닌 같은 401로 거절된다")
    void missingSubjectIsRejected() throws Exception {
        given(userDetailsService.loadUserByUsername(EMAIL)).willThrow(new UsernameNotFoundException("missing"));

        mockMvc.perform(get("/api/products/10/queue").header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));

        verifyNoInteractions(waitingQueueService);
    }

    private UserDetailsImpl userDetails(UserStatus status) {
        User user = new User(EMAIL, "pw", "status", UserRoleEnum.USER);
        ReflectionTestUtils.setField(user, "id", 1L);
        ReflectionTestUtils.setField(user, "status", status);
        return new UserDetailsImpl(user);
    }
}
