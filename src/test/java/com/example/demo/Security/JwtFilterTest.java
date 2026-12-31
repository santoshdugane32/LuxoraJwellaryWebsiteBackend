package com.example.demo.Security;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.example.demo.service.CustomUserDetailsService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JwtFilterTest {

    private static final String TEST_SECRET = "test-only-hmac-key-not-for-production-123456";
    private JwtUtil jwtUtil;
    private JwtFilter jwtFilter;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", TEST_SECRET);
        ReflectionTestUtils.setField(jwtUtil, "jwtExpiration", 60_000L);
        jwtUtil.init();

        CustomUserDetailsService uds = mock(CustomUserDetailsService.class);
        jwtFilter = new JwtFilter(jwtUtil, uds);
    }

    private String expiredToken() {
        return Jwts.builder()
                .setSubject("alice@example.com")
                .setIssuedAt(new Date(System.currentTimeMillis() - 120_000L))
                .setExpiration(new Date(System.currentTimeMillis() - 60_000L))
                .signWith(Keys.hmacShaKeyFor(TEST_SECRET.getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256)
                .compact();
    }

    @Test
    void allowsExpiredTokenToProceedOnPublicLoginEndpoint() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/users/login");
        request.setServletPath("/api/users/login");
        request.addHeader("Authorization", "Bearer " + expiredToken());
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        jwtFilter.doFilterInternal(request, response, chain);

        verify(chain).doFilter(request, response);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals(200, response.getStatus());
    }

    @Test
    void allowsExpiredTokenToProceedOnPublicRegisterEndpoint() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/users/register");
        request.setServletPath("/api/users/register");
        request.addHeader("Authorization", "Bearer " + expiredToken());
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        jwtFilter.doFilterInternal(request, response, chain);

        verify(chain).doFilter(request, response);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals(200, response.getStatus());
    }

    @Test
    void rejectsExpiredTokenOnGetLoginEndpointWith401() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users/login");
        request.setServletPath("/api/users/login");
        request.addHeader("Authorization", "Bearer " + expiredToken());
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        jwtFilter.doFilterInternal(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
    }

    @Test
    void rejectsExpiredTokenOnGetRegisterEndpointWith401() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users/register");
        request.setServletPath("/api/users/register");
        request.addHeader("Authorization", "Bearer " + expiredToken());
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        jwtFilter.doFilterInternal(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
    }

    @Test
    void allowsExpiredTokenToProceedOnGetProductPriceEndpoint() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/product-price/42");
        request.setServletPath("/api/product-price/42");
        request.addHeader("Authorization", "Bearer " + expiredToken());
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        jwtFilter.doFilterInternal(request, response, chain);

        verify(chain).doFilter(request, response);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals(200, response.getStatus());
    }

    @Test
    void rejectsExpiredTokenOnPostProductPriceEndpointWith401() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/product-price/42");
        request.setServletPath("/api/product-price/42");
        request.addHeader("Authorization", "Bearer " + expiredToken());
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        jwtFilter.doFilterInternal(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
    }

    @Test
    void rejectsExpiredTokenOnTrailingSlashLoginWith401() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/users/login/");
        request.setServletPath("/api/users/login/");
        request.addHeader("Authorization", "Bearer " + expiredToken());
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        jwtFilter.doFilterInternal(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
    }

    @Test
    void handlesNullServletPathSafelyWithoutNpe() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer " + expiredToken());
        when(request.getServletPath()).thenReturn(null);
        when(request.getPathInfo()).thenReturn(null);
        when(request.getMethod()).thenReturn("GET");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        jwtFilter.doFilterInternal(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
    }

    @Test
    void handlesBlankServletPathSafelyAsProtected() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/users/login");
        request.setServletPath("");
        request.addHeader("Authorization", "Bearer " + expiredToken());
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        jwtFilter.doFilterInternal(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
    }

    @Test
    void rejectsExpiredTokenOnProtectedEndpointWith401() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/orders/my-orders");
        request.setServletPath("/api/orders/my-orders");
        request.addHeader("Authorization", "Bearer " + expiredToken());
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        jwtFilter.doFilterInternal(request, response, chain);

        verify(chain, never()).doFilter(request, response);
        assertEquals(401, response.getStatus());
    }

    @Test
    void logsOnlyExceptionSimpleNameOnMalformedToken() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(JwtFilter.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            String malformedFragment = "malformed-secret-fragment-xyz123";
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/orders/my-orders");
            request.setServletPath("/api/orders/my-orders");
            request.addHeader("Authorization", "Bearer " + malformedFragment);
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);

            jwtFilter.doFilterInternal(request, response, chain);

            verify(chain, never()).doFilter(request, response);
            assertEquals(401, response.getStatus());
            assertFalse(appender.list.isEmpty());

            String loggedMessage = appender.list.get(0).getFormattedMessage();
            assertTrue(loggedMessage.contains("MalformedJwtException"));
            assertFalse(loggedMessage.contains(malformedFragment));
            assertFalse(loggedMessage.contains("JWT strings must contain"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
