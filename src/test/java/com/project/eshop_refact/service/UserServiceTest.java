package com.project.eshop_refact.service;

import com.project.eshop_refact.domain.user.LoginAttemptService;
import com.project.eshop_refact.domain.user.UserService;
import com.project.eshop_refact.global.security.JwtUtil;
import com.project.eshop_refact.domain.user.User;
import com.project.eshop_refact.domain.user.UserRoleEnum;
import com.project.eshop_refact.domain.user.UserDto;
import com.project.eshop_refact.global.exception.BusinessException;
import com.project.eshop_refact.global.exception.ErrorCode;
import com.project.eshop_refact.domain.user.UserRepository;
import com.project.eshop_refact.domain.user.UserStatus;
import io.jsonwebtoken.Claims;
import org.mockito.ArgumentMatchers;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.sql.SQLException;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * UserService 비즈니스 로직 단위 테스트
 * 데이터베이스 및 외부 인프라(Redis, Security)와의 결합을 끊고, Mockito를 활용하여
 * 회원가입(중복 검증, 암호화) 및 로그인(토큰 발급)의 핵심 도메인 흐름을 격리하여 검증합니다.
 */
@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @InjectMocks
    private UserService userService;

    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private JwtUtil jwtUtil;
    @Mock
    private LoginAttemptService loginAttemptService;
    @Mock private RedisTemplate<String, String> redisTemplate;

    @Mock private ValueOperations<String, String> valueOperations;

    @Test
    @DisplayName("회원가입 성공 시나리오")
    void signup_success() {
        //given
        UserDto.SignupRequest request= new UserDto.SignupRequest();
        request.setEmail("test@test.com");
        request.setPassword("1234");
        request.setUsername("tester");

        // 이메일 중복 검증 통과 및 비밀번호 암호화 동작을 Stubbing 합니다.
        when(userRepository.findByEmail(request.getEmail()))
                .thenReturn(Optional.empty());
        when(passwordEncoder.encode(request.getPassword()))
                .thenReturn("encoded_pw");

        // When
        userService.signup(request);

        // Then
        verify(userRepository, times(1)).saveAndFlush(any(User.class));
    }

    @Test
    @DisplayName("회원가입 실패 - 이메일 중복")
    void signup_fail_duplicate() {
        // Given
        UserDto.SignupRequest request = new UserDto.SignupRequest();
        request.setEmail("duplicate@test.com");

        // 저장소에 이미 동일한 이메일이 존재하는 예외 상황을 가정합니다.
        when(userRepository.findByEmail(any())).thenReturn(Optional.of(new User())); // 이미 존재

        // When & Then
        // 비즈니스 예외가 발생하여 회원가입 흐름이 정상적으로 차단되는지 검증합니다.
        assertThrows(BusinessException.class, () -> userService.signup(request));
    }

    @Test
    @DisplayName("중복 조회를 통과했어도 DB의 유일 제약에 걸리면 이메일 중복을 반환한다")
    void signup_fail_when_database_rejects_duplicate_email() {
        UserDto.SignupRequest request = new UserDto.SignupRequest();
        request.setEmail("test@test.com");
        request.setPassword("password123!");
        request.setUsername("tester");

        when(userRepository.findByEmail(request.getEmail())).thenReturn(Optional.empty());
        when(passwordEncoder.encode(request.getPassword())).thenReturn("encoded_pw");
        when(userRepository.saveAndFlush(any(User.class))).thenThrow(
                new DataIntegrityViolationException("duplicate key", new SQLException("duplicate key", "23000", 1062)));

        BusinessException exception = assertThrows(BusinessException.class, () -> userService.signup(request));
        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.EMAIL_DUPLICATION);
    }

    @Test
    @DisplayName("로그인 성공")
    void login_success() {
        // Given
        UserDto.LoginRequest request = new UserDto.LoginRequest();
        request.setEmail("test@test.com");
        request.setPassword("1234");

        User fakeUser = new User("test@test.com", "encodedPw", "tester", UserRoleEnum.USER);

        // 정상적인 회원 조회, 비밀번호 일치, 그리고 JWT 토큰 발급 동작을 정의합니다.
        when(userRepository.findByEmail(any())).thenReturn(Optional.of(fakeUser));
        when(passwordEncoder.matches(any(), any())).thenReturn(true);
        when(loginAttemptService.apply(null, true)).thenReturn(true);
        when(jwtUtil.createToken(any(), any())).thenReturn("access");
        when(jwtUtil.createRefreshToken(any())).thenReturn("refresh");

        // Refresh Token의 Redis 저장을 위한 외부 의존성 동작을 허용합니다.
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        // When
        UserDto.TokenResponse response = userService.login(request);

        // Then
        // 반환된 응답 DTO에 토큰 정보가 올바르게 매핑되었는지 검증합니다.
        assertThat(response.getAccessToken()).isEqualTo("access");
        assertThat(response.getRefreshToken()).isEqualTo("refresh");
    }

    @Test
    @DisplayName("로그인 실패는 상태와 관계없이 동일한 오류를 반환한다")
    void login_failure_is_generic() {
        UserDto.LoginRequest request = new UserDto.LoginRequest();
        request.setEmail("test@test.com");
        request.setPassword("wrong-password");
        User user = new User("test@test.com", "encodedPw", "tester", UserRoleEnum.USER);
        when(userRepository.findByEmail(request.getEmail())).thenReturn(Optional.of(user));
        when(passwordEncoder.matches(request.getPassword(), user.getPassword())).thenReturn(false);
        when(loginAttemptService.apply(null, false)).thenReturn(false);

        assertThatThrownBy(() -> userService.login(request))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.LOGIN_FAILED);
    }

    @Test
    @DisplayName("존재하지 않는 사용자도 일반 로그인 실패로 응답한다")
    void login_missing_user_is_generic() {
        UserDto.LoginRequest request = new UserDto.LoginRequest();
        request.setEmail("missing@test.com");
        request.setPassword("password");
        when(userRepository.findByEmail(request.getEmail())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.login(request))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.LOGIN_FAILED);

        // 응답 시간으로 가입 여부를 추측하지 못하도록 없는 사용자도 비밀번호 비교를 수행합니다.
        verify(passwordEncoder).matches(eq("password"), any());
        verifyNoInteractions(loginAttemptService);
    }

    @Test
    @DisplayName("로그아웃 성공 시 Refresh Token을 삭제하고 Access Token을 남은 만료 시간 동안 차단한다")
    void logout_success() {
        String accessToken = "access-token";
        String email = "test@test.com";
        long expiration = System.currentTimeMillis() + 60_000;
        when(jwtUtil.getExpiration(accessToken)).thenReturn(expiration);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        userService.logout(accessToken, email);

        verify(redisTemplate).delete("RT:" + email);
        verify(valueOperations).set(
                eq("BLACKLIST:" + accessToken),
                eq("logout"),
                longThat(ttl -> ttl > 0 && ttl <= 60_000),
                eq(TimeUnit.MILLISECONDS)
        );
    }

    @Test
    @DisplayName("재발급 성공: 저장된 토큰과 일치하면 새 토큰 해시로 원자적으로 교체한다")
    void reissue_rotates_atomically() {
        User user = new User("test@test.com", "encodedPw", "tester", UserRoleEnum.USER);
        givenRefreshClaims("old-refresh", "test@test.com");
        when(userRepository.findByEmail("test@test.com")).thenReturn(Optional.of(user));
        when(jwtUtil.createToken("test@test.com", UserRoleEnum.USER)).thenReturn("new-access");
        when(jwtUtil.createRefreshToken("test@test.com")).thenReturn("new-refresh");
        when(jwtUtil.getRefreshTokenTime()).thenReturn(1_000L);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("RT:test@test.com")),
                ArgumentMatchers.<Object>any(), ArgumentMatchers.<Object>any(), ArgumentMatchers.<Object>any()))
                .thenReturn(1L);

        UserDto.TokenResponse response = userService.reissue(refreshRequest("old-refresh"));

        assertThat(response.getAccessToken()).isEqualTo("new-access");
        assertThat(response.getRefreshToken()).isEqualTo("new-refresh");
        verify(redisTemplate).execute(any(RedisScript.class), eq(List.of("RT:test@test.com")),
                ArgumentMatchers.<Object>argThat(old -> !"old-refresh".equals(old) && String.valueOf(old).length() == 64),
                ArgumentMatchers.<Object>argThat(next -> !"new-refresh".equals(next) && String.valueOf(next).length() == 64),
                eq("1000"));
    }

    @Test
    @DisplayName("재발급 실패: 이미 교체됐거나 동시 요청에서 진 토큰은 INVALID_TOKEN으로 거절한다")
    void reissue_rejects_stale_token() {
        User user = new User("test@test.com", "encodedPw", "tester", UserRoleEnum.USER);
        givenRefreshClaims("stale-refresh", "test@test.com");
        when(userRepository.findByEmail("test@test.com")).thenReturn(Optional.of(user));
        when(jwtUtil.createRefreshToken("test@test.com")).thenReturn("new-refresh");
        when(redisTemplate.execute(any(RedisScript.class), any(List.class),
                ArgumentMatchers.<Object>any(), ArgumentMatchers.<Object>any(), ArgumentMatchers.<Object>any()))
                .thenReturn(0L);

        assertThatThrownBy(() -> userService.reissue(refreshRequest("stale-refresh")))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_TOKEN);
    }

    @Test
    @DisplayName("재발급 실패: LOCKED·DELETED 계정과 사라진 사용자는 토큰을 교체하지 않고 거절한다")
    void reissue_rejects_inactive_or_missing_account() {
        for (UserStatus status : new UserStatus[]{UserStatus.LOCKED, UserStatus.DELETED}) {
            User user = new User("test@test.com", "encodedPw", "tester", UserRoleEnum.USER);
            ReflectionTestUtils.setField(user, "status", status);
            givenRefreshClaims("refresh", "test@test.com");
            when(userRepository.findByEmail("test@test.com")).thenReturn(Optional.of(user));

            assertThatThrownBy(() -> userService.reissue(refreshRequest("refresh")))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_TOKEN);
        }
        when(userRepository.findByEmail("test@test.com")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> userService.reissue(refreshRequest("refresh")))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_TOKEN);

        verify(redisTemplate, never()).execute(any(RedisScript.class), any(List.class),
                ArgumentMatchers.<Object>any(), ArgumentMatchers.<Object>any(), ArgumentMatchers.<Object>any());
    }

    @Test
    @DisplayName("재발급 실패: Access Token은 재발급에 사용할 수 없다")
    void reissue_rejects_access_token() {
        Claims claims = org.mockito.Mockito.mock(Claims.class);
        when(claims.get("type")).thenReturn("ACCESS");
        when(jwtUtil.getClaimsIfValid("access")).thenReturn(claims);

        assertThatThrownBy(() -> userService.reissue(refreshRequest("access")))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_TOKEN);
        verifyNoInteractions(userRepository);
    }

    private void givenRefreshClaims(String token, String email) {
        Claims claims = org.mockito.Mockito.mock(Claims.class);
        when(claims.get("type")).thenReturn("REFRESH");
        when(claims.getSubject()).thenReturn(email);
        when(jwtUtil.getClaimsIfValid(token)).thenReturn(claims);
    }

    private static UserDto.RefreshRequest refreshRequest(String token) {
        UserDto.RefreshRequest request = new UserDto.RefreshRequest();
        ReflectionTestUtils.setField(request, "refreshToken", token);
        return request;
    }
}
