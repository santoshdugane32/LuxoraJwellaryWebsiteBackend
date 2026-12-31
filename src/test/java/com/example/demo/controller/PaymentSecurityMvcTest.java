package com.example.demo.controller;

import com.example.demo.Security.JwtFilter;
import com.example.demo.Security.JwtUtil;
import com.example.demo.config.CorsConfig;
import com.example.demo.config.SecurityConfig;
import com.example.demo.dto.VerifyPaymentRequest;
import com.example.demo.service.CustomUserDetailsService;
import com.example.demo.service.PaymentService;
import com.razorpay.Order;
import com.razorpay.RazorpayException;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.web.servlet.MockMvc;

import java.lang.reflect.Constructor;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = PaymentController.class)
@Import({SecurityConfig.class, JwtFilter.class, CorsConfig.class})
class PaymentSecurityMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private PaymentService paymentService;

    @MockBean
    private JwtUtil jwtUtil;

    @MockBean
    private CustomUserDetailsService userDetailsService;

    private UserDetails mockValidBearer(String token, String email) {
        UserDetails user = new User(email, "hashed", List.of(new SimpleGrantedAuthority("ROLE_USER")));
        when(jwtUtil.extractEmail(token)).thenReturn(email);
        when(userDetailsService.loadUserByUsername(email)).thenReturn(user);
        when(jwtUtil.validateToken(token, user)).thenReturn(true);
        return user;
    }

    private Order razorpayOrder(JSONObject json) throws Exception {
        Constructor<Order> ctor = Order.class.getDeclaredConstructor(JSONObject.class);
        ctor.setAccessible(true);
        return ctor.newInstance(json);
    }

    @Test
    void unauthenticatedRequestsReturnConsistent401Json() throws Exception {
        mockMvc.perform(post("/api/payment/create-order")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":1}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Authentication required"));

        mockMvc.perform(post("/api/payment/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"razorpayOrderId\":\"o\",\"razorpayPaymentId\":\"p\",\"razorpaySignature\":\"s\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Authentication required"));
    }

    @Test
    void invalidBearerTokenReturnsConsistent401Json() throws Exception {
        when(jwtUtil.extractEmail("bad-token")).thenThrow(new IllegalArgumentException("bad"));

        mockMvc.perform(post("/api/payment/create-order")
                        .header("Authorization", "Bearer bad-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":1}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Invalid JWT token"));
    }

    @Test
    void validationRejectsMissingAndNonPositiveIds() throws Exception {
        mockValidBearer("valid-jwt", "buyer@example.com");

        mockMvc.perform(post("/api/payment/create-order")
                        .header("Authorization", "Bearer valid-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/payment/create-order")
                        .header("Authorization", "Bearer valid-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":0}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/payment/verify")
                        .header("Authorization", "Bearer valid-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":-1,\"razorpayOrderId\":\"o\",\"razorpayPaymentId\":\"p\",\"razorpaySignature\":\"s\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/payment/verify")
                        .header("Authorization", "Bearer valid-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"razorpayOrderId\":\"   \",\"razorpayPaymentId\":\"p\",\"razorpaySignature\":\"s\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void validationRejectsMalformedJsonAndMissingRequiredVerifyFields() throws Exception {
        mockValidBearer("valid-jwt", "buyer@example.com");

        mockMvc.perform(post("/api/payment/create-order")
                        .header("Authorization", "Bearer valid-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-json"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/payment/verify")
                        .header("Authorization", "Bearer valid-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":1,\"razorpayOrderId\":\"order_mvc_1\",\"razorpaySignature\":\"sig_1\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/payment/verify")
                        .header("Authorization", "Bearer valid-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":1,\"razorpayOrderId\":\"order_mvc_1\",\"razorpayPaymentId\":\"pay_1\"}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(paymentService);
    }

    @Test
    void authenticatedValidRequestsAndGatewayErrorsReturnExpectedJson() throws Exception {
        mockValidBearer("valid-jwt", "buyer@example.com");

        Order rzpOrder = razorpayOrder(new JSONObject()
                .put("id", "order_mvc_1")
                .put("amount", 500000)
                .put("currency", "INR")
                .put("status", "created"));
        when(paymentService.createOrder(1L, "buyer@example.com")).thenReturn(rzpOrder);

        mockMvc.perform(post("/api/payment/create-order")
                        .header("Authorization", "Bearer valid-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("order_mvc_1"))
                .andExpect(jsonPath("$.amount").value(500000))
                .andExpect(jsonPath("$.currency").value("INR"));

        when(paymentService.verifyPayment(any(VerifyPaymentRequest.class), eq("buyer@example.com")))
                .thenReturn(true);

        mockMvc.perform(post("/api/payment/verify")
                        .header("Authorization", "Bearer valid-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":1,\"razorpayOrderId\":\"order_mvc_1\",\"razorpayPaymentId\":\"pay_1\",\"razorpaySignature\":\"sig_1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("Payment verified successfully"));

        when(paymentService.createOrder(2L, "buyer@example.com"))
                .thenThrow(new RazorpayException("gateway down"));

        mockMvc.perform(post("/api/payment/create-order")
                        .header("Authorization", "Bearer valid-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":2}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("Unable to reach payment gateway"));
    }

    @Test
    void corsPreflightAllowsConfiguredOriginAndRejectsUnlistedOrigin() throws Exception {
        mockMvc.perform(options("/api/payment/create-order")
                        .header("Origin", "http://16.4.54.198")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "Authorization,Content-Type"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://16.4.54.198"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));

        mockMvc.perform(options("/api/payment/create-order")
                        .header("Origin", "https://unlisted.example")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "Authorization,Content-Type"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
}
