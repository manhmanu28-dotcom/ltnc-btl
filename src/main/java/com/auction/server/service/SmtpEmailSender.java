package com.auction.server.service;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

/**
 * SmtpEmailSender: Gửi email OTP thật qua giao thức SMTP (STARTTLS cổng 587 hoặc SSL cổng 465)
 * sử dụng thuần JDK 17 (không cần thêm thư viện bên ngoài).
 *
 * Thứ tự ưu tiên đọc cấu hình:
 * 1. JVM System Properties: -Dauction.smtp.host / port / user / password / from / ssl
 * 2. Biến môi trường: AUCTION_SMTP_HOST / PORT / USER / PASSWORD / FROM / SSL
 * 3. File cục bộ: ./mail.properties, ./ltnc-btl/mail.properties, ~/.bidion/mail.properties
 */
public class SmtpEmailSender implements EmailSender {

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 15_000;
    private static final String DEFAULT_CONFIG_FILE = "mail.properties";
    private static final String APP_DATA_DIR_NAME = ".bidion";

    public record SmtpConfig(
            String host,
            int port,
            String username,
            String password,
            String fromAddress,
            boolean implicitSsl
    ) {
    }

    @Override
    public void sendOtpEmail(String toEmail, String username, String otpCode) throws IOException {
        sendTemplatedEmail(
                toEmail,
                "BIDION - Mã xác minh OTP đăng ký tài khoản",
                buildEmailBody(username, otpCode));
    }

    public void sendPasswordResetOtpEmail(String toEmail, String username, String otpCode) throws IOException {
        sendTemplatedEmail(
                toEmail,
                "BIDION - Mã xác minh OTP đặt lại mật khẩu",
                buildPasswordResetBody(username, otpCode));
    }

    private void sendTemplatedEmail(String toEmail, String subject, String body) throws IOException {
        SmtpConfig config = resolveConfig();
        if (config == null) {
            throw new IOException(
                    "Máy chủ chưa cấu hình SMTP gửi email OTP. "
                            + "Vui lòng tạo file mail.properties (theo mẫu mail.properties.example) "
                            + "hoặc thiết lập biến môi trường AUCTION_SMTP_HOST, AUCTION_SMTP_USER, AUCTION_SMTP_PASSWORD.");
        }

        String recipient = sanitizeHeader(toEmail);
        String sender = sanitizeHeader(config.fromAddress());

        if (config.implicitSsl()) {
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            try (SSLSocket sslSocket = (SSLSocket) factory.createSocket()) {
                sslSocket.connect(new InetSocketAddress(config.host(), config.port()), CONNECT_TIMEOUT_MS);
                sslSocket.setSoTimeout(READ_TIMEOUT_MS);
                sslSocket.startHandshake();
                performSmtpDialog(sslSocket, config, sender, recipient, subject, body, false);
            }
        } else {
            try (Socket rawSocket = new Socket()) {
                rawSocket.connect(new InetSocketAddress(config.host(), config.port()), CONNECT_TIMEOUT_MS);
                rawSocket.setSoTimeout(READ_TIMEOUT_MS);
                performSmtpDialog(rawSocket, config, sender, recipient, subject, body, true);
            }
        }
    }

