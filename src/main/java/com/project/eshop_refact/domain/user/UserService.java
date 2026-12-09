package com.project.eshop_refact.domain.user;


import com.project.eshop_refact.global.security.JwtUtil;
import com.project.eshop_refact.global.exception.BusinessException;
import com.project.eshop_refact.global.exception.DatabaseConstraintViolations;
import com.project.eshop_refact.global.exception.ErrorCode;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
// 조회 메서드에는 읽기 전용 트랜잭션을 기본으로 적용합니다.
@Transactional(readOnly = true)
public class UserService {

    private static final String REFRESH_TOKEN_KEY_PREFIX = "RT:";

    /**
     * 저장된 Refresh Token 해시가 요청 토큰과 같을 때만 새 토큰 해시로 교체합니다.
     * 비교와 교체를 한 번에 수행해 같은 토큰의 동시 재발급 중 하나만 성공합니다.
     */
    private static final DefaultRedisScript<Long> ROTATE_REFRESH_TOKEN = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then "
                    + "redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3]) return 1 "
                    + "else return 0 end",
            Long.class);

    // 존재하지 않는 사용자 로그인에도 같은 비용의 비밀번호 비교를 수행하기 위한 기준 해시입니다.
    private static final String TIMING_EQUALIZER_PASSWORD = "eshop-timing-equalizer-password";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final RedisTemplate<String, String> redisTemplate;
    private final LoginAttemptService loginAttemptService;

    private volatile String timingEqualizerHash;

    @Transactional  // 쓰기 작업
    public void signup(UserDto.SignupRequest requestDto){
        String email = requestDto.getEmail();

        Optional<User> checkUser = userRepository.findByEmail(email);
        if(checkUser.isPresent()) throw new BusinessException(ErrorCode.EMAIL_DUPLICATION);

        // 비밀번호는 단방향 해시 함수를 통해 암호화하여 저장합니다.
        String password = passwordEncoder.encode(requestDto.getPassword());
        UserRoleEnum role = UserRoleEnum.USER;

        User user = new User(requestDto.getEmail(), password, requestDto.getUsername(), role);
        try {
            userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            // 신규 사용자 INSERT에서 ID는 DB가 생성하고 이메일만 고유한 사용자 입력값입니다.
            if (DatabaseConstraintViolations.isUniqueViolation(exception)) {
                throw new BusinessException(ErrorCode.EMAIL_DUPLICATION);
            }
            throw exception;
        }
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public UserDto.TokenResponse login(UserDto.LoginRequest requestDto){
        Optional<User> found = userRepository.findByEmail(requestDto.getEmail());
        if (found.isEmpty()) {
            // 응답 시간 차이로 가입 여부를 추측하지 못하도록 없는 사용자도 비밀번호 비교를 수행합니다.
            passwordEncoder.matches(requestDto.getPassword(), timingEqualizerHash());
            throw new BusinessException(ErrorCode.LOGIN_FAILED);
        }
        User user = found.get();

        boolean passwordMatches = passwordEncoder.matches(requestDto.getPassword(), user.getPassword());
        if (!loginAttemptService.apply(user.getId(), passwordMatches)) {
            throw new BusinessException(ErrorCode.LOGIN_FAILED);
        }

        String accessToken = jwtUtil.createToken(user.getEmail(), user.getRole());
        String refreshToken = jwtUtil.createRefreshToken(user.getEmail());

        // Refresh Token 원문 대신 해시를 JWT 만료와 같은 TTL로 저장합니다.
        redisTemplate.opsForValue().set(
                refreshTokenKey(user.getEmail()),
                hash(refreshToken),
                jwtUtil.getRefreshTokenTime(),
                TimeUnit.MILLISECONDS
        );

        return new UserDto.TokenResponse(accessToken, refreshToken);
    }

    /**
     * Refresh Token Rotation
     * 현재 활성 계정이고 저장된 최신 토큰과 일치할 때만 새 토큰으로 원자적으로 교체합니다.
     * 이미 교체된 이전 토큰과 동시 요청 중 늦은 요청은 INVALID_TOKEN으로 거절합니다.
     */
    public UserDto.TokenResponse reissue(UserDto.RefreshRequest requestDto){
        String refreshToken = requestDto.getRefreshToken();

        Claims claims = jwtUtil.getClaimsIfValid(refreshToken);
        if(claims == null || !"REFRESH".equals(claims.get("type"))){
            throw new BusinessException(ErrorCode.INVALID_TOKEN);
        }

        String email = claims.getSubject();

        // 없는 사용자와 비활성 계정은 토큰 오류와 구분하지 않고 거절합니다.
        User user = userRepository.findByEmail(email)
                .filter(found -> found.getStatus() == UserStatus.ACTIVE)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_TOKEN));

        String newAccessToken = jwtUtil.createToken(user.getEmail(), user.getRole());
        String newRefreshToken = jwtUtil.createRefreshToken(user.getEmail());

        Long rotated = redisTemplate.execute(
                ROTATE_REFRESH_TOKEN,
                List.of(refreshTokenKey(email)),
                hash(refreshToken),
                hash(newRefreshToken),
                Long.toString(jwtUtil.getRefreshTokenTime())
        );
        if (rotated == null || rotated != 1L) {
            throw new BusinessException(ErrorCode.INVALID_TOKEN);
        }

        return new UserDto.TokenResponse(newAccessToken, newRefreshToken);
    }

    public void logout(String accessToken, String email){
        redisTemplate.delete(refreshTokenKey(email));

        long expiration = jwtUtil.getExpiration(accessToken);
        long now = System.currentTimeMillis();
        long ttl = expiration - now;

        if(ttl > 0){
            redisTemplate.opsForValue().set(
                    "BLACKLIST:" + accessToken, "logout", ttl, TimeUnit.MILLISECONDS
            );
        }
    }

    private String timingEqualizerHash() {
        String hash = timingEqualizerHash;
        if (hash == null) {
            hash = passwordEncoder.encode(TIMING_EQUALIZER_PASSWORD);
            timingEqualizerHash = hash;
        }
        return hash;
    }

    private static String refreshTokenKey(String email) {
        return REFRESH_TOKEN_KEY_PREFIX + email;
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", exception);
        }
    }
}
