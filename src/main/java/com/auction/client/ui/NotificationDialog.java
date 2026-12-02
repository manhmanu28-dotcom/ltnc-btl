package com.auction.client.ui;

import com.auction.client.service.AccountClientService;
import com.auction.client.service.AccountClientService.NotificationFeed;
import com.auction.client.service.AccountClientService.NotificationItem;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import static com.auction.client.ui.AuctionTheme.label;

/**
 * NotificationDialog: Hộp thoại Thông báo hiển thị các đơn hàng / sản phẩm mới
 * từ những Người bán mà bạn đang theo dõi.
 */
public final class NotificationDialog {

    private NotificationDialog() {
    }

    public static void show(Window owner,
                            AccountClientService service,
                            IntConsumer onUnreadCountChanged,
                            Consumer<String> onOpenAuction) {
        Stage dialog = new Stage();
        dialog.initModality(Modality.APPLICATION_MODAL);
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.setTitle("BIDION · Thông báo");
        dialog.getIcons().setAll(AuctionTheme.appIcon());

        ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "Auction-Notification-Dialog");
            t.setDaemon(true);
            return t;
        });

        Label statusLabel = new Label("Đang tải thông báo…");
        statusLabel.getStyleClass().add("muted");

        VBox listBox = new VBox(10);
        listBox.setPadding(new Insets(4, 6, 4, 2));
        ScrollPane scrollPane = new ScrollPane(listBox);
        scrollPane.setFitToWidth(true);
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
                        "Chưa có thông báo nào. Hãy theo dõi một Người bán để nhận thông báo ngay khi họ đăng sản phẩm mới!",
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
                            dialog.close();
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

        Button closeBtn = new Button("Đóng");
        closeBtn.getStyleClass().add("ghost-button");
        closeBtn.setOnAction(e -> dialog.close());
        HBox footer = new HBox(closeBtn);
        footer.setAlignment(Pos.CENTER_RIGHT);

        VBox root = new VBox(12,
                label("THÔNG BÁO REALTIME", "eyebrow"),
                topRow,
                statusLabel,
                scrollPane,
                footer);
        root.setPadding(new Insets(22));
        root.getStyleClass().add("auth-card");
        AuctionTheme.apply(root);

        dialog.setScene(new Scene(root, 640, 560));
        dialog.setOnHidden(e -> executor.shutdownNow());

        Task<NotificationFeed> loadTask = new Task<>() {
            @Override
            protected NotificationFeed call() throws Exception {
                return service.getNotifications();
            }
        };
        loadTask.setOnSucceeded(ev -> render.accept(loadTask.getValue()));
        loadTask.setOnFailed(ev -> statusLabel.setText("Không thể tải thông báo: " + loadTask.getException().getMessage()));
        executor.execute(loadTask);

        dialog.show();
    }

    private static String formatTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.replace('T', ' ').substring(0, Math.min(19, raw.length()));
    }
}
