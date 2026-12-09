package com.auction.server.network;

import com.auction.server.network.protocol.ActionType;
import com.auction.server.network.protocol.SocketRequest;
import com.auction.server.network.protocol.SocketResponse;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Socket;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * AuctionSocketClient: Bộ kết nối Socket đa luồng phía Client (hỗ trợ trực tiếp cho Thành viên 3 & 4 làm JavaFX GUI).
 *
 * Đặc điểm kỹ thuật:
 * - Duy trì 1 luồng đọc nền (Listener Thread) liên tục nhận các dòng JSON từ Server.
 * - Tự động phân loại bản tin:
 *   1. Nếu gói tin có 'requestId' khớp với yêu cầu vừa gửi -> Hoàn tất CompletableFuture của lệnh đó (Request-Response đồng bộ/bất đồng bộ).
 *   2. Nếu gói tin là bản tin Realtime Push từ Server (BID_UPDATE, STATUS_UPDATE, NOTIFY_UPDATE) -> Kích hoạt ngay lập tức danh sách callback Consumer<SocketResponse> để GUI cập nhật qua Platform.runLater().
 */
public class AuctionSocketClient implements Closeable {

    public static final int DEFAULT_CONNECT_TIMEOUT_MS = 8000;

    public record ServerProbeResult(
            ServerEndpoint endpoint,
            long latencyMillis,
            int auctionCount,
            int connectedClients) {
    }

    private record PendingRequest(ActionType action, CompletableFuture<SocketResponse> future) {
    }

    private final String host;
    private final int port;
    private final int connectTimeoutMillis;
    private final Map<String, PendingRequest> pendingRequests;
    private final List<Consumer<SocketResponse>> realtimeListeners;
    private final AtomicBoolean connected;

    private Socket socket;
    private BufferedReader reader;
    private PrintWriter writer;
    private Thread listenerThread;

    public AuctionSocketClient(String host, int port) {
        this(host, port, DEFAULT_CONNECT_TIMEOUT_MS);
    }

    public AuctionSocketClient(String host, int port, int connectTimeoutMillis) {
        this.host = (host != null && !host.trim().isEmpty()) ? host.trim() : "127.0.0.1";
        this.port = port;
        this.connectTimeoutMillis = Math.max(500, connectTimeoutMillis);
        this.pendingRequests = new ConcurrentHashMap<>();
        this.realtimeListeners = new CopyOnWriteArrayList<>();
        this.connected = new AtomicBoolean(false);
    }

    /**
     * Kiểm tra kết nối tới một máy chủ bất kỳ (LAN hoặc Internet) bằng lệnh PING.
     */
    public static ServerProbeResult probe(ServerEndpoint endpoint, int timeoutMillis) throws IOException {
        if (endpoint == null) {
            throw new IllegalArgumentException("Địa chỉ server không được null!");
        }
        int safeTimeout = Math.max(500, timeoutMillis);
        long startedAt = System.nanoTime();
        try (AuctionSocketClient client = new AuctionSocketClient(endpoint.host(), endpoint.port(), safeTimeout)) {
            client.connect();
            SocketResponse response = client.sendRequest(SocketRequest.of(ActionType.PING), safeTimeout);
            if (!response.isSuccess()) {
                throw new IOException(response.getMessage());
            }
            long latencyMs = Math.max(1L, (System.nanoTime() - startedAt) / 1_000_000L);
            int auctionCount = extractInt(response.getData().get("auctionCount"));
            int connectedClients = extractInt(response.getData().get("connectedClients"));
            return new ServerProbeResult(endpoint, latencyMs, auctionCount, connectedClients);
        }
    }

