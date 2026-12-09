package com.auction.client.service;

import com.auction.server.network.AuctionSocketClient;
import com.auction.server.network.protocol.ActionType;
import com.auction.server.network.protocol.SocketRequest;
import com.auction.server.network.protocol.SocketResponse;

import java.io.IOException;

/** Được gọi trên một executor nền; giữ nguyên kết nối sau khi đăng nhập. */
public class AuthenticationClientService implements AutoCloseable {
    private AuctionSocketClient client;
    private String host;
    private int port;

    private void ensureConnected(String host, int port) throws IOException {
        if (client == null || !client.isConnected() || !host.equals(this.host) || port != this.port) {
            close();
            client = new AuctionSocketClient(host, port);
            this.host = host;
            this.port = port;
            client.connect();
        }
    }

    public SocketResponse login(String host, int port, String username, String password) throws IOException {
        ensureConnected(host, port);
        SocketRequest request = SocketRequest.of(ActionType.LOGIN)
                .putPayload("username", username)
                .putPayload("password", password);
        SocketResponse response = client.sendRequest(request);
        if (!response.isSuccess()) {
            throw new IOException(response.getMessage());
        }
        return response;
    }

    /** Bước 1 đăng ký: gửi Tên đăng nhập + Email -> server kiểm tra tên hợp lệ và gửi mã OTP 6 chữ số đến email đó. */
    public SocketResponse requestRegisterOtp(String host, int port, String username, String email) throws IOException {
        ensureConnected(host, port);
        SocketRequest request = SocketRequest.of(ActionType.REQUEST_REGISTER_OTP)
                .putPayload("email", email);
        if (username != null && !username.isBlank()) {
            request.putPayload("username", username.trim());
        }
        SocketResponse response = client.sendRequest(request);
        if (!response.isSuccess()) {
            throw new IOException(response.getMessage());
        }
        return response;
    }

    /** Overload tương thích khi chỉ truyền email ở bước 1. */
    public SocketResponse requestRegisterOtp(String host, int port, String email) throws IOException {
        return requestRegisterOtp(host, port, null, email);
    }

    /** Bước 2 đăng ký: xác minh mã OTP 6 chữ số với server và nhận verificationToken để sang bước đặt mật khẩu. */
    public SocketResponse verifyRegisterOtp(String host, int port, String email, String otpCode) throws IOException {
        ensureConnected(host, port);
        SocketRequest request = SocketRequest.of(ActionType.VERIFY_REGISTER_OTP)
                .putPayload("email", email)
                .putPayload("otpCode", otpCode);
        SocketResponse response = client.sendRequest(request);
        if (!response.isSuccess()) {
            throw new IOException(response.getMessage());
        }
        return response;
    }

    /** Bước 3 đăng ký: sau khi OTP đã xác minh thành công, thiết lập tên đăng nhập & mật khẩu để tạo tài khoản. */
    public SocketResponse completeRegistration(String host, int port, String username,
                                               String password, String email, String verificationToken) throws IOException {
        ensureConnected(host, port);
        SocketRequest request = SocketRequest.of(ActionType.REGISTER)
                .putPayload("username", username)
                .putPayload("password", password)
                .putPayload("email", email)
                .putPayload("verificationToken", verificationToken);
        SocketResponse response = client.sendRequest(request);
        if (!response.isSuccess()) {
            throw new IOException(response.getMessage());
        }
        return response;
    }

    /** Quên mật khẩu - Bước 1: gửi mã OTP khôi phục tới email đã đăng ký. */
    public SocketResponse requestPasswordResetOtp(String host, int port, String email) throws IOException {
        ensureConnected(host, port);
        SocketRequest request = SocketRequest.of(ActionType.REQUEST_PASSWORD_RESET_OTP)
                .putPayload("email", email);
        SocketResponse response = client.sendRequest(request);
        if (!response.isSuccess()) {
            throw new IOException(response.getMessage());
        }
        return response;
    }

    /** Quên mật khẩu - Bước 2: xác minh mã OTP khôi phục và nhận resetToken. */
    public SocketResponse verifyPasswordResetOtp(String host, int port, String email, String otpCode) throws IOException {
        ensureConnected(host, port);
        SocketRequest request = SocketRequest.of(ActionType.VERIFY_PASSWORD_RESET_OTP)
                .putPayload("email", email)
                .putPayload("otpCode", otpCode);
        SocketResponse response = client.sendRequest(request);
        if (!response.isSuccess()) {
            throw new IOException(response.getMessage());
        }
        return response;
    }

    /** Quên mật khẩu - Bước 3: đặt mật khẩu mới sau khi đã xác minh OTP. */
    public SocketResponse resetPassword(String host, int port, String email,
                                        String resetToken, String newPassword) throws IOException {
        ensureConnected(host, port);
        SocketRequest request = SocketRequest.of(ActionType.RESET_PASSWORD)
                .putPayload("email", email)
                .putPayload("resetToken", resetToken)
                .putPayload("newPassword", newPassword);
        SocketResponse response = client.sendRequest(request);
        if (!response.isSuccess()) {
            throw new IOException(response.getMessage());
        }
        return response;
    }

    public AuctionSocketClient getClient() {
        return client;
    }

    @Override
    public void close() {
        if (client != null) {
            client.close();
            client = null;
        }
    }
}
