package com.auction.client.ui;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * EmbeddedView: Đại diện cho một trang nội dung nhúng trực tiếp trong cửa sổ chính
 * (không bật thêm cửa sổ Stage mới), kèm hàm dọn dẹp tài nguyên khi rời trang.
 */
public record EmbeddedView(Parent node, Runnable cleanup) {

    public void dispose() {
        if (cleanup != null) {
            cleanup.run();
        }
    }

    /**
     * Bọc một khung nội dung thành trang nhúng căn giữa đẹp mắt, có cuộn dọc mượt, không tràn ngang.
     */
    public static Parent wrapCenteredPage(Parent card, double maxWidth) {
        if (card instanceof Region region) {
            region.setMaxWidth(maxWidth);
        }
        StackPane center = new StackPane(card);
        StackPane.setAlignment(card, Pos.TOP_CENTER);
        center.setPadding(new Insets(18, 24, 28, 24));

        ScrollPane scroll = new ScrollPane(center);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("auth-scroll");
        AuctionTheme.apply(scroll);
        return scroll;
    }

    /** Tạo thanh điều hướng quay lại gọn gàng ở đầu trang nhúng. */
    public static HBox backHeader(String backText, Runnable onBack, javafx.scene.Node... rightNodes) {
        Button backBtn = new Button(backText);
        backBtn.getStyleClass().add("ghost-button");
        backBtn.setOnAction(e -> {
            if (onBack != null) {
                onBack.run();
            }
        });
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox bar = new HBox(10, backBtn, spacer);
        if (rightNodes != null) {
            bar.getChildren().addAll(rightNodes);
        }
        bar.setAlignment(Pos.CENTER_LEFT);
        return bar;
    }

    /** Tạo khung chứa chuẩn cho trang nhúng (không cần ScrollPane ngoài khi bên trong tự có bảng/tab cuộn). */
    public static Parent wrapFullHeightPage(VBox card, double maxWidth) {
        card.setMaxWidth(maxWidth);
        StackPane wrapper = new StackPane(card);
        StackPane.setAlignment(card, Pos.TOP_CENTER);
        wrapper.setPadding(new Insets(16, 24, 24, 24));
        AuctionTheme.apply(wrapper);
        return wrapper;
    }
}
