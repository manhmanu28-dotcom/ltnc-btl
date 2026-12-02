package com.auction.client.ui;

import com.auction.client.service.AccountClientService;
import com.auction.client.service.AccountClientService.WalletSnapshot;
import com.auction.client.service.AccountClientService.WalletTransactionItem;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.text.NumberFormat;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static com.auction.client.ui.AuctionTheme.label;

/**
 * WalletDialog: Hộp thoại Nạp / Rút tiền với bảng lịch sử 3 cột:
 * 1) Mã giao dịch | 2) Biến động số tiền (xanh lá khi nạp, đỏ khi rút) | 3) Số dư sau giao dịch.
 */
public final class WalletDialog {

    private static final NumberFormat VND_FORMAT = NumberFormat.getNumberInstance(Locale.US);

    private WalletDialog() {
    }

    public static void show(Window owner, AccountClientService service, Consumer<Double> onBalanceChanged) {
        Stage dialog = new Stage();
        dialog.initModality(Modality.APPLICATION_MODAL);
        if (owner != null) {
            dialog.initOwner(owner);
        }
        dialog.setTitle("BIDION · Ví tiền (Nạp / Rút)");
        dialog.getIcons().setAll(AuctionTheme.appIcon());

        ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "Auction-Wallet-Dialog");
            t.setDaemon(true);
            return t;
        });

        Label totalBalanceValue = label("—", "card-title");
        Label availableValue = label("—", "muted");
        Label heldValue = label("—", "muted");

        VBox totalTile = new VBox(4, label("TỔNG SỐ DƯ", "eyebrow"), totalBalanceValue);
        totalTile.getStyleClass().add("summary-tile");
        HBox.setHgrow(totalTile, Priority.ALWAYS);

        VBox availableTile = new VBox(4, label("KHẢ DỤNG", "eyebrow"), availableValue);
        availableTile.getStyleClass().add("summary-tile");
        HBox.setHgrow(availableTile, Priority.ALWAYS);

        VBox heldTile = new VBox(4, label("ĐANG PHONG TỎA", "eyebrow"), heldValue);
        heldTile.getStyleClass().add("summary-tile");
        HBox.setHgrow(heldTile, Priority.ALWAYS);

        HBox summaryRow = new HBox(12, totalTile, availableTile, heldTile);

        TextField amountField = new TextField();
        amountField.setPromptText("Nhập số tiền (VNĐ), ví dụ: 1000000");
        HBox.setHgrow(amountField, Priority.ALWAYS);

        Button depositBtn = new Button("+ Nạp tiền");
        depositBtn.getStyleClass().addAll("primary-button", "wallet-deposit-btn");
        Button withdrawBtn = new Button("− Rút tiền");
        withdrawBtn.getStyleClass().addAll("ghost-button", "wallet-withdraw-btn");

        HBox actionRow = new HBox(10, amountField, depositBtn, withdrawBtn);
        actionRow.setAlignment(Pos.CENTER_LEFT);

        HBox quickRow = new HBox(8);
        quickRow.setAlignment(Pos.CENTER_LEFT);
        long[] presets = {500_000L, 1_000_000L, 5_000_000L, 10_000_000L};
        for (long preset : presets) {
            Button chip = new Button("+" + VND_FORMAT.format(preset));
            chip.getStyleClass().add("ghost-button");
            chip.setOnAction(e -> amountField.setText(String.valueOf(preset)));
            quickRow.getChildren().add(chip);
        }

        Label statusLabel = new Label("Đang tải dữ liệu ví…");
        statusLabel.getStyleClass().add("message");
        statusLabel.setWrapText(true);

        // Bảng lịch sử giao dịch 3 cột theo đúng yêu cầu:
        // Cột 1: Mã giao dịch | Cột 2: Biến động số tiền (Xanh lá / Đỏ) | Cột 3: Số dư sau giao dịch
        TableView<WalletTransactionItem> table = new TableView<>();
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        table.setPlaceholder(new Label("Chưa có giao dịch nạp/rút nào."));
        VBox.setVgrow(table, Priority.ALWAYS);

        TableColumn<WalletTransactionItem, String> idCol = new TableColumn<>("Mã giao dịch");
        idCol.setCellValueFactory(cell -> new SimpleStringProperty(cell.getValue().transactionId()));
        idCol.setMinWidth(180);

        TableColumn<WalletTransactionItem, WalletTransactionItem> deltaCol = new TableColumn<>("Biến động số tiền");
        deltaCol.setCellValueFactory(cell -> new javafx.beans.property.SimpleObjectProperty<>(cell.getValue()));
        deltaCol.setMinWidth(180);
        deltaCol.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(WalletTransactionItem item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().removeAll("tx-deposit", "tx-withdraw");
                if (empty || item == null) {
                    setText(null);
                } else if (item.isDeposit()) {
                    setText("+" + formatVnd(item.amount()));
                    getStyleClass().add("tx-deposit");
                } else {
                    setText("-" + formatVnd(item.amount()));
                    getStyleClass().add("tx-withdraw");
                }
            }
        });

        TableColumn<WalletTransactionItem, String> balanceAfterCol = new TableColumn<>("Số dư sau giao dịch");
        balanceAfterCol.setCellValueFactory(cell -> new SimpleStringProperty(formatVnd(cell.getValue().balanceAfter())));
        balanceAfterCol.setMinWidth(180);

        table.getColumns().setAll(java.util.List.of(idCol, deltaCol, balanceAfterCol));

        Consumer<WalletSnapshot> applySnapshot = snap -> {
            totalBalanceValue.setText(formatVnd(snap.balance()));
            availableValue.setText(formatVnd(snap.availableBalance()));
            heldValue.setText(formatVnd(snap.heldBalance()));
            table.setItems(FXCollections.observableArrayList(snap.transactions()));
            if (onBalanceChanged != null) {
                onBalanceChanged.accept(snap.balance());
            }
        };

        Runnable setBusyTrue = () -> {
            depositBtn.setDisable(true);
            withdrawBtn.setDisable(true);
            amountField.setDisable(true);
        };
        Runnable setBusyFalse = () -> {
            depositBtn.setDisable(false);
            withdrawBtn.setDisable(false);
            amountField.setDisable(false);
        };

        Consumer<Boolean> submitTransaction = isDeposit -> {
            String raw = amountField.getText().replace(",", "").replace(".", "").replace(" ", "").trim();
            double amount;
            try {
                amount = Double.parseDouble(raw);
            } catch (NumberFormatException ex) {
                setStatus(statusLabel, "Vui lòng nhập số tiền hợp lệ (chỉ gồm chữ số).", false);
                return;
            }
            if (amount <= 0) {
                setStatus(statusLabel, "Số tiền phải lớn hơn 0 VNĐ.", false);
                return;
            }
            setBusyTrue.run();
            setStatus(statusLabel, isDeposit ? "Đang xử lý nạp tiền…" : "Đang xử lý rút tiền…", true);
            Task<WalletSnapshot> task = new Task<>() {
                @Override
                protected WalletSnapshot call() throws Exception {
                    return isDeposit
                            ? service.deposit(amount, "Nạp tiền vào ví")
                            : service.withdraw(amount, "Rút tiền từ ví");
                }
            };
            task.setOnSucceeded(e -> {
                setBusyFalse.run();
                amountField.clear();
                WalletSnapshot snap = task.getValue();
                applySnapshot.accept(snap);
                setStatus(statusLabel, snap.message(), true);
            });
            task.setOnFailed(e -> {
                setBusyFalse.run();
                setStatus(statusLabel, "Giao dịch thất bại: " + task.getException().getMessage(), false);
            });
            executor.execute(task);
        };

        depositBtn.setOnAction(e -> submitTransaction.accept(true));
        withdrawBtn.setOnAction(e -> submitTransaction.accept(false));

        Button closeBtn = new Button("Đóng");
        closeBtn.getStyleClass().add("ghost-button");
        closeBtn.setOnAction(e -> dialog.close());
        HBox footer = new HBox(closeBtn);
        footer.setAlignment(Pos.CENTER_RIGHT);

        VBox root = new VBox(14,
                label("VÍ ĐIỆN TỬ BIDION", "eyebrow"),
                label("Nạp & rút tiền tài khoản", "card-title"),
                summaryRow,
                label("Nhập số tiền giao dịch (VNĐ)", "field-caption"),
                actionRow,
                quickRow,
                statusLabel,
                label("Lịch sử nạp / rút tiền", "field-caption"),
                table,
                footer);
        root.setPadding(new Insets(22));
        root.getStyleClass().add("auth-card");
        AuctionTheme.apply(root);

        Scene scene = new Scene(root, 680, 580);
        dialog.setScene(scene);
        dialog.setOnHidden(e -> executor.shutdownNow());

        // Tải số dư & lịch sử ngay khi mở
        Task<WalletSnapshot> loadTask = new Task<>() {
            @Override
            protected WalletSnapshot call() throws Exception {
                return service.getWallet();
            }
        };
        loadTask.setOnSucceeded(e -> {
            applySnapshot.accept(loadTask.getValue());
            statusLabel.setText("");
        });
        loadTask.setOnFailed(e -> setStatus(statusLabel, "Không thể tải ví: " + loadTask.getException().getMessage(), false));
        executor.execute(loadTask);

        dialog.show();
    }

    private static void setStatus(Label label, String text, boolean success) {
        label.getStyleClass().removeAll("message-error", "message-success");
        label.setText(text);
        if (text != null && !text.isBlank()) {
            label.getStyleClass().add(success ? "message-success" : "message-error");
        }
    }

    public static String formatVnd(double amount) {
        return VND_FORMAT.format(Math.round(amount)) + " VNĐ";
    }
}
