package com.example.demo.Security;

import com.example.demo.service.CustomUserDetailsService;

import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Component
public class JwtFilter extends OncePerRequestFilter {

    private static final Logger logger =
            LoggerFactory.getLogger(JwtFilter.class);

    private static final List<RequestMatcher> PUBLIC_REQUEST_MATCHERS = List.of(
            new AntPathRequestMatcher("/error"),
            new AntPathRequestMatcher("/api/users/login", HttpMethod.POST.name()),
            new AntPathRequestMatcher("/api/users/register", HttpMethod.POST.name()),
            new AntPathRequestMatcher("/api/users/forgot-password", HttpMethod.POST.name()),
            new AntPathRequestMatcher("/api/users/reset-password", HttpMethod.POST.name()),
            new AntPathRequestMatcher("/api/product-price/**", HttpMethod.GET.name()),
            new AntPathRequestMatcher("/api/gold-rate", HttpMethod.GET.name()),
            new AntPathRequestMatcher("/api/products", HttpMethod.GET.name()),
            new AntPathRequestMatcher("/api/products/**", HttpMethod.GET.name())
    );

    private final JwtUtil jwtUtil;
    private final CustomUserDetailsService userDetailsService;

    // Constructor injection
    public JwtFilter(
            JwtUtil jwtUtil,
            CustomUserDetailsService userDetailsService) {
        this.jwtUtil = jwtUtil;
        this.userDetailsService = userDetailsService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain)
            throws ServletException, IOException {

        String authHeader = request.getHeader("Authorization");

        // No Bearer token: continue through the filter chain.
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = authHeader.substring(7).trim();
        boolean publicEndpoint = isPublicRequest(request);

        if (token.isEmpty()) {
            if (publicEndpoint) {
                SecurityContextHolder.clearContext();
                filterChain.doFilter(request, response);
                return;
            }
            writeUnauthorized(response, "Empty JWT token");
            return;
        }

        try {
            String email = jwtUtil.extractEmail(token);

            if (email == null || email.isBlank()) {
                if (publicEndpoint) {
                    SecurityContextHolder.clearContext();
                    filterChain.doFilter(request, response);
                    return;
                }
                writeUnauthorized(response, "Invalid JWT token");
                return;
            }

            if (SecurityContextHolder.getContext().getAuthentication() == null) {

                UserDetails userDetails =
                        userDetailsService.loadUserByUsername(email);

                if (!jwtUtil.validateToken(token, userDetails)) {
                    if (publicEndpoint) {
                        SecurityContextHolder.clearContext();
                        filterChain.doFilter(request, response);
                        return;
                    }
                    writeUnauthorized(response, "Invalid JWT token");
                    return;
                }

                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(
                                userDetails,
                                null,
                                userDetails.getAuthorities()
                        );

                authentication.setDetails(
                        new WebAuthenticationDetailsSource()
                                .buildDetails(request)
                );

                SecurityContextHolder.getContext()
                        .setAuthentication(authentication);
            }

            filterChain.doFilter(request, response);

        } catch (ExpiredJwtException ex) {
            SecurityContextHolder.clearContext();
            if (publicEndpoint) {
                filterChain.doFilter(request, response);
                return;
            }
            writeUnauthorized(response, "JWT token expired");

        } catch (UsernameNotFoundException ex) {
            SecurityContextHolder.clearContext();
            if (publicEndpoint) {
                filterChain.doFilter(request, response);
                return;
            }
            writeUnauthorized(response, "User not found");

        } catch (JwtException | IllegalArgumentException ex) {
            SecurityContextHolder.clearContext();
            if (publicEndpoint) {
                filterChain.doFilter(request, response);
                return;
            }
            logger.warn("JWT validation failed: {}", ex.getClass().getSimpleName());
            writeUnauthorized(response, "Invalid JWT token");
        }
    }

    private boolean isPublicRequest(HttpServletRequest request) {
        if (request.getServletPath() == null && request.getPathInfo() == null) {
            return false;
        }
        for (RequestMatcher matcher : PUBLIC_REQUEST_MATCHERS) {
            if (matcher.matches(request)) {
                return true;
            }
        }
        return false;
    }

    private void writeUnauthorized(
            HttpServletResponse response,
            String message) throws IOException {

        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");

        // Fixed messages above contain no user-supplied text.
        response.getWriter().write(
                "{\"success\":false,\"message\":\"" + message + "\"}"
        );
    }
}
