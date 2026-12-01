package com.project.eshop_refact.global.security;

import com.project.eshop_refact.domain.user.UserRoleEnum;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.Key;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

/**
 * JWT 생성, 파싱 및 유효성 검증을 담당하는 유틸리티 클래스
 * Access Token과 Refresh Token의 발급과 생명주기를 관리합니다.
 */
@Slf4j
@Component
public class JwtUtil {

    private final long expirationTime;
    private final String secretKeyString;
    private final long refreshTokenTime;
    private Key key;

    public JwtUtil(
            @Value("${jwt.expiration-time}") long expirationTime,
            @Value("${jwt.secret}") String secretKeyString,
            @Value("${jwt.refresh-expiration-time:1209600000}") long refreshTokenTIme
    ) {
        this.expirationTime = expirationTime;
        this.secretKeyString = secretKeyString;
        this.refreshTokenTime = refreshTokenTIme;
    }

    @PostConstruct
    public void init() {
        byte[] keyBytes = Base64.getDecoder().decode(secretKeyString);
        this.key = Keys.hmacShaKeyFor(keyBytes);
    }

    // API 인가(Authorization) 처리를 위한 Access Token 발급
    public String createToken(String username, UserRoleEnum role){
        return createJwt(username, role.name(), "ACCESS", expirationTime);
    }

    // Access Token 갱신을 위한 Refresh Token 발급 (권한 Claim 제외)
    public String createRefreshToken(String username){
        return createJwt(username, null, "REFRESH", refreshTokenTime);
    }

    /**
     * Refresh Token 수명(ms)
     * Redis에 저장하는 Refresh Token 상태의 TTL을 JWT 만료와 같은 기준으로 맞추기 위해 사용합니다.
     */
    public long getRefreshTokenTime() {
        return refreshTokenTime;
    }

    private String createJwt(String username, String role, String type, long expTime){
        Date now = new Date();
        JwtBuilder builder = Jwts.builder()
                // 같은 사용자·같은 초에 발급돼도 토큰이 항상 달라지도록 고유 식별자를 부여합니다.
                .setId(UUID.randomUUID().toString())
                .setSubject(username)
                .claim("type", type)
                .setIssuedAt(now)
                .setExpiration(new Date(now.getTime() + expTime))
                .signWith(key);
        if(role != null) builder.claim("auth", role);
        return builder.compact();
    }

    /**
     * 토큰 서명 검증 및 Claims 추출
     * 예외 발생 시 로깅만 수행하고 null을 반환하여, 호출부(Filter)가 예외 처리가 아닌 흐름 제어에 집중하도록 설계했습니다.
     * 예외 메시지에는 토큰 일부가 포함될 수 있으므로 로그에는 실패 유형만 남깁니다.
     */
    public Claims getClaimsIfValid(String token){
        try {
            return Jwts.parserBuilder().setSigningKey(key).build().parseClaimsJws(token).getBody();
        } catch (ExpiredJwtException e) {
            // 토큰 만료는 정상적인 인증 흐름의 일부이므로 별도 유형으로 구분합니다.
            log.warn("만료된 JWT 토큰입니다.");
        } catch (JwtException | IllegalArgumentException e) {
            log.warn("유효하지 않은 JWT 토큰입니다. 유형: {}", e.getClass().getSimpleName());
        }
        return null;
    }

    public long getExpiration(String token){
        return Jwts.parserBuilder()
                .setSigningKey(key)
                .build()
                .parseClaimsJws(token)
                .getBody()
                .getExpiration()
                .getTime();
    }
}
