package com.auction.client.ui;

import com.auction.client.service.AccountClientService;
import com.auction.client.service.AccountClientService.NotificationFeed;
import com.auction.client.service.AccountClientService.NotificationItem;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import static com.auction.client.ui.AuctionTheme.label;

/**
 * NotificationDialog: Trang Trung tâm thông báo nhúng trực tiếp trong cửa sổ chính (không bật cửa sổ mới).
 */
public final class NotificationDialog {

    private NotificationDialog() {
    }

    public static EmbeddedView createEmbeddedView(AccountClientService service,
                                                  IntConsumer onUnreadCountChanged,
                                                  Consumer<String> onOpenAuction,
                                                  Runnable onBack) {
        ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "Auction-Notification-View");
            t.setDaemon(true);
            return t;
        });

        Label statusLabel = new Label("Đang tải thông báo…");
        statusLabel.getStyleClass().add("muted");

        VBox listBox = new VBox(10);
        listBox.setPadding(new Insets(4, 6, 4, 2));
        ScrollPane scrollPane = new ScrollPane(listBox);
        scrollPane.setFitToWidth(true);
        scrollPane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(scrollPane, Priority.ALWAYS);

        Button markReadBtn = new Button("Đánh dấu tất cả đã đọc");
        markReadBtn.getStyleClass().add("ghost-button");

        Consumer<NotificationFeed> render = feed -> {
            if (onUnreadCountChanged != null) {
                onUnreadCountChanged.accept(feed.unreadCount());
            }
            statusLabel.setText(feed.unreadCount() > 0
                    ? "Bạn có " + feed.unreadCount() + " thông báo chưa đọc."
                    : "Tất cả thông báo đã được đọc.");
            markReadBtn.setDisable(feed.unreadCount() == 0);
            listBox.getChildren().clear();
            if (feed.items().isEmpty()) {
                listBox.getChildren().add(label(
                        "Chưa có thông báo nào. Hãy theo dõi Người bán để nhận thông báo ngay khi họ có sản phẩm mới!",
                        "muted"));
                return;
            }
            for (NotificationItem item : feed.items()) {
                Label title = label(item.title(), "field-caption");
                Label body = label(item.message(), "form-hint");
                body.setWrapText(true);
                Label time = label(formatTime(item.createdAt()), "muted");

                VBox textCol = new VBox(3, title, body, time);
                HBox.setHgrow(textCol, Priority.ALWAYS);

                HBox card = new HBox(12, textCol);
                card.setAlignment(Pos.CENTER_LEFT);
                card.getStyleClass().add("notif-card");
                if (!item.read()) {
                    card.getStyleClass().add("notif-unread");
                }
                if (item.auctionId() != null && !item.auctionId().isBlank()) {
                    Button openBtn = new Button("Xem sản phẩm →");
                    openBtn.getStyleClass().add("primary-button");
                    openBtn.setOnAction(e -> {
                        if (onOpenAuction != null) {
                            onOpenAuction.accept(item.auctionId());
                        }
                    });
                    card.getChildren().add(openBtn);
                }
                listBox.getChildren().add(card);
            }
        };

        markReadBtn.setOnAction(e -> {
            markReadBtn.setDisable(true);
            Task<NotificationFeed> task = new Task<>() {
                @Override
                protected NotificationFeed call() throws Exception {
                    service.markAllNotificationsRead();
                    return service.getNotifications();
                }
            };
            task.setOnSucceeded(ev -> render.accept(task.getValue()));
            task.setOnFailed(ev -> statusLabel.setText("Lỗi cập nhật: " + task.getException().getMessage()));
            executor.execute(task);
        });

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox topRow = new HBox(10, label("Trung tâm thông báo", "card-title"), spacer, markReadBtn);
        topRow.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(12,
                EmbeddedView.backHeader("← Quay lại sàn đấu giá", onBack),
                label("THÔNG BÁO REALTIME", "eyebrow"),
                topRow,
                statusLabel,
                scrollPane);
        card.setPadding(new Insets(22));
        card.getStyleClass().add("auth-card");

        Task<NotificationFeed> loadTask = new Task<>() {
            @Override
            protected NotificationFeed call() throws Exception {
                return service.getNotifications();
            }
        };
        loadTask.setOnSucceeded(ev -> render.accept(loadTask.getValue()));
        loadTask.setOnFailed(ev -> statusLabel.setText("Không thể tải thông báo: " + loadTask.getException().getMessage()));
        executor.execute(loadTask);

        return new EmbeddedView(EmbeddedView.wrapFullHeightPage(card, 940), executor::shutdownNow);
    }

    private static String formatTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.replace('T', ' ').substring(0, Math.min(19, raw.length()));
    }
}
