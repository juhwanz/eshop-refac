package com.project.eshop_refact.integration;

import com.project.eshop_refact.domain.user.User;
import com.project.eshop_refact.domain.user.UserDto;
import com.project.eshop_refact.domain.user.UserRepository;
import com.project.eshop_refact.domain.user.UserRoleEnum;
import com.project.eshop_refact.domain.user.UserService;
import com.project.eshop_refact.global.exception.BusinessException;
import com.project.eshop_refact.global.exception.ErrorCode;
import com.project.eshop_refact.global.security.JwtUtil;
import com.project.eshop_refact.integration.support.MariaDbRedisIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Refresh Token Rotation이 Redis에서 원자적으로 수행되는지 검증합니다.
 */
@SpringBootTest
class RefreshTokenRotationIntegrationTest extends MariaDbRedisIntegrationTest {

    private static final String EMAIL = "rotation@test.com";
    private static final String PASSWORD = "Password1!";

    @Autowired UserService userService;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired StringRedisTemplate redis;
    @Autowired JwtUtil jwtUtil;

    @AfterEach
    void cleanUp() {
        users.deleteAll();
    }

    @Test
    void concurrentReissueOfSameTokenRotatesExactlyOnce() throws Exception {
        String original = login();
        int requests = 10;
        var executor = Executors.newFixedThreadPool(requests);
        CountDownLatch ready = new CountDownLatch(requests);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < requests; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("start timeout");
                    }
                    try {
                        return userService.reissue(request(original));
                    } catch (BusinessException exception) {
                        return exception.getErrorCode();
                    }
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(20, TimeUnit.SECONDS));
            }

            assertThat(results.stream().filter(UserDto.TokenResponse.class::isInstance).count()).isEqualTo(1);
            assertThat(results.stream().filter(value -> value == ErrorCode.INVALID_TOKEN).count()).isEqualTo(requests - 1);

            String rotated = results.stream()
                    .filter(UserDto.TokenResponse.class::isInstance)
                    .map(UserDto.TokenResponse.class::cast)
                    .findFirst().orElseThrow().getRefreshToken();
            assertThat(rotated).isNotEqualTo(original);

            // 교체된 이전 토큰은 재사용할 수 없고 새 토큰만 다음 교체에 쓸 수 있습니다.
            assertThatThrownBy(() -> userService.reissue(request(original)))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_TOKEN);
            assertThat(userService.reissue(request(rotated)).getRefreshToken()).isNotEqualTo(rotated);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void storedStateIsHashedAndExpiresWithRefreshToken() {
        String refreshToken = login();

        String stored = redis.opsForValue().get("RT:" + EMAIL);
        Long ttl = redis.getExpire("RT:" + EMAIL, TimeUnit.MILLISECONDS);

        assertThat(stored).isNotEqualTo(refreshToken).hasSize(64);
        assertThat(ttl).isPositive().isLessThanOrEqualTo(jwtUtil.getRefreshTokenTime());
    }

    private String login() {
        users.save(new User(EMAIL, passwordEncoder.encode(PASSWORD), "rotation", UserRoleEnum.USER));
        UserDto.LoginRequest login = new UserDto.LoginRequest();
        login.setEmail(EMAIL);
        login.setPassword(PASSWORD);
        return userService.login(login).getRefreshToken();
    }

    private static UserDto.RefreshRequest request(String token) {
        UserDto.RefreshRequest request = new UserDto.RefreshRequest();
        ReflectionTestUtils.setField(request, "refreshToken", token);
        return request;
    }
}
