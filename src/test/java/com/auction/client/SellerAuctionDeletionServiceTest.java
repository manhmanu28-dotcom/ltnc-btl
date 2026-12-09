package com.auction.client;

import com.auction.client.service.AccountClientService;
import com.auction.server.network.AuctionSocketClient;
import com.auction.server.network.protocol.ActionType;
import com.auction.server.network.protocol.SocketRequest;
import com.auction.server.network.protocol.SocketResponse;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SellerAuctionDeletionServiceTest {
    @Test
    void explainsDeploymentMismatchWithoutTryingAnAdminAction() {
        AtomicInteger calls = new AtomicInteger();
        AuctionSocketClient oldServer = new AuctionSocketClient("localhost", 8888) {
            @Override public boolean isConnected() { return true; }
            @Override public SocketResponse sendRequest(SocketRequest request) {
                calls.incrementAndGet();
                assertEquals(ActionType.DELETE_AUCTION, request.getAction());
                return SocketResponse.error(request,
                        "Hành động không hợp lệ hoặc không được hỗ trợ: DELETE_AUCTION");
            }
        };
        IOException error = assertThrows(IOException.class,
                () -> new AccountClientService(oldServer).deleteOwnAuction("AUC-01"));
        assertTrue(error.getMessage().contains("Railway"));
        assertTrue(error.getMessage().contains("bản cũ"));
        assertEquals(1, calls.get());
    }

    @Test
    void preservesOwnershipErrorsFromUpdatedServer() {
        String denied = "Bạn chỉ có quyền xóa phiên đấu giá do chính mình tạo.";
        AuctionSocketClient server = new AuctionSocketClient("localhost", 8888) {
            @Override public boolean isConnected() { return true; }
            @Override public SocketResponse sendRequest(SocketRequest request) {
                return SocketResponse.error(request, denied);
            }
        };
        assertEquals(denied, assertThrows(IOException.class,
                () -> new AccountClientService(server).deleteOwnAuction("AUC-02")).getMessage());
    }
}
