package com.consultai.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Validates JWT bearer tokens and checks live user status & token version on every request.
 * Intentionally not annotated as {@code @Component} to prevent duplicate servlet filter registration.
 */
public class JwtAuthFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;
    private final UserRepository userRepository;

    public JwtAuthFilter(JwtService jwtService, UserRepository userRepository) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER_PREFIX)) {
            String rawToken = header.substring(BEARER_PREFIX.length()).trim();
            authenticateIfValid(rawToken);
        }
        filterChain.doFilter(request, response);
    }

    private void authenticateIfValid(String rawToken) {
        if (rawToken.isEmpty()) {
            return;
        }
        try {
            JwtService.JwtClaims claims = jwtService.parseToken(rawToken);
            userRepository.findById(claims.userId())
                    .filter(user -> "ACTIVE".equals(user.status()))
                    .filter(user -> user.tokenVersion() == claims.tokenVersion())
                    .ifPresent(user -> {
                        var auth = new UsernamePasswordAuthenticationToken(
                                user.toAuthenticated(),
                                null,
                                List.of(new SimpleGrantedAuthority("ROLE_" + user.role()))
                        );
                        SecurityContextHolder.getContext().setAuthentication(auth);
                    });
        } catch (RuntimeException ex) {
            SecurityContextHolder.clearContext();
        }
    }
}