    private void performSmtpDialog(Socket initialSocket,
                                   SmtpConfig config,
                                   String sender,
                                   String recipient,
                                   String subject,
                                   String body,
                                   boolean useStartTls) throws IOException {
        Socket activeSocket = initialSocket;
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(activeSocket.getInputStream(), StandardCharsets.UTF_8));
        BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(activeSocket.getOutputStream(), StandardCharsets.UTF_8));

        expectCode(readReply(reader), 220, "Kết nối máy chủ SMTP thất bại");

        sendLine(writer, "EHLO bidion.local");
        expectCode(readReply(reader), 250, "Lệnh EHLO thất bại");

        if (useStartTls) {
            sendLine(writer, "STARTTLS");
            expectCode(readReply(reader), 220, "Máy chủ SMTP không hỗ trợ STARTTLS");

            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket tlsSocket = (SSLSocket) factory.createSocket(
                    initialSocket, config.host(), config.port(), true);
            tlsSocket.setSoTimeout(READ_TIMEOUT_MS);
            tlsSocket.startHandshake();
            activeSocket = tlsSocket;
            reader = new BufferedReader(
                    new InputStreamReader(activeSocket.getInputStream(), StandardCharsets.UTF_8));
            writer = new BufferedWriter(
                    new OutputStreamWriter(activeSocket.getOutputStream(), StandardCharsets.UTF_8));

            sendLine(writer, "EHLO bidion.local");
            expectCode(readReply(reader), 250, "Lệnh EHLO sau STARTTLS thất bại");
        }

        if (config.username() != null && !config.username().isBlank()) {
            sendLine(writer, "AUTH LOGIN");
            expectCode(readReply(reader), 334, "Máy chủ SMTP từ chối AUTH LOGIN");

            sendLine(writer, Base64.getEncoder().encodeToString(config.username().getBytes(StandardCharsets.UTF_8)));
            expectCode(readReply(reader), 334, "Tài khoản SMTP không được chấp nhận");

            sendLine(writer, Base64.getEncoder().encodeToString(config.password().getBytes(StandardCharsets.UTF_8)));
            expectCode(readReply(reader), 235, "Xác thực SMTP thất bại (kiểm tra lại Email / App Password)");
        }

        sendLine(writer, "MAIL FROM:<" + sender + ">");
        expectCode(readReply(reader), 250, "Địa chỉ email gửi (MAIL FROM) bị từ chối");

        sendLine(writer, "RCPT TO:<" + recipient + ">");
        expectCode(readReply(reader), 250, "Địa chỉ email nhận không hợp lệ hoặc bị từ chối");

        sendLine(writer, "DATA");
        expectCode(readReply(reader), 354, "Máy chủ SMTP không sẵn sàng nhận nội dung email");

        String mimePayload = buildMimeMessage(sender, recipient, subject, body);
        writer.write(mimePayload);
        writer.write("\r\n.\r\n");
        writer.flush();
        expectCode(readReply(reader), 250, "Gửi nội dung email OTP thất bại");

        try {
            sendLine(writer, "QUIT");
            readReply(reader);
        } catch (IOException ignored) {
        }
    }

    private static String buildEmailBody(String username, String otpCode) {
        return "Xin chào " + username + ",\r\n\r\n"
                + "Bạn vừa yêu cầu đăng ký tài khoản trên Sàn Đấu Giá Trực Tuyến BIDION.\r\n"
                + "Mã xác minh OTP của bạn là:\r\n\r\n"
                + "        " + otpCode + "\r\n\r\n"
                + "Mã có hiệu lực trong vòng 5 phút và chỉ sử dụng được một lần.\r\n"
                + "Vui lòng không chia sẻ mã này cho bất kỳ ai.\r\n\r\n"
                + "Trân trọng,\r\n"
                + "Đội ngũ BIDION";
    }

    private static String buildPasswordResetBody(String username, String otpCode) {
        return "Xin chào " + username + ",\r\n\r\n"
                + "Bạn vừa yêu cầu khôi phục mật khẩu cho tài khoản BIDION.\r\n"
                + "Mã xác minh OTP đặt lại mật khẩu của bạn là:\r\n\r\n"
                + "        " + otpCode + "\r\n\r\n"
                + "Mã có hiệu lực trong vòng 5 phút và chỉ sử dụng được một lần.\r\n"
                + "Nếu bạn không thực hiện yêu cầu này, hãy bỏ qua email này.\r\n\r\n"
                + "Trân trọng,\r\n"
                + "Đội ngũ BIDION";
    }

    private static String buildMimeMessage(String sender, String recipient, String subject, String body) {
        String encodedSubject = "=?UTF-8?B?"
                + Base64.getEncoder().encodeToString(subject.getBytes(StandardCharsets.UTF_8))
                + "?=";
        String encodedBody = Base64.getMimeEncoder(76, new byte[]{'\r', '\n'})
                .encodeToString(body.getBytes(StandardCharsets.UTF_8));
        String dateHeader = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now());
        String messageId = "<" + UUID.randomUUID() + "@bidion.local>";

        return "From: BIDION Auction <" + sender + ">\r\n"
                + "To: <" + recipient + ">\r\n"
                + "Subject: " + encodedSubject + "\r\n"
                + "Date: " + dateHeader + "\r\n"
                + "Message-ID: " + messageId + "\r\n"
                + "MIME-Version: 1.0\r\n"
                + "Content-Type: text/plain; charset=UTF-8\r\n"
                + "Content-Transfer-Encoding: base64\r\n"
                + "\r\n"
                + encodedBody;
    }

    private static void sendLine(BufferedWriter writer, String line) throws IOException {
        writer.write(line);
        writer.write("\r\n");
        writer.flush();
    }

    private static String readReply(BufferedReader reader) throws IOException {
        StringBuilder reply = new StringBuilder();
        while (true) {
            String line = reader.readLine();
            if (line == null) {
                throw new IOException("Kết nối SMTP bị đóng đột ngột.");
            }
            if (reply.length() > 0) {
                reply.append('\n');
            }
            reply.append(line);
            if (line.length() < 4 || line.charAt(3) != '-') {
                break;
            }
        }
        return reply.toString();
    }

    private static void expectCode(String reply, int expectedCode, String context) throws IOException {
        if (reply == null || reply.length() < 3) {
            throw new IOException(context + ": phản hồi SMTP rỗng.");
        }
        int actual;
        try {
            actual = Integer.parseInt(reply.substring(0, 3));
        } catch (NumberFormatException e) {
            throw new IOException(context + ": " + reply);
        }
        // Chấp nhận 250 hoặc 251 cho RCPT TO
        if (actual != expectedCode && !(expectedCode == 250 && actual == 251)) {
            throw new IOException(context + " (SMTP " + actual + "): " + reply);
        }
    }

    private static String sanitizeHeader(String value) {
        return value == null ? "" : value.replace("\r", "").replace("\n", "").trim();
    }

    public static SmtpConfig resolveConfig() {
        String host = firstNonBlank(
                System.getProperty("auction.smtp.host"),
                System.getenv("AUCTION_SMTP_HOST"));
        String portRaw = firstNonBlank(
                System.getProperty("auction.smtp.port"),
                System.getenv("AUCTION_SMTP_PORT"));
        String user = firstNonBlank(
                System.getProperty("auction.smtp.user"),
                System.getenv("AUCTION_SMTP_USER"));
        String password = firstNonBlank(
                System.getProperty("auction.smtp.password"),
                System.getenv("AUCTION_SMTP_PASSWORD"));
        String from = firstNonBlank(
                System.getProperty("auction.smtp.from"),
                System.getenv("AUCTION_SMTP_FROM"));
        String sslRaw = firstNonBlank(
                System.getProperty("auction.smtp.ssl"),
                System.getenv("AUCTION_SMTP_SSL"));

        if (host == null) {
            Properties fileProps = readConfigFiles();
            if (fileProps != null) {
                host = firstNonBlank(fileProps.getProperty("smtp.host"), fileProps.getProperty("mail.smtp.host"));
                portRaw = firstNonBlank(fileProps.getProperty("smtp.port"), fileProps.getProperty("mail.smtp.port"));
                user = firstNonBlank(fileProps.getProperty("smtp.user"), fileProps.getProperty("smtp.username"),
                        fileProps.getProperty("mail.smtp.user"));
                password = firstNonBlank(fileProps.getProperty("smtp.password"), fileProps.getProperty("mail.smtp.password"));
                from = firstNonBlank(fileProps.getProperty("smtp.from"), fileProps.getProperty("mail.smtp.from"));
                sslRaw = firstNonBlank(fileProps.getProperty("smtp.ssl"), fileProps.getProperty("mail.smtp.ssl"));
            }
        }

        if (host == null || user == null || password == null
                || "DAN_APP_PASSWORD_16_KY_TU_VAO_DAY".equals(password)
                || "your-16-char-app-password".equals(password)) {
            return null;
        }
        if ("smtp.gmail.com".equalsIgnoreCase(host)) {
            password = password.replace(" ", "");
        }
        int port = 587;
        if (portRaw != null) {
            try {
                port = Integer.parseInt(portRaw);
            } catch (NumberFormatException ignored) {
                port = 587;
            }
        }
        boolean implicitSsl = "true".equalsIgnoreCase(sslRaw) || port == 465;
        String resolvedFrom = from != null ? from : user;
        return new SmtpConfig(host, port, user, password, resolvedFrom, implicitSsl);
    }

    private static Properties readConfigFiles() {
        Path homeConfig = Paths.get(System.getProperty("user.home", "."))
                .toAbsolutePath().normalize()
                .resolve(APP_DATA_DIR_NAME)
                .resolve(DEFAULT_CONFIG_FILE);
        List<Path> candidates = List.of(
                Paths.get(DEFAULT_CONFIG_FILE),
                Paths.get("ltnc-btl", DEFAULT_CONFIG_FILE),
                homeConfig
        );
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                Properties props = new Properties();
                try (InputStream in = Files.newInputStream(candidate)) {
                    props.load(in);
                    return props;
                } catch (IOException ignored) {
                }
            }
        }
        return null;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        }
        return null;
    }
}
