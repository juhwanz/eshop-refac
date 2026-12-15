package com.project.eshop_refact.global.security;

import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
/**
 * JWT 기반 커스텀 인증 필터
 * HTTP 요청의 Authorization 헤더에서 JWT를 추출하여 유효성, 토큰 타입,
 * 블랙리스트 등록 여부와 현재 계정 상태를 검증한 후 SecurityContext에 인증 정보를 저장합니다.
 */
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtUtil jwtUtil;
    private final UserDetailsServiceImpl userDetailsServiceImpl;
    private final RedisTemplate<String, String> redisTemplate;
    private final RestAuthenticationEntryPoint entryPoint;

    /**
     * 토큰 검증이 불필요한 화이트리스트 경로에 대해 필터 로직을 생략합니다.
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request){
        String path = request.getRequestURI();
        return path.equals("/")
                || path.equals("/api/users/signup")
                || path.equals("/api/users/login")
                || path.equals("/api/users/reissue")
                || path.startsWith("/v3/api-docs")
                || path.startsWith("/swagger-ui")
                || path.equals("/actuator/health")
                || path.startsWith("/actuator/health/");
    }

    // 요청에 담긴 JWT 확인해서. 이번 요청을 보낸 사용자가 누구인지 Security에 등록.
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException{
        String header = request.getHeader("Authorization");

        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7);
            Claims claims = jwtUtil.getClaimsIfValid(token);

            // Refresh Token이 인증(API 접근) 용도로 오용되는 것을 방지하기 위해 Access Token을 명시적으로 확인합니다.
            if (claims != null && "ACCESS".equals(claims.get("type"))) {

                // Redis 블랙리스트에 등록된 로그아웃 Access Token의 인증 요청을 거부합니다.
                String isLogout = redisTemplate.opsForValue().get("BLACKLIST:" + token);
                if (StringUtils.hasText(isLogout)) {
                    entryPoint.commence(request, response,
                            new BadCredentialsException("로그아웃된 토큰입니다."));
                    return;
                }

                // 없는 사용자와 비활성 계정은 인증하지 않아 보호된 자원에서 동일한 401로 거절됩니다.
                UserDetails userDetails = loadAuthenticatableUser(claims.getSubject());
                if (userDetails != null) {
                    UsernamePasswordAuthenticationToken authentication =
                            new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());

                    authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                }
            }
        }
        filterChain.doFilter(request, response);
    }

    private UserDetails loadAuthenticatableUser(String email) {
        try {
            UserDetails userDetails = userDetailsServiceImpl.loadUserByUsername(email);
            boolean usable = userDetails.isEnabled()
                    && userDetails.isAccountNonLocked()
                    && userDetails.isAccountNonExpired()
                    && userDetails.isCredentialsNonExpired();
            return usable ? userDetails : null;
        } catch (UsernameNotFoundException exception) {
            return null;
        }
    }

}
