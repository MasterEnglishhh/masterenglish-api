package com.masterenglish.api.infrastructure.security;

import com.masterenglish.api.common.security.SecurityProblemHandler;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.service.AuthSessionService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    private final AuthCookieHelper authCookieHelper;
    private final JwtTokenService jwtTokenService;
    private final AuthSessionService authSessionService;
    private final SecurityProblemHandler problemHandler;

    public JwtAuthenticationFilter(
            AuthCookieHelper authCookieHelper,
            JwtTokenService jwtTokenService,
            AuthSessionService authSessionService,
            SecurityProblemHandler problemHandler) {
        this.problemHandler = Objects.requireNonNull(problemHandler);
        this.authCookieHelper =
                Objects.requireNonNull(authCookieHelper, "authCookieHelper must not be null");
        this.jwtTokenService =
                Objects.requireNonNull(jwtTokenService, "jwtTokenService must not be null");
        this.authSessionService =
                Objects.requireNonNull(authSessionService, "authSessionService must not be null");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        Optional<String> tokenOpt = authCookieHelper.extractAccessToken(request);
        if (tokenOpt.isPresent()
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            String token = tokenOpt.get();
            try {
                JwtClaims claims = jwtTokenService.parseAndValidateToken(token);
                Optional<User> userOpt =
                        authSessionService.findActiveSessionUser(
                                claims.sessionId(), claims.authVersion());
                if (userOpt.isPresent()) {
                    User user = userOpt.get();
                    if (user.isActive() && user.getAuthVersion() == claims.authVersion()) {
                        UserPrincipal principal = UserPrincipal.create(user, claims.sessionId());
                        UsernamePasswordAuthenticationToken authentication =
                                new UsernamePasswordAuthenticationToken(
                                        principal, null, principal.getAuthorities());
                        authentication.setDetails(
                                new WebAuthenticationDetailsSource().buildDetails(request));
                        SecurityContextHolder.getContext().setAuthentication(authentication);
                    }
                }
            } catch (Exception e) {
                log.debug("JWT authentication filter skipped: {}", e.getMessage());
            }
        }

        var authentication = SecurityContextHolder.getContext().getAuthentication();
        String actor = request.getHeader("X-Session-User");
        if (!Set.of("GET", "HEAD", "OPTIONS").contains(request.getMethod())
                && actor != null
                && authentication != null
                && authentication.getPrincipal() instanceof UserPrincipal principal
                && !principal.getId().toString().equals(actor)) {
            problemHandler.handle(
                    request, response, new AccessDeniedException("Session user changed"));
            return;
        }

        filterChain.doFilter(request, response);
    }
}
