package com.auction.server.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * EmailOtpService: Quản lý sinh, gửi và xác minh nghiêm ngặt mã OTP 6 chữ số qua email
 * cho đồng thời nhiều người dùng (Thread-safe, tách biệt theo mục đích REGISTER và RESET_PASSWORD).
 */
public class EmailOtpService {

    public enum Purpose {
        REGISTER,
        RESET_PASSWORD
    }

    public static final Duration DEFAULT_TTL = Duration.ofMinutes(5);
    public static final Duration DEFAULT_VERIFIED_TOKEN_TTL = Duration.ofMinutes(10);
    public static final Duration DEFAULT_RESEND_COOLDOWN = Duration.ofSeconds(30);
    public static final int MAX_VERIFY_ATTEMPTS = 5;

    private static final EmailOtpService INSTANCE = new EmailOtpService();

    private final SecureRandom secureRandom = new SecureRandom();
    private final Map<String, PendingOtp> pendingOtps = new ConcurrentHashMap<>();
    private final Map<String, VerifiedEmailToken> verifiedTokens = new ConcurrentHashMap<>();

    private volatile EmailSender emailSender = new SmtpEmailSender();
    private volatile Duration otpTtl = DEFAULT_TTL;
    private volatile Duration verifiedTokenTtl = DEFAULT_VERIFIED_TOKEN_TTL;
    private volatile Duration resendCooldown = DEFAULT_RESEND_COOLDOWN;

    private EmailOtpService() {
    }

    public static EmailOtpService getInstance() {
        return INSTANCE;
    }

    public void setEmailSender(EmailSender emailSender) {
        this.emailSender = emailSender != null ? emailSender : new SmtpEmailSender();
    }

    public void resetDefaultSender() {
        this.emailSender = new SmtpEmailSender();
        this.otpTtl = DEFAULT_TTL;
        this.verifiedTokenTtl = DEFAULT_VERIFIED_TOKEN_TTL;
        this.resendCooldown = DEFAULT_RESEND_COOLDOWN;
    }

    public void setOtpTtl(Duration ttl) {
        this.otpTtl = ttl != null ? ttl : DEFAULT_TTL;
    }

    public void setResendCooldown(Duration cooldown) {
        this.resendCooldown = cooldown != null ? cooldown : DEFAULT_RESEND_COOLDOWN;
    }

    public void clearAll() {
        pendingOtps.clear();
        verifiedTokens.clear();
    }

    public void requestRegistrationOtp(String email) {
        requestOtp(Purpose.REGISTER, null, email);
    }

    public void requestRegistrationOtp(String optionalUsername, String email) {
        requestOtp(Purpose.REGISTER, optionalUsername, email);
    }

    public void requestPasswordResetOtp(String username, String email) {
        requestOtp(Purpose.RESET_PASSWORD, username, email);
    }

    private void requestOtp(Purpose purpose, String optionalUsername, String email) {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Email không được để trống.");
        }
        String normalizedEmail = normalizeEmail(email);
        String key = otpKey(purpose, normalizedEmail);
        Instant now = Instant.now();

        PendingOtp existing = pendingOtps.get(key);
        if (existing != null && now.isBefore(existing.expiresAt)) {
            long elapsedSec = Duration.between(existing.createdAt, now).getSeconds();
            long cooldownSec = resendCooldown.getSeconds();
            if (elapsedSec < cooldownSec) {
                long remaining = cooldownSec - elapsedSec;
                throw new IllegalArgumentException(
                        "Vui lòng chờ " + remaining + " giây trước khi yêu cầu gửi lại mã OTP.");
            }
        }

        String otpCode = String.format("%06d", secureRandom.nextInt(1_000_000));
        String greetingName = (optionalUsername != null && !optionalUsername.isBlank())
                ? optionalUsername.trim()
                : email.trim();
        try {
            if (purpose == Purpose.RESET_PASSWORD && emailSender instanceof SmtpEmailSender smtp) {
                smtp.sendPasswordResetOtpEmail(email.trim(), greetingName, otpCode);
            } else {
                emailSender.sendOtpEmail(email.trim(), greetingName, otpCode);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Không thể gửi mã OTP tới email " + email.trim() + ": " + e.getMessage(), e);
        }

        pendingOtps.put(key, new PendingOtp(
                purpose,
                normalizedEmail,
                otpCode,
                now,
                now.plus(otpTtl),
                0
        ));
    }

    public String verifyOtpAndIssueToken(String email, String otpCode) {
        return verifyOtpAndIssueToken(Purpose.REGISTER, email, otpCode);
    }