    /**
     * Tự động thử kết nối lần lượt các địa chỉ khả dụng của một Server (LAN ưu tiên -> dự phòng Internet hoặc ngược lại)
     * để người dùng cùng Wi-Fi hay khác Wi-Fi đều vào được mượt mà.
     */
    public static ServerProbeResult probeBestEndpoint(ServerDirectoryEntry entry, int timeoutMillis) throws IOException {
        if (entry == null) {
            throw new IllegalArgumentException("Chưa chọn máy chủ!");
        }
        List<ServerEndpoint> candidates = entry.candidateEndpoints();
        if (candidates.isEmpty()) {
            throw new IOException("Máy chủ không có địa chỉ kết nối hợp lệ.");
        }
        IOException lastError = null;
        for (ServerEndpoint candidate : candidates) {
            try {
                return probe(candidate, timeoutMillis);
            } catch (IOException error) {
                lastError = error;
            }
        }
        throw lastError != null ? lastError
                : new IOException("Không thể kết nối tới máy chủ " + entry.serverName());
    }

    private static int extractInt(Object value) {
        if (value instanceof Number number) {
            return Math.max(0, number.intValue());
        }
        return 0;
    }

    /**
     * Mở kết nối TCP tới AuctionServer và khởi chạy luồng lắng nghe Realtime.
     */
    public synchronized void connect() throws IOException {
        if (this.connected.get()) {
            return;
        }
        Socket newSocket = new Socket();
        try {
            newSocket.connect(new InetSocketAddress(this.host, this.port), this.connectTimeoutMillis);
        } catch (IOException | RuntimeException error) {
            newSocket.close();
            throw error;
        }
        this.socket = newSocket;
        this.socket.setTcpNoDelay(true);
        this.socket.setKeepAlive(true);
        this.reader = new BufferedReader(
                new InputStreamReader(this.socket.getInputStream(), StandardCharsets.UTF_8));
        this.writer = new PrintWriter(
                new OutputStreamWriter(this.socket.getOutputStream(), StandardCharsets.UTF_8), true);
        this.connected.set(true);

        this.listenerThread = new Thread(this::listenLoop, "Auction-Client-Listener");
        this.listenerThread.setDaemon(true);
        this.listenerThread.start();
    }

