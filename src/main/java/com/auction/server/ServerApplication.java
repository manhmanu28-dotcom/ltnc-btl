package com.auction.server;

import com.auction.server.database.DBConnection;
import com.auction.server.network.AuctionServer;
import com.auction.server.network.protocol.ActionType;
import com.auction.server.service.AuctionManager;
import com.auction.server.service.AuctionPersistenceService;
import com.auction.server.service.AuthenticationService;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;

/**
 * Chạy máy chủ đấu giá công khai tập trung (deploy 24/7 trên Cloud Docker/Railway/VPS).
 *
 * Tham số hỗ trợ:
 * - [port] hoặc --port <port> : Cổng TCP lắng nghe (ưu tiên CLI -> AUCTION_PORT -> PORT -> 8888)
 * - --name <ten-server>       : Tên hiển thị của máy chủ
 * - --bind <ip>               : Địa chỉ bind (mặc định 0.0.0.0 - nhận mọi kết nối mạng)
 */
public class ServerApplication {

    public static void main(String[] args) throws Exception {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));
        ServerConfig config = ServerConfig.parse(args);
        DBConnection db = DBConnection.getInstance();
        AuthenticationService.ensureDefaultAdminAccount();
        System.out.println("Tài khoản & dữ liệu được lưu bền vững tại: " + db.getDatabaseDisplayPath());

        String serverName = (config.serverName() == null || config.serverName().isBlank())
                ? "BIDION Cloud Server"
                : config.serverName().trim();

        try (AuctionServer server = new AuctionServer(config.bindAddress(), config.port())) {
            int restoredAuctions = AuctionPersistenceService.getInstance()
                    .initializeAndLoad(AuctionManager.getInstance(), server.getActiveBidders());
            if (restoredAuctions > 0) {
                System.out.println("Đã khôi phục " + restoredAuctions + " phiên đấu giá từ cơ sở dữ liệu.");
            }
            CountDownLatch keepAlive = new CountDownLatch(1);
            server.start();
            int actualPort = server.getLocalPort();

            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                server.close();
                keepAlive.countDown();
            }, "Auction-Server-Shutdown"));

            System.out.println("=========================================================================");
            System.out.println(" BIDION PUBLIC AUCTION SERVER ĐÃ SẴN SÀNG");
            System.out.println(" Tên Server : " + serverName + "  (Bind: " + config.bindAddress() + ":" + actualPort + ")");
            System.out.println(" Giao thức  : v2.2 (" + ActionType.values().length + " actions)");
            System.out.println("-------------------------------------------------------------------------");
            System.out.println(" Server công khai đang lắng nghe TCP trên cổng " + actualPort + ". Nhấn Ctrl+C để dừng.");
            System.out.println("=========================================================================");
            keepAlive.await();
        }
    }

    record ServerConfig(String bindAddress, int port, String serverName) {

        static ServerConfig parse(String[] args) {
            String bind = AuctionServer.DEFAULT_BIND_ADDRESS;
            int port = resolveDefaultPort();
            String name = "";

            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                if ("--port".equalsIgnoreCase(arg) && i + 1 < args.length) {
                    port = Integer.parseInt(args[++i]);
                } else if (arg.startsWith("--port=")) {
                    port = Integer.parseInt(arg.substring("--port=".length()));
                } else if ("--bind".equalsIgnoreCase(arg) && i + 1 < args.length) {
                    bind = args[++i];
                } else if (arg.startsWith("--bind=")) {
                    bind = arg.substring("--bind=".length());
                } else if ("--name".equalsIgnoreCase(arg) && i + 1 < args.length) {
                    name = args[++i];
                } else if (arg.startsWith("--name=")) {
                    name = arg.substring("--name=".length());
                } else if (!arg.startsWith("-")) {
                    port = Integer.parseInt(arg);
                }
            }
            return new ServerConfig(bind, port, name);
        }

        private static int resolveDefaultPort() {
            for (String envName : new String[] { "AUCTION_PORT", "PORT" }) {
                String raw = System.getenv(envName);
                if (raw != null && !raw.isBlank()) {
                    try {
                        int parsed = Integer.parseInt(raw.trim());
                        if (parsed >= 1 && parsed <= 65535) {
                            return parsed;
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            return AuctionServer.DEFAULT_PORT;
        }
    }
}
