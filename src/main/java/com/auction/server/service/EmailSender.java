package com.auction.server.service;

import java.io.IOException;

/**
 * Giao diện gửi email xác minh OTP.
 * Mặc định sử dụng {@link SmtpEmailSender} (SMTP thật qua STARTTLS/SSL),
 * đồng thời cho phép inject bản giả lập trong Unit Test mà không cần gửi mail thật.
 */
@FunctionalInterface
public interface EmailSender {

    void sendOtpEmail(String toEmail, String username, String otpCode) throws IOException;
}