    private void listenLoop() {
        try {
            String line;
            while (this.connected.get() && (line = this.reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                SocketResponse response = SocketResponse.fromJson(trimmed);
                String reqId = response.getRequestId();

                // Nếu là phản hồi trực tiếp cho một Request đang chờ
                if (reqId != null && this.pendingRequests.containsKey(reqId)) {
                    PendingRequest pending = this.pendingRequests.remove(reqId);
                    if (pending != null) {
                        pending.future().complete(response);
                    }
                    continue;
                }

                // Tương thích ngược với Server phiên bản cũ: khi Server không hỗ trợ Action mới,
                // Server trả về ERROR với requestId = null. Tự động khớp về request đang chờ
                // (theo tên action trong thông báo lỗi hoặc nếu chỉ có 1 request đang chờ) để báo lỗi ngay.
                if (reqId == null && !response.isSuccess() && response.getAction() == ActionType.ERROR
                        && !this.pendingRequests.isEmpty()) {
                    String matchedKey = matchUncorrelatedErrorRequestId(response.getMessage());
                    if (matchedKey != null) {
                        PendingRequest pending = this.pendingRequests.remove(matchedKey);
                        if (pending != null) {
                            String serverMsg = response.getMessage();
                            String friendlyMsg = (serverMsg != null && !serverMsg.isBlank())
                                    ? serverMsg + " (Server đang chạy phiên bản cũ hơn Client — hãy cập nhật/deploy lại Server)"
                                    : "Server đang chạy phiên bản cũ hơn Client và không hỗ trợ thao tác này.";
                            SocketResponse mapped = new SocketResponse(
                                    matchedKey,
                                    ActionType.ERROR,
                                    false,
                                    friendlyMsg,
                                    response.getAuctionId(),
                                    response.getData());
                            pending.future().complete(mapped);
                            continue;
                        }
                    }
                }

                // Nếu là gói tin Realtime Broadcast từ Server đẩy về (BID_UPDATE, STATUS_UPDATE, NOTIFY_UPDATE)
                notifyRealtimeListeners(response);
            }
        } catch (Exception ignored) {
            // Đóng kết nối
        } finally {
            close();
        }
    }

    private String matchUncorrelatedErrorRequestId(String errorMessage) {
        if (errorMessage != null && !errorMessage.isBlank()) {
            for (Map.Entry<String, PendingRequest> entry : this.pendingRequests.entrySet()) {
                ActionType action = entry.getValue().action();
                if (action != null && errorMessage.contains(action.name())) {
                    return entry.getKey();
                }
            }
        }
        if (this.pendingRequests.size() == 1) {
            return this.pendingRequests.keySet().iterator().next();
        }
        return null;
    }

    /**
     * Gửi yêu cầu lên Server và nhận kết quả phản hồi đồng bộ (có timeout an toàn).
     */
    public SocketResponse sendRequest(SocketRequest request, long timeoutMillis) {
        if (!this.connected.get()) {
            throw new IllegalStateException("Client chưa kết nối tới AuctionServer!");
        }
        CompletableFuture<SocketResponse> future = new CompletableFuture<>();
        this.pendingRequests.put(request.getRequestId(), new PendingRequest(request.getAction(), future));

        synchronized (this) {
            this.writer.println(request.toJson());
        }

        long effectiveTimeout = Math.max(500L, timeoutMillis);
        try {
            return future.get(effectiveTimeout, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            this.pendingRequests.remove(request.getRequestId());
            long seconds = Math.max(1L, Math.round(effectiveTimeout / 1000.0));
            return SocketResponse.error(request,
                    "Quá thời gian chờ phản hồi từ Server (" + seconds + " giây). Vui lòng kiểm tra kết nối mạng hoặc phiên bản Server.");
        } catch (CancellationException e) {
            this.pendingRequests.remove(request.getRequestId());
            return SocketResponse.error(request, "Kết nối tới Server đã bị ngắt trước khi nhận phản hồi.");
        } catch (InterruptedException e) {
            this.pendingRequests.remove(request.getRequestId());
            Thread.currentThread().interrupt();
            return SocketResponse.error(request, "Yêu cầu tới Server đã bị gián đoạn.");
        } catch (ExecutionException e) {
            this.pendingRequests.remove(request.getRequestId());
            Throwable cause = e.getCause();
            String detail = (cause != null && cause.getMessage() != null && !cause.getMessage().isBlank())
                    ? cause.getMessage()
                    : e.getClass().getSimpleName();
            return SocketResponse.error(request, "Lỗi nhận phản hồi từ Server: " + detail);
        }
    }

    public SocketResponse sendRequest(SocketRequest request) {
        return sendRequest(request, 10_000L);
    }

    /**
     * Đăng ký listener nhận thông báo Realtime (BID_UPDATE, STATUS_UPDATE) từ Server.
     * Trên JavaFX, Thành viên 3 chỉ cần gọi:
     * client.addRealtimeListener(resp -> Platform.runLater(() -> updateUI(resp)));
     */
    public void addRealtimeListener(Consumer<SocketResponse> listener) {
        if (listener != null) {
            this.realtimeListeners.add(listener);
        }
    }

    public void removeRealtimeListener(Consumer<SocketResponse> listener) {
        this.realtimeListeners.remove(listener);
    }

    private void notifyRealtimeListeners(SocketResponse response) {
        for (Consumer<SocketResponse> listener : this.realtimeListeners) {
            try {
                listener.accept(response);
            } catch (Exception ignored) {
            }
        }
    }

    public String getHost() {
        return this.host;
    }

    public int getPort() {
        return this.port;
    }

    public boolean isConnected() {
        return this.connected.get();
    }

    @Override
    public synchronized void close() {
        if (this.connected.compareAndSet(true, false)) {
            for (PendingRequest pending : this.pendingRequests.values()) {
                pending.future().cancel(true);
            }
            this.pendingRequests.clear();
            if (this.socket != null && !this.socket.isClosed()) {
                try {
                    this.socket.close();
                } catch (IOException ignored) {
                }
            }
        }
    }
}

