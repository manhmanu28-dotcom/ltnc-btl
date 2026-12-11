package com.auction.client.ui;

import com.auction.client.service.AccountClientService;
import com.auction.client.service.AccountClientService.NotificationFeed;
import com.auction.client.service.AccountClientService.NotificationItem;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Popup;
import javafx.stage.Screen;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import static com.auction.client.ui.AuctionTheme.label;

/** Small notification panel anchored to the navigation bell. */
public final class NotificationPopover {
    private static final int MAX_ITEMS = 5;

    private NotificationPopover() { }

    public static void toggle(Button anchor, AccountClientService service,
                              IntConsumer onUnreadCountChanged, Consumer<String> onOpenAuction,
                              Runnable onOpenFullNotifications) {
        if (anchor.getProperties().get("notificationPopover") instanceof Popup current && current.isShowing()) {
            current.hide();
            return;
        }

        ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "Auction-Notification-Popover");
            thread.setDaemon(true);
            return thread;
        });

        Label status = label("Đang tải thông báo…", "muted");
        VBox items = new VBox(8);
        ScrollPane list = new ScrollPane(items);
        list.setFitToWidth(true);
        list.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        list.setPrefViewportHeight(270);

        Button markRead = new Button("Đọc tất cả");
        markRead.getStyleClass().add("ghost-button");
        Button viewAll = new Button("Xem tất cả thông báo →");
        viewAll.getStyleClass().add("secondary-button");
        viewAll.setMaxWidth(Double.MAX_VALUE);
        Button close = new Button("×");
        close.getStyleClass().add("ghost-button");
        close.setAccessibleText("Đóng thông báo");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox header = new HBox(8, label("Thông báo", "card-title"), spacer, markRead, close);
        header.setAlignment(Pos.CENTER_LEFT);

        VBox panel = new VBox(10, header, status, list, viewAll);
        panel.setPadding(new Insets(14));
        panel.setPrefWidth(370);
        panel.getStyleClass().add("notif-popover");
        AuctionTheme.apply(panel);

        Popup popup = new Popup();
        popup.getContent().add(panel);
        popup.setAutoHide(true);
        popup.setHideOnEscape(true);
        popup.setOnHidden(event -> {
            executor.shutdownNow();
            anchor.getProperties().remove("notificationPopover");
        });
        anchor.getProperties().put("notificationPopover", popup);
        close.setOnAction(event -> popup.hide());
        viewAll.setOnAction(event -> {
            popup.hide();
            if (onOpenFullNotifications != null) onOpenFullNotifications.run();
        });

        Runnable load = () -> {
            Task<NotificationFeed> task = new Task<>() {
                @Override protected NotificationFeed call() throws Exception {
                    return service.getNotifications();
                }
            };
            task.setOnSucceeded(event -> render(task.getValue(), items, status, markRead,
                    onUnreadCountChanged, onOpenAuction, popup));
            task.setOnFailed(event -> status.setText("Không thể tải thông báo."));
            executor.execute(task);
        };

        markRead.setOnAction(event -> {
            markRead.setDisable(true);
            Task<NotificationFeed> task = new Task<>() {
                @Override protected NotificationFeed call() throws Exception {
                    service.markAllNotificationsRead();
                    return service.getNotifications();
                }
            };
            task.setOnSucceeded(done -> render(task.getValue(), items, status, markRead,
                    onUnreadCountChanged, onOpenAuction, popup));
            task.setOnFailed(done -> {
                markRead.setDisable(false);
                status.setText("Không thể cập nhật thông báo.");
            });
            executor.execute(task);
        });

        var bounds = anchor.localToScreen(anchor.getBoundsInLocal());
        if (bounds == null) {
            executor.shutdownNow();
            anchor.getProperties().remove("notificationPopover");
            return;
        }
        Rectangle2D screen = Screen.getScreensForRectangle(
                        bounds.getMinX(), bounds.getMinY(), bounds.getWidth(), bounds.getHeight()).stream().findFirst()
                .map(Screen::getVisualBounds).orElse(Screen.getPrimary().getVisualBounds());
        double x = Math.max(screen.getMinX(), Math.min(bounds.getMaxX() - 370, screen.getMaxX() - 370));
        double y = Math.min(bounds.getMaxY() + 8, screen.getMaxY() - 420);
        popup.show(anchor, x, Math.max(screen.getMinY(), y));
        load.run();
    }

    private static void render(NotificationFeed feed, VBox items, Label status, Button markRead,
                               IntConsumer onUnreadCountChanged, Consumer<String> onOpenAuction,
                               Popup popup) {
        if (onUnreadCountChanged != null) onUnreadCountChanged.accept(feed.unreadCount());
        status.setText(feed.unreadCount() > 0
                ? feed.unreadCount() + " chưa đọc"
                : "Bạn đã xem hết thông báo mới.");
        markRead.setDisable(feed.unreadCount() == 0);
        items.getChildren().clear();
        if (feed.items().isEmpty()) {
            items.getChildren().add(label("Chưa có thông báo nào.", "muted"));
            return;
        }
        int shown = Math.min(MAX_ITEMS, feed.items().size());
        for (NotificationItem item : feed.items().subList(0, shown)) {
            Label title = label(item.title(), "field-caption");
            Label body = label(item.message(), "form-hint");
            body.setWrapText(true);
            VBox content = new VBox(3, title, body, label(formatTime(item.createdAt()), "muted"));
            HBox.setHgrow(content, Priority.ALWAYS);
            HBox card = new HBox(content);
            card.setPadding(new Insets(9));
            card.getStyleClass().add("notif-card");
            if (!item.read()) card.getStyleClass().add("notif-unread");
            if (item.auctionId() != null && !item.auctionId().isBlank()) {
                card.setOnMouseClicked(event -> {
                    popup.hide();
                    if (onOpenAuction != null) onOpenAuction.accept(item.auctionId());
                });
            }
            items.getChildren().add(card);
        }
        if (feed.items().size() > shown) {
            items.getChildren().add(label("Còn " + (feed.items().size() - shown) + " thông báo khác", "muted"));
        }
    }

    private static String formatTime(String raw) {
        if (raw == null || raw.isBlank()) return "";
        return raw.replace('T', ' ').substring(0, Math.min(19, raw.length()));
    }
}
