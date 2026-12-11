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
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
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
    public static final long DEFAULT_REQUEST_TIMEOUT_MS = 15_000L;
    public static final long EXTENDED_REQUEST_TIMEOUT_MS = 25_000L;
    public static final long DEFAULT_HEARTBEAT_INTERVAL_MS = 25_000L;
    public static final long DEFAULT_HEARTBEAT_TIMEOUT_MS = 5_000L;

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
    private ScheduledExecutorService heartbeatExecutor;
    private volatile long lastActivityAtMillis;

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
        this.lastActivityAtMillis = System.currentTimeMillis();
        this.connected.set(true);

        this.listenerThread = new Thread(this::listenLoop, "Auction-Client-Listener");
        this.listenerThread.setDaemon(true);
        this.listenerThread.start();

        startHeartbeat(DEFAULT_HEARTBEAT_INTERVAL_MS, DEFAULT_HEARTBEAT_TIMEOUT_MS);
    }

    /**
     * Khởi chạy (hoặc cấu hình lại) luồng Heartbeat gửi {@code PING} định kỳ khi kết nối rảnh
     * nhằm giữ kết nối TCP xuyên qua Railway Proxy/NAT và phát hiện sớm kết nối chết (half-open).
     */
    public synchronized void startHeartbeat(long intervalMillis, long pingTimeoutMillis) {
        stopHeartbeat();
        if (!this.connected.get() || intervalMillis <= 0L) {
            return;
        }
        long safeInterval = Math.max(100L, intervalMillis);
        long safeTimeout = Math.max(200L, pingTimeoutMillis);
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "Auction-Client-Heartbeat");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleAtFixedRate(() -> runHeartbeatTick(safeInterval, safeTimeout),
                safeInterval, safeInterval, TimeUnit.MILLISECONDS);
        this.heartbeatExecutor = scheduler;
    }

    private void runHeartbeatTick(long intervalMillis, long pingTimeoutMillis) {
        if (!this.connected.get()) {
            return;
        }
        if (!this.pendingRequests.isEmpty()) {
            return;
        }
        long idleMillis = System.currentTimeMillis() - this.lastActivityAtMillis;
        if (idleMillis < intervalMillis) {
            return;
        }
        try {
            SocketResponse pong = sendRequest(SocketRequest.of(ActionType.PING), pingTimeoutMillis);
            if (!pong.isSuccess()) {
                close();
            }
        } catch (RuntimeException ignored) {
            close();
        }
    }

    private void stopHeartbeat() {
        ScheduledExecutorService scheduler = this.heartbeatExecutor;
        this.heartbeatExecutor = null;
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    private void listenLoop() {
        try {
            String line;
            while (this.connected.get() && (line = this.reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                this.lastActivityAtMillis = System.currentTimeMillis();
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

        boolean writeFailed;
        synchronized (this) {
            if (!this.connected.get() || this.writer == null) {
                this.pendingRequests.remove(request.getRequestId());
                return SocketResponse.error(request, "Kết nối tới Server đã bị ngắt. Vui lòng thử lại hoặc đăng nhập lại.");
            }
            this.writer.println(request.toJson());
            writeFailed = this.writer.checkError();
        }
        if (writeFailed) {
            this.pendingRequests.remove(request.getRequestId());
            close();
            return SocketResponse.error(request, "Kết nối tới Server đã bị ngắt. Vui lòng thử lại hoặc đăng nhập lại.");
        }

        long effectiveTimeout = Math.max(500L, timeoutMillis);
        try {
            SocketResponse response = future.get(effectiveTimeout, TimeUnit.MILLISECONDS);
            this.lastActivityAtMillis = System.currentTimeMillis();
            return response;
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
        return sendRequest(request, DEFAULT_REQUEST_TIMEOUT_MS);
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
        stopHeartbeat();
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

