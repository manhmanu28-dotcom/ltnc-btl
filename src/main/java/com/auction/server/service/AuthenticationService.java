package com.auction.server.service;

import com.auction.server.dao.UserDAO;
import com.auction.server.database.DBConnection;
import com.auction.server.model.entity.Admin;
import com.auction.server.model.entity.Bidder;
import com.auction.server.model.entity.User;
import com.auction.server.util.PasswordUtil;

import java.util.UUID;

/** Xác thực tài khoản được lưu trong CSDL, chỉ được gọi tại server. */
public class AuthenticationService {

    public static final String DEFAULT_ADMIN_ID = "ADMIN-BIDION";
    public static final String DEFAULT_ADMIN_USERNAME = "BIDION";
    public static final String DEFAULT_ADMIN_PASSWORD = "123";
    public static final String DEFAULT_ADMIN_EMAIL = "admin@bidion.vn";

    /**
     * Đảm bảo tài khoản quản trị mặc định (BIDION / 123) luôn tồn tại trong CSDL khi khởi chạy Server.
     */
    public static void ensureDefaultAdminAccount() {
        DBConnection db = DBConnection.getInstance();
        synchronized (db) {
            UserDAO users = new UserDAO(db);
            if (users.findByUsername(DEFAULT_ADMIN_USERNAME).isEmpty()) {
                Admin admin = new Admin(
                        DEFAULT_ADMIN_ID,
                        DEFAULT_ADMIN_USERNAME,
                        PasswordUtil.hashPassword(DEFAULT_ADMIN_PASSWORD),
                        DEFAULT_ADMIN_EMAIL);
                admin.setDisplayName("BIDION Admin");
                admin.setBio("Quản trị viên hệ thống sàn đấu giá BIDION");
                users.create(admin);
            }
        }
    }

    /**
     * Bước 1 đăng ký (chỉ cần nhập Email): kiểm tra định dạng email và gửi mã OTP 6 chữ số đến đúng email đó.
     * Hỗ trợ nhiều người dùng đăng ký đồng thời với các email khác nhau.
     */
    public void requestRegistrationOtp(String email) {
        String trimmedEmail = validateEmail(email);
        EmailOtpService.getInstance().requestRegistrationOtp(trimmedEmail);
    }

    /**
     * Overload tương thích nếu client gửi kèm username/password ở bước 1.
     */
    public void requestRegistrationOtp(String username, String password, String email) {
        String trimmedEmail = validateEmail(email);
        if (username != null && !username.isBlank()) {
            String validUser = validateUsername(username);
            if (DEFAULT_ADMIN_USERNAME.equalsIgnoreCase(validUser)) {
                throw new IllegalArgumentException("Tên đăng nhập này được dành riêng cho Quản trị viên.");
            }
            DBConnection db = DBConnection.getInstance();
            synchronized (db) {
                if (new UserDAO(db).findByUsername(validUser).isPresent()) {
                    throw new IllegalArgumentException("Tên đăng nhập đã tồn tại. Vui lòng chọn tên khác.");
                }
            }
            if (password != null && !password.isEmpty()) {
                validatePassword(password);
            }
            EmailOtpService.getInstance().requestRegistrationOtp(validUser, trimmedEmail);
        } else {
            EmailOtpService.getInstance().requestRegistrationOtp(trimmedEmail);
        }
    }

    /**
     * Bước 2 đăng ký: xác minh mã OTP 6 chữ số đã gửi về email.
     * Nếu đúng mã -> trả về verificationToken (chỉ gắn với email đó, dùng 1 lần) để mở Bước 3 thiết lập mật khẩu.
     */
    public String verifyRegistrationOtp(String email, String otpCode) {
        String trimmedEmail = validateEmail(email);
        return EmailOtpService.getInstance().verifyOtpAndIssueToken(trimmedEmail, otpCode);
    }

    /**
     * Bước 3 đăng ký: sau khi xác minh OTP thành công (qua verificationToken hoặc otpCode),
     * người dùng thiết lập tên đăng nhập & mật khẩu để hoàn tất tạo tài khoản.
     */
    public User register(String username, String password, String email,
                         String verificationToken, String otpCode) {
        username = validateUsername(username);
        if (DEFAULT_ADMIN_USERNAME.equalsIgnoreCase(username)) {
            throw new IllegalArgumentException("Tên đăng nhập này được dành riêng cho Quản trị viên.");
        }
        validatePassword(password);
        String trimmedEmail = validateEmail(email);

        boolean usingToken = verificationToken != null && !verificationToken.isBlank();
        if (usingToken) {
            EmailOtpService.getInstance().assertVerificationTokenValid(trimmedEmail, verificationToken);
        } else {
            EmailOtpService.getInstance().verifyAndConsumeOtp(trimmedEmail, otpCode);
        }

        // Tính hash trước khi giữ khóa database để không chặn các truy vấn khác.
        String hash = PasswordUtil.hashPassword(password);
        DBConnection db = DBConnection.getInstance();
        synchronized (db) {
            UserDAO users = new UserDAO(db);
            if (users.findByUsername(username).isPresent()) {
                throw new IllegalArgumentException("Tên đăng nhập đã tồn tại. Vui lòng chọn tên khác.");
            }
            if (usingToken) {
                EmailOtpService.getInstance().consumeVerificationToken(trimmedEmail, verificationToken);
            }
            Bidder user = new Bidder("USER-" + UUID.randomUUID(), username, hash, trimmedEmail, 0);
            if (!users.create(user)) {
                throw new IllegalStateException("Không thể lưu tài khoản. Vui lòng thử lại.");
            }
            return user;
        }
    }

