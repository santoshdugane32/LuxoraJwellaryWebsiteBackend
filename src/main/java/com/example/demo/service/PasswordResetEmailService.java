package com.example.demo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

@Service
public class PasswordResetEmailService {

    private static final Logger logger =
            LoggerFactory.getLogger(PasswordResetEmailService.class);

    private final String frontendUrl;
    private final String fromAddress;
    private final String smtpHost;
    private final int smtpPort;
    private final String smtpUsername;
    private final String smtpPassword;
    private final boolean smtpAuth;
    private final boolean smtpStartTls;
    private final long expirationMinutes;

    public PasswordResetEmailService(
            @Value("${app.frontend-url:http://localhost:5173}") String frontendUrl,
            @Value("${app.password-reset.from:}") String fromAddress,
            @Value("${spring.mail.host:}") String smtpHost,
            @Value("${spring.mail.port:587}") int smtpPort,
            @Value("${spring.mail.username:}") String smtpUsername,
            @Value("${spring.mail.password:}") String smtpPassword,
            @Value("${spring.mail.properties.mail.smtp.auth:true}") boolean smtpAuth,
            @Value("${spring.mail.properties.mail.smtp.starttls.enable:true}") boolean smtpStartTls,
            @Value("${app.password-reset.expiration-minutes:30}") long expirationMinutes) {
        this.frontendUrl = frontendUrl == null ? "" : frontendUrl.trim().replaceAll("/+$", "");
        this.fromAddress = fromAddress == null ? "" : fromAddress.trim();
        this.smtpHost = smtpHost == null ? "" : smtpHost.trim();
        this.smtpPort = smtpPort;
        this.smtpUsername = smtpUsername == null ? "" : smtpUsername;
        this.smtpPassword = smtpPassword == null ? "" : smtpPassword;
        this.smtpAuth = smtpAuth;
        this.smtpStartTls = smtpStartTls;
        this.expirationMinutes = Math.max(5, Math.min(120, expirationMinutes));
    }

    public boolean isConfigured() {
        return !smtpHost.isEmpty()
                && !fromAddress.isEmpty()
                && smtpPort > 0
                && isAllowedFrontendUrl(frontendUrl);
    }

    public void sendResetEmail(String recipientEmail, String rawToken) {
        if (!isConfigured()) {
            logger.warn("Password reset email delivery is not configured");
            throw new IllegalStateException("Password reset email is not configured");
        }

        String encodedToken = URLEncoder.encode(rawToken, StandardCharsets.UTF_8);
        String resetUrl = frontendUrl + "/reset-password?token=" + encodedToken;

        JavaMailSender sender = createMailSender();
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(fromAddress);
        message.setTo(recipientEmail);
        message.setSubject("Reset your LUXORA password");
        message.setText(
                "We received a request to reset your LUXORA account password.\n\n"
                        + "Reset your password using the link below (valid for "
                        + expirationMinutes + " minutes):\n"
                        + resetUrl + "\n\n"
                        + "If you did not request this, you can safely ignore this email."
        );

        try {
            sender.send(message);
        } catch (MailException ex) {
            logger.warn("Password reset email send failed: {}", ex.getClass().getSimpleName());
            throw ex;
        }
    }

    protected JavaMailSender createMailSender() {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(smtpHost);
        sender.setPort(smtpPort);
        if (!smtpUsername.isBlank()) {
            sender.setUsername(smtpUsername);
            sender.setPassword(smtpPassword);
        }
        Properties props = sender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", String.valueOf(smtpAuth));
        props.put("mail.smtp.starttls.enable", String.valueOf(smtpStartTls));
        props.put("mail.smtp.connectiontimeout", "5000");
        props.put("mail.smtp.timeout", "5000");
        props.put("mail.smtp.writetimeout", "5000");
        return sender;
    }

    private boolean isAllowedFrontendUrl(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || host.isBlank()) {
                return false;
            }
            if ("https".equalsIgnoreCase(scheme)) {
                return true;
            }
            return "http".equalsIgnoreCase(scheme)
                    && ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
