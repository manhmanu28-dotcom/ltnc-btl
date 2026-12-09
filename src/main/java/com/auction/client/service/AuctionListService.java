package com.auction.client.service;

import com.auction.client.model.AuctionSummary;
import com.auction.server.network.AuctionSocketClient;
import com.auction.server.network.protocol.ActionType;
import com.auction.server.network.protocol.SocketRequest;
import com.auction.server.network.protocol.SocketResponse;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Gọi Socket và chuyển dữ liệu JSON thành các dòng của bảng, không phụ thuộc JavaFX. */
public class  AuctionListService {

    public record SellerMeta(String sellerId, String sellerUsername) {
    }

    private final Map<String, SellerMeta> sellerMetadata = new ConcurrentHashMap<>();

    public Map<String, SellerMeta> getSellerMetadataSnapshot() {
        return Map.copyOf(sellerMetadata);
    }

    // Hàm này chờ mạng nên controller phải gọi trên luồng nền.
    public List<AuctionSummary> fetchAuctions(String host, int port) throws IOException {
        try (AuctionSocketClient client = new AuctionSocketClient(host, port)) {
            client.connect();
            return fetchAuctions(client);
        }
    }

    /** Dùng kết nối của phiên đã đăng nhập, không đóng nó sau khi tải danh sách. */
    public List<AuctionSummary> fetchAuctions(AuctionSocketClient client) throws IOException {
        SocketResponse response = client.sendRequest(SocketRequest.of(ActionType.GET_AUCTIONS));
        if (!response.isSuccess()) {
            throw new IOException(response.getMessage());
        }

        Object data = response.getData().get("auctions");
        if (!(data instanceof List<?> auctions)) {
            throw new IOException("Server trả về danh sách phiên không hợp lệ.");
        }

        List<AuctionSummary> result = new ArrayList<>();
        for (Object entry : auctions) {
            if (!(entry instanceof Map<?, ?> auction)) {
                throw new IOException("Server trả về thông tin phiên không hợp lệ.");
            }
            AuctionSummary summary = parseAuctionSummary(auction);
            if (summary == null) {
                throw new IOException("Server trả về thông tin phiên không hợp lệ.");
            }
            SellerMeta meta = parseSellerMeta(auction);
            if (meta != null) {
                sellerMetadata.put(summary.auctionId(), meta);
            }
            result.add(summary);
        }
        return result;
    }

    public static SellerMeta parseSellerMeta(Map<?, ?> auction) {
        if (auction == null) {
            return null;
        }
        Object rawSellerId = auction.get("sellerId");
        if (!(rawSellerId instanceof String sellerId) || sellerId.isBlank()) {
            return null;
        }
        Object rawSellerName = auction.get("sellerUsername");
        String sellerUsername = (rawSellerName instanceof String s && !s.isBlank()) ? s : sellerId;
        return new SellerMeta(sellerId, sellerUsername);
    }

    /** Chuyển đổi một bản đồ JSON DTO của phiên đấu giá sang {@link AuctionSummary}. */
    public static AuctionSummary parseAuctionSummary(Map<?, ?> auction) {
        if (auction == null
                || !(auction.get("auctionId") instanceof String id)
                || !(auction.get("status") instanceof String status)
                || !(auction.get("currentHighestBid") instanceof Number price)
                || !(auction.get("item") instanceof Map<?, ?> item)
                || !(item.get("title") instanceof String title)) {
            return null;
        }
        return new AuctionSummary(id, title, price.doubleValue(), status);
    }
    public void createAuction(AuctionSocketClient client,
                              String title,
                              String description,
                              String category,
                              double startingPrice,
                              double minIncrement,
                              int durationMinutes) throws IOException {
        SocketRequest request = SocketRequest.of(ActionType.CREATE_AUCTION)
                .putPayload("title", title)
                .putPayload("description", description)
                .putPayload("category", category)
                .putPayload("startingPrice", startingPrice)
                .putPayload("minIncrement", minIncrement)
                .putPayload("durationMinutes", durationMinutes)
                .putPayload("startImmediately", "true");

        SocketResponse response = client.sendRequest(request);
        if (!response.isSuccess()) {
            throw new IOException(response.getMessage());
        }
    }
}