    public String verifyOtpAndIssueToken(Purpose purpose, String email, String otpCode) {
        verifyAndConsumeOtp(purpose, email, otpCode);

        byte[] randomBytes = new byte[24];
        secureRandom.nextBytes(randomBytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        String normalizedEmail = normalizeEmail(email);
        Instant now = Instant.now();
        verifiedTokens.put(token, new VerifiedEmailToken(purpose, token, normalizedEmail, now.plus(verifiedTokenTtl)));
        cleanupExpiredTokens(now);
        return token;
    }

    public void assertVerificationTokenValid(String email, String verificationToken) {
        assertVerificationTokenValid(Purpose.REGISTER, email, verificationToken);
    }

    public void assertVerificationTokenValid(Purpose purpose, String email, String verificationToken) {
        if (verificationToken == null || verificationToken.isBlank()) {
            throw new IllegalArgumentException("Phiên xác minh email không hợp lệ. Vui lòng xác minh lại mã OTP.");
        }
        String normalizedEmail = normalizeEmail(email);
        VerifiedEmailToken record = verifiedTokens.get(verificationToken.trim());
        if (record == null || record.purpose != purpose) {
            throw new IllegalArgumentException("Mã xác minh email không tồn tại hoặc đã được sử dụng. Vui lòng xác minh lại OTP.");
        }
        if (Instant.now().isAfter(record.expiresAt)) {
            verifiedTokens.remove(verificationToken.trim());
            throw new IllegalArgumentException("Phiên xác minh email đã hết hạn (quá 10 phút). Vui lòng yêu cầu mã OTP mới.");
        }
        if (!record.normalizedEmail.equals(normalizedEmail)) {
            throw new IllegalArgumentException("Email không khớp với email đã xác minh OTP.");
        }
    }

    public void consumeVerificationToken(String email, String verificationToken) {
        consumeVerificationToken(Purpose.REGISTER, email, verificationToken);
    }

    public void consumeVerificationToken(Purpose purpose, String email, String verificationToken) {
        if (verificationToken == null || verificationToken.isBlank()) {
            throw new IllegalArgumentException("Thiếu mã xác minh email.");
        }
        String normalizedEmail = normalizeEmail(email);
        VerifiedEmailToken removed = verifiedTokens.remove(verificationToken.trim());
        if (removed == null || removed.purpose != purpose || Instant.now().isAfter(removed.expiresAt)
                || !removed.normalizedEmail.equals(normalizedEmail)) {
            throw new IllegalArgumentException("Phiên xác minh email không hợp lệ hoặc đã hết hạn. Vui lòng xác minh lại OTP.");
        }
    }

    public void verifyAndConsumeOtp(String email, String otpCode) {
        verifyAndConsumeOtp(Purpose.REGISTER, email, otpCode);
    }

    public void verifyAndConsumeOtp(Purpose purpose, String email, String otpCode) {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Email không hợp lệ.");
        }
        if (otpCode == null || !otpCode.trim().matches("\\d{6}")) {
            throw new IllegalArgumentException("Mã OTP phải gồm đúng 6 chữ số.");
        }
        String normalizedEmail = normalizeEmail(email);
        String key = otpKey(purpose, normalizedEmail);
        String trimmedOtp = otpCode.trim();

        final RuntimeException[] failure = new RuntimeException[1];
        pendingOtps.compute(key, (k, pending) -> {
            if (pending == null) {
                failure[0] = new IllegalArgumentException(
                        "Chưa có mã OTP hợp lệ cho email này. Vui lòng nhấn gửi mã OTP trước.");
                return null;
            }
            if (Instant.now().isAfter(pending.expiresAt)) {
                failure[0] = new IllegalArgumentException(
                        "Mã OTP đã hết hạn (quá 5 phút). Vui lòng yêu cầu gửi lại mã mới.");
                return null;
            }
            boolean matched = MessageDigest.isEqual(
                    pending.otpCode.getBytes(StandardCharsets.UTF_8),
                    trimmedOtp.getBytes(StandardCharsets.UTF_8));
            if (!matched) {
                int attempts = pending.failedAttempts + 1;
                if (attempts >= MAX_VERIFY_ATTEMPTS) {
                    failure[0] = new IllegalArgumentException(
                            "Bạn đã nhập sai mã OTP quá " + MAX_VERIFY_ATTEMPTS + " lần. Vui lòng gửi lại mã OTP mới.");
                    return null;
                }
                int remaining = MAX_VERIFY_ATTEMPTS - attempts;
                failure[0] = new IllegalArgumentException("Mã OTP không chính xác. Còn " + remaining + " lần thử.");
                return pending.withFailedAttempts(attempts);
            }
            return null;
        });

        if (failure[0] != null) {
            throw failure[0];
        }
    }

    private void cleanupExpiredTokens(Instant now) {
        if (verifiedTokens.size() > 200) {
            verifiedTokens.entrySet().removeIf(entry -> now.isAfter(entry.getValue().expiresAt));
        }
    }

    private static String otpKey(Purpose purpose, String normalizedEmail) {
        return purpose.name() + "|" + normalizedEmail;
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private record PendingOtp(
            Purpose purpose,
            String normalizedEmail,
            String otpCode,
            Instant createdAt,
            Instant expiresAt,
            int failedAttempts
    ) {
        PendingOtp withFailedAttempts(int nextAttempts) {
            return new PendingOtp(purpose, normalizedEmail, otpCode, createdAt, expiresAt, nextAttempts);
        }
    }

    private record VerifiedEmailToken(
            Purpose purpose,
            String token,
            String normalizedEmail,
            Instant expiresAt
    ) {
    }
}