    /** Overload tiện ích khi xác minh trực tiếp bằng otpCode. */
    public User register(String username, String password, String email, String otpCode) {
        return register(username, password, email, null, otpCode);
    }

    public User login(String username, String password) {
        username = validateUsername(username);
        if (password == null || password.isEmpty() || password.length() > 128) {
            throw new IllegalArgumentException("Vui lòng nhập mật khẩu (tối đa 128 ký tự).");
        }
        if (DEFAULT_ADMIN_USERNAME.equals(username) && DEFAULT_ADMIN_PASSWORD.equals(password)) {
            ensureDefaultAdminAccount();
        }
        DBConnection db = DBConnection.getInstance();
        // Không giữ khóa DB trong lúc xác minh PBKDF2 (UserDAO tự đồng bộ các truy vấn SQL ngắn)
        // để nhiều người dùng đăng nhập song song không chặn lẫn nhau.
        return new UserDAO(db).authenticate(username, password)
                .orElseThrow(() -> new IllegalArgumentException("Tên đăng nhập hoặc mật khẩu không đúng."));
    }

    /**
     * Quên mật khẩu - Bước 1: kiểm tra email tồn tại trong hệ thống và gửi mã OTP 6 chữ số đến đúng email đó.
     */
    public void requestPasswordResetOtp(String email) {
        String trimmedEmail = validateEmail(email);
        DBConnection db = DBConnection.getInstance();
        User account;
        synchronized (db) {
            UserDAO users = new UserDAO(db);
            account = users.findByEmail(trimmedEmail)
                    .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy tài khoản nào đăng ký với email này."));
            if (users.isUserLocked(account.getId())) {
                throw new IllegalStateException("Tài khoản đã bị khóa bởi Quản trị viên, không thể đặt lại mật khẩu.");
            }
        }
        EmailOtpService.getInstance().requestPasswordResetOtp(account.getUsername(), trimmedEmail);
    }

    /**
     * Quên mật khẩu - Bước 2: xác minh chính xác mã OTP đã gửi về email và cấp token đổi mật khẩu dùng 1 lần.
     */
    public String verifyPasswordResetOtp(String email, String otpCode) {
        String trimmedEmail = validateEmail(email);
        return EmailOtpService.getInstance()
                .verifyOtpAndIssueToken(EmailOtpService.Purpose.RESET_PASSWORD, trimmedEmail, otpCode);
    }

    /**
     * Quên mật khẩu - Bước 3: xác minh token hợp lệ và cập nhật mật khẩu mới xuống CSDL.
     * Trả về tên đăng nhập của tài khoản vừa khôi phục để điền sẵn trên màn hình đăng nhập.
     */
    public String resetPassword(String email, String resetToken, String newPassword) {
        String trimmedEmail = validateEmail(email);
        validatePassword(newPassword);

        EmailOtpService.getInstance()
                .assertVerificationTokenValid(EmailOtpService.Purpose.RESET_PASSWORD, trimmedEmail, resetToken);

        String newHash = PasswordUtil.hashPassword(newPassword);
        DBConnection db = DBConnection.getInstance();
        synchronized (db) {
            UserDAO users = new UserDAO(db);
            User account = users.findByEmail(trimmedEmail)
                    .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy tài khoản tương ứng với email này."));
            EmailOtpService.getInstance()
                    .consumeVerificationToken(EmailOtpService.Purpose.RESET_PASSWORD, trimmedEmail, resetToken);
            if (!users.updatePasswordHash(account.getId(), newHash)) {
                throw new IllegalStateException("Không thể cập nhật mật khẩu mới. Vui lòng thử lại.");
            }
            return account.getUsername();
        }
    }

    private void validatePassword(String password) {
        if (password == null || password.length() < 8 || password.length() > 128) {
            throw new IllegalArgumentException("Mật khẩu phải dài từ 8 đến 128 ký tự.");
        }
    }

    private String validateEmail(String email) {
        if (email == null || email.length() > 254
                || !email.trim().matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
            throw new IllegalArgumentException("Email không hợp lệ.");
        }
        return email.trim();
    }

    private String validateUsername(String username) {
        if (username == null || !username.trim().matches("[a-zA-Z0-9_]{3,32}")) {
            throw new IllegalArgumentException("Tên đăng nhập gồm 3–32 chữ cái không dấu, số hoặc dấu gạch dưới.");
        }
        return username.trim();
    }
}
