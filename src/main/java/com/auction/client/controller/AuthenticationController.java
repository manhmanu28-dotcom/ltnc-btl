package com.auction.client.controller;

import com.auction.client.model.AuthenticatedSession;
import com.auction.client.service.AuthenticationClientService;
import com.auction.client.service.ConnectionPreferences;
import com.auction.client.ui.AuctionTheme;
import com.auction.client.ui.PasswordInput;
import com.auction.client.ui.SkinShowcase;
import com.auction.server.network.ServerEndpoint;
import com.auction.server.network.protocol.SocketResponse;
import javafx.animation.KeyFrame;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.ParallelTransition;
import javafx.animation.Timeline;
import javafx.animation.TranslateTransition;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.VPos;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import static com.auction.client.ui.AuctionTheme.label;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Màn hình đăng nhập và đăng ký 3 bước qua Socket cho nhiều người dùng đồng
 * thời:
 * Bước 1: Nhập Tên đăng nhập & Email -> Hệ thống kiểm tra tên hợp lệ và gửi mã
 * OTP 6 chữ số về đúng email đó
 * Bước 2: Nhập chính xác mã OTP để xác minh email
 * Bước 3: Tạo mật khẩu & xác nhận mật khẩu để hoàn tất tạo tài khoản
 */
public class AuthenticationController implements AutoCloseable {
    private final VBox view = new VBox(16);
    private final ScrollPane scrollPane = new ScrollPane(view);
    private final TextField loginName = new TextField();
    private final PasswordField loginPassword = new PasswordField();

    // Bước 1 đăng ký: Nhập tên đăng nhập & email
    private final TextField registerName = new TextField();
    private final TextField emailField = new TextField();
    // Bước 2 đăng ký: Nhập mã OTP
    private final TextField otpField = new TextField();
    private final Label otpTargetLabel = new Label();
    private final Button resendOtpButton = new Button("Gửi lại mã OTP");
    // Bước 3 đăng ký: Tạo mật khẩu sau khi OTP hợp lệ
    private final Label verifiedEmailBadge = new Label();
    private final PasswordField registerPassword = new PasswordField();
    private final PasswordField confirmation = new PasswordField();

    private final PasswordInput loginPasswordInput = new PasswordInput(loginPassword);
    private final PasswordInput registerPasswordInput = new PasswordInput(registerPassword);
    private final PasswordInput confirmationInput = new PasswordInput(confirmation);

    // Luồng Quên mật khẩu (3 bước: Email -> OTP -> Đặt mật khẩu mới)
    private final TextField resetEmailField = new TextField();
    private final TextField resetOtpField = new TextField();
    private final Label resetOtpTargetLabel = new Label();
    private final Button resendResetOtpButton = new Button("Gửi lại mã OTP");
    private final Label resetVerifiedEmailBadge = new Label();
    private final PasswordField resetNewPassword = new PasswordField();
    private final PasswordField resetConfirmPassword = new PasswordField();
    private final PasswordInput resetNewPasswordInput = new PasswordInput(resetNewPassword);
    private final PasswordInput resetConfirmPasswordInput = new PasswordInput(resetConfirmPassword);

    private final Label message = new Label();
    private final VBox formHost = new VBox();
    private final SkinShowcase skinShowcase = new SkinShowcase();
    private Consumer<Boolean> showForm;
    private Runnable showOtpStep;
    private Runnable showPasswordSetupStep;
    private Runnable showForgotStep1;
    private Runnable showForgotStep2;
    private Runnable showForgotStep3;
    private final AuthenticationClientService service = new AuthenticationClientService();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Auction-Authentication");
        thread.setDaemon(true);
        return thread;
    });
    private final Consumer<AuthenticatedSession> onLogin;
    private final ServerEndpoint targetEndpoint;
    private Task<SocketResponse> pendingTask;
    private Timeline resendCountdown;
    private ParallelTransition formTransition;
    private int resendRemainingSeconds;
    private Button activeResendButton;
    private String pendingUsername;
    private String pendingEmail;
    private String verifiedToken;
    private String pendingResetEmail;
    private String verifiedResetToken;
    private boolean closed;

    public AuthenticationController(Consumer<AuthenticatedSession> onLogin) {
        this(onLogin, null, ConnectionPreferences.resolveInitialEndpoint(null));
    }

    public AuthenticationController(Consumer<AuthenticatedSession> onLogin, Runnable onDemo) {
        this(onLogin, onDemo, ConnectionPreferences.resolveInitialEndpoint(null));
    }

    public AuthenticationController(Consumer<AuthenticatedSession> onLogin, Runnable onDemo, ServerEndpoint initialEndpoint) {
        this.onLogin = onLogin;
        this.targetEndpoint = initialEndpoint != null ? initialEndpoint : ConnectionPreferences.DEFAULT_ENDPOINT;

        Label title = label("Chào mừng trở lại", "card-title");
        Label introduction = label("Đăng nhập để khám phá các phiên đấu giá.", "muted");
        introduction.setWrapText(true);

        // === FORM ĐĂNG NHẬP ===
        Button login = new Button("Đăng nhập");
        login.setId("auth-login-button");
        login.getStyleClass().add("primary-button");
        login.setMaxWidth(Double.MAX_VALUE);
        login.setOnAction(event -> submitLogin());
        loginPassword.setOnAction(event -> submitLogin());
        loginName.setPromptText("Nhập tên đăng nhập");
        loginPassword.setPromptText("Nhập mật khẩu của bạn");

        Hyperlink forgotPasswordLink = new Hyperlink("Quên mật khẩu?");
        forgotPasswordLink.setId("auth-forgot-password-link");
        forgotPasswordLink.getStyleClass().add("account-link");
        forgotPasswordLink.setOnAction(event -> showForgotStep1.run());
        HBox forgotRow = new HBox(forgotPasswordLink);
        forgotRow.setAlignment(Pos.CENTER_RIGHT);

        VBox loginForm = new VBox(10,
                label("Tên đăng nhập", "field-caption"), loginName,
                label("Mật khẩu", "field-caption"), loginPasswordInput,
                forgotRow,
                login);
        VBox.setMargin(login, new Insets(4, 0, 0, 0));

        Hyperlink createAccount = new Hyperlink("Tạo tài khoản");
        createAccount.setId("auth-create-account-link");
        createAccount.getStyleClass().add("account-link");
        createAccount.setOnAction(event -> showForm.accept(true));
        HBox registrationPrompt = new HBox(3, label("Bạn chưa có tài khoản?", "muted"), createAccount);
        registrationPrompt.setAlignment(Pos.CENTER);
        VBox.setMargin(registrationPrompt, new Insets(8, 0, 0, 0));
        loginForm.getChildren().add(registrationPrompt);

        // === BƯỚC 1/3 ĐĂNG KÝ: NHẬP TÊN ĐĂNG NHẬP & EMAIL ===
        registerName.setId("auth-register-username-field");
        registerName.setPromptText("Ví dụ: nguyen_an (3–32 ký tự không dấu)");
        registerName.setOnAction(event -> emailField.requestFocus());

        emailField.setId("auth-email-field");
        emailField.setPromptText("nhap-email-cua-ban@gmail.com");
        emailField.setOnAction(event -> requestRegistrationOtp());

        Button sendOtpButton = new Button("Gửi mã OTP xác minh  →");
        sendOtpButton.setId("auth-register-button");
        sendOtpButton.getStyleClass().add("primary-button");
        sendOtpButton.setMaxWidth(Double.MAX_VALUE);
        sendOtpButton.setOnAction(event -> requestRegistrationOtp());

        Label step1Hint = label(
                "Bước 1/3: Nhập tên đăng nhập (3–32 chữ cái không dấu, số hoặc _) và email cá nhân. Hệ thống sẽ gửi mã OTP 6 chữ số tới email này trước khi bạn tạo mật khẩu.",
                "form-hint");
        step1Hint.setWrapText(true);

        Hyperlink returnToLogin = new Hyperlink("Đăng nhập");
        returnToLogin.setId("auth-return-login-link");
        returnToLogin.getStyleClass().add("account-link");
        returnToLogin.setOnAction(event -> showForm.accept(false));
        HBox loginPrompt = new HBox(3, label("Bạn đã có tài khoản?", "muted"), returnToLogin);
        loginPrompt.setAlignment(Pos.CENTER);

        VBox step1EmailForm = new VBox(10,
                label("BƯỚC 1/3 · TÊN ĐĂNG NHẬP & EMAIL", "eyebrow"),
                label("Tên đăng nhập", "field-caption"), registerName,
                label("Email đăng ký", "field-caption"), emailField,
                step1Hint,
                sendOtpButton,
                loginPrompt);
        VBox.setMargin(sendOtpButton, new Insets(6, 0, 0, 0));

        // === BƯỚC 2/3 ĐĂNG KÝ: NHẬP MÃ OTP ===
        otpTargetLabel.getStyleClass().add("form-hint");
        otpTargetLabel.setWrapText(true);
        otpField.setId("auth-otp-field");
        otpField.setPromptText("Nhập chính xác 6 chữ số OTP");
        otpField.setOnAction(event -> verifyOtpStep());

        Button verifyOtpButton = new Button("Xác minh mã OTP  →");
        verifyOtpButton.setId("auth-verify-otp-button");
        verifyOtpButton.getStyleClass().add("primary-button");
        verifyOtpButton.setMaxWidth(Double.MAX_VALUE);
        verifyOtpButton.setOnAction(event -> verifyOtpStep());

        resendOtpButton.getStyleClass().add("ghost-button");
        resendOtpButton.setMaxWidth(Double.MAX_VALUE);
        resendOtpButton.setOnAction(event -> resendRegistrationOtp());

        Button backToEmailBtn = new Button("← Sửa tên / email");
        backToEmailBtn.getStyleClass().add("ghost-button");
        backToEmailBtn.setMaxWidth(Double.MAX_VALUE);
        backToEmailBtn.setOnAction(event -> {
            stopResendCountdown();
            otpField.clear();
            verifiedToken = null;
            formHost.getChildren().setAll(step1EmailForm);
            title.setText("Tạo tài khoản mới");
            introduction.setText("Bước 1/3: Nhập tên đăng nhập và email để nhận mã OTP xác minh.");
            message.setText("");
            registerName.requestFocus();
        });

        HBox otpActions = new HBox(8, backToEmailBtn, resendOtpButton);
        HBox.setHgrow(backToEmailBtn, Priority.ALWAYS);
        HBox.setHgrow(resendOtpButton, Priority.ALWAYS);

        VBox step2OtpForm = new VBox(10,
                label("BƯỚC 2/3 · XÁC MINH OTP", "eyebrow"),
                otpTargetLabel,
                label("Mã xác minh OTP (6 chữ số)", "field-caption"), otpField,
                verifyOtpButton,
                otpActions);
        VBox.setMargin(verifyOtpButton, new Insets(6, 0, 0, 0));

        // === BƯỚC 3/3 ĐĂNG KÝ: TẠO MẬT KHẨU SAU KHI XÁC MINH OTP ===
        verifiedEmailBadge.getStyleClass().add("message-success");
        verifiedEmailBadge.setWrapText(true);
        registerPassword.setPromptText("Ít nhất 8 ký tự");
        confirmation.setPromptText("Nhập lại mật khẩu");
        confirmation.setOnAction(event -> completeRegistrationStep());

        Label step3Hint = label("Mật khẩu gồm 8–128 ký tự để bảo vệ tài khoản BIDION của bạn.", "form-hint");
        step3Hint.setWrapText(true);

        Button finishRegisterBtn = new Button("Hoàn tất tạo tài khoản");
        finishRegisterBtn.setId("auth-finish-register-button");
        finishRegisterBtn.getStyleClass().add("primary-button");
        finishRegisterBtn.setMaxWidth(Double.MAX_VALUE);
        finishRegisterBtn.setOnAction(event -> completeRegistrationStep());

        Button cancelRegBtn = new Button("← Bắt đầu lại");
        cancelRegBtn.getStyleClass().add("ghost-button");
        cancelRegBtn.setMaxWidth(Double.MAX_VALUE);
        cancelRegBtn.setOnAction(event -> showForm.accept(true));

        VBox step3PasswordForm = new VBox(10,
                label("BƯỚC 3/3 · TẠO MẬT KHẨU", "eyebrow"),
                verifiedEmailBadge,
                label("Mật khẩu mới", "field-caption"), registerPasswordInput,
                label("Nhập lại mật khẩu", "field-caption"), confirmationInput,
                step3Hint,
                finishRegisterBtn,
                cancelRegBtn);
        VBox.setMargin(finishRegisterBtn, new Insets(6, 0, 0, 0));

        // === LUỒNG QUÊN MẬT KHẨU (3 BƯỚC: EMAIL -> OTP -> ĐẶT MẬT KHẨU MỚI) ===
        resetEmailField.setId("auth-reset-email-field");
        resetEmailField.setPromptText("Nhập email đã đăng ký tài khoản");
        resetEmailField.setOnAction(event -> requestPasswordResetOtp());

        Button sendResetOtpBtn = new Button("Gửi mã OTP khôi phục  →");
        sendResetOtpBtn.setId("auth-reset-send-otp-button");
        sendResetOtpBtn.getStyleClass().add("primary-button");
        sendResetOtpBtn.setMaxWidth(Double.MAX_VALUE);
        sendResetOtpBtn.setOnAction(event -> requestPasswordResetOtp());

        Button backToLoginFromReset = new Button("← Quay lại đăng nhập");
        backToLoginFromReset.getStyleClass().add("ghost-button");
        backToLoginFromReset.setMaxWidth(Double.MAX_VALUE);
        backToLoginFromReset.setOnAction(event -> showForm.accept(false));

        Label forgotStep1Hint = label(
                "Bước 1/3: Nhập email đã liên kết với tài khoản. Hệ thống sẽ gửi mã OTP 6 chữ số để xác minh trước khi đặt mật khẩu mới.",
                "form-hint");
        forgotStep1Hint.setWrapText(true);

        VBox forgotStep1Form = new VBox(10,
                label("KHÔI PHỤC MẬT KHẨU · BƯỚC 1/3", "eyebrow"),
                label("Email tài khoản", "field-caption"), resetEmailField,
                forgotStep1Hint,
                sendResetOtpBtn,
                backToLoginFromReset);
        VBox.setMargin(sendResetOtpBtn, new Insets(6, 0, 0, 0));

        resetOtpTargetLabel.getStyleClass().add("form-hint");
        resetOtpTargetLabel.setWrapText(true);
        resetOtpField.setId("auth-reset-otp-field");
        resetOtpField.setPromptText("Nhập chính xác 6 chữ số OTP");
        resetOtpField.setOnAction(event -> verifyPasswordResetOtpStep());

        Button verifyResetOtpBtn = new Button("Xác minh mã OTP  →");
        verifyResetOtpBtn.setId("auth-reset-verify-otp-button");
        verifyResetOtpBtn.getStyleClass().add("primary-button");
        verifyResetOtpBtn.setMaxWidth(Double.MAX_VALUE);
        verifyResetOtpBtn.setOnAction(event -> verifyPasswordResetOtpStep());

        resendResetOtpButton.getStyleClass().add("ghost-button");
        resendResetOtpButton.setMaxWidth(Double.MAX_VALUE);
        resendResetOtpButton.setOnAction(event -> resendPasswordResetOtp());

        Button backToResetEmailBtn = new Button("← Đổi email khác");
        backToResetEmailBtn.getStyleClass().add("ghost-button");
        backToResetEmailBtn.setMaxWidth(Double.MAX_VALUE);
        backToResetEmailBtn.setOnAction(event -> showForgotStep1.run());

        HBox resetOtpActions = new HBox(8, backToResetEmailBtn, resendResetOtpButton);
        HBox.setHgrow(backToResetEmailBtn, Priority.ALWAYS);
        HBox.setHgrow(resendResetOtpButton, Priority.ALWAYS);

        VBox forgotStep2Form = new VBox(10,
                label("KHÔI PHỤC MẬT KHẨU · BƯỚC 2/3", "eyebrow"),
                resetOtpTargetLabel,
                label("Mã xác minh OTP (6 chữ số)", "field-caption"), resetOtpField,
                verifyResetOtpBtn,
                resetOtpActions);
        VBox.setMargin(verifyResetOtpBtn, new Insets(6, 0, 0, 0));

        resetVerifiedEmailBadge.getStyleClass().add("message-success");
        resetVerifiedEmailBadge.setWrapText(true);
        resetNewPassword.setPromptText("Mật khẩu mới (ít nhất 8 ký tự)");
        resetConfirmPassword.setPromptText("Nhập lại mật khẩu mới");
        resetConfirmPassword.setOnAction(event -> completePasswordResetStep());

        Button saveNewPasswordBtn = new Button("Đặt lại mật khẩu");
        saveNewPasswordBtn.setId("auth-reset-submit-button");
        saveNewPasswordBtn.getStyleClass().add("primary-button");
        saveNewPasswordBtn.setMaxWidth(Double.MAX_VALUE);
        saveNewPasswordBtn.setOnAction(event -> completePasswordResetStep());

        Button cancelResetBtn = new Button("← Quay lại đăng nhập");
        cancelResetBtn.getStyleClass().add("ghost-button");
        cancelResetBtn.setMaxWidth(Double.MAX_VALUE);
        cancelResetBtn.setOnAction(event -> showForm.accept(false));

        VBox forgotStep3Form = new VBox(10,
                label("KHÔI PHỤC MẬT KHẨU · BƯỚC 3/3", "eyebrow"),
                resetVerifiedEmailBadge,
                label("Mật khẩu mới", "field-caption"), resetNewPasswordInput,
                label("Nhập lại mật khẩu mới", "field-caption"), resetConfirmPasswordInput,
                saveNewPasswordBtn,
                cancelResetBtn);
        VBox.setMargin(saveNewPasswordBtn, new Insets(6, 0, 0, 0));

        // === ĐIỀU HƯỚNG GIỮA CÁC BƯỚC ===
        showForm = registering -> {
            if (closed || formHost.isDisabled()) {
                return;
            }
            stopResendCountdown();
            clearPasswords();
            otpField.clear();
            resetOtpField.clear();
            registerName.clear();
            pendingUsername = null;
            pendingEmail = null;
            verifiedToken = null;
            pendingResetEmail = null;
            verifiedResetToken = null;
            Parent nextForm = registering ? step1EmailForm : loginForm;
            boolean changed = !formHost.getChildren().contains(nextForm);
            formHost.getChildren().setAll(nextForm);
            title.setText(registering ? "Tạo tài khoản mới" : "Chào mừng trở lại");
            introduction.setText(registering
                    ? "Bước 1/3: Nhập tên đăng nhập và email của bạn để nhận mã OTP xác minh."
                    : "Đăng nhập để khám phá các phiên đấu giá.");
            message.setText("");
            if (changed) {
                animateFormChange(registering);
            }
            if (registering) {
                registerName.requestFocus();
            } else {
                loginName.requestFocus();
            }
        };

        showOtpStep = () -> {
            otpField.clear();
            otpTargetLabel.setText("Mã OTP gồm 6 chữ số đã được gửi tới " + pendingEmail
                    + " cho tài khoản @" + pendingUsername
                    + ". Vui lòng mở hộp thư (kể cả mục Spam/Thư rác) và nhập chính xác mã để tiếp tục tạo mật khẩu.");
            formHost.getChildren().setAll(step2OtpForm);
            title.setText("Nhập mã xác minh OTP");
            introduction.setText("Bước 2/3: Xác minh chính xác mã OTP trước khi tạo mật khẩu.");
            startResendCountdown(resendOtpButton, 30);
            otpField.requestFocus();
        };

        showPasswordSetupStep = () -> {
            stopResendCountdown();
            clearPasswords();
            verifiedEmailBadge.setText("✓ Đã xác minh: @" + pendingUsername + " · " + pendingEmail);
            formHost.getChildren().setAll(step3PasswordForm);
            title.setText("Tạo mật khẩu");
            introduction.setText("Bước 3/3: Đặt mật khẩu cho tài khoản @" + pendingUsername + " để hoàn tất đăng ký.");
            registerPassword.requestFocus();
        };

        showForgotStep1 = () -> {
            if (closed || formHost.isDisabled()) {
                return;
            }
            stopResendCountdown();
            clearPasswords();
            resetOtpField.clear();
            pendingResetEmail = null;
            verifiedResetToken = null;
            formHost.getChildren().setAll(forgotStep1Form);
            title.setText("Quên mật khẩu");
            introduction.setText("Bước 1/3: Nhập email đã đăng ký để nhận mã OTP khôi phục.");
            message.setText("");
            resetEmailField.requestFocus();
        };

        showForgotStep2 = () -> {
            resetOtpField.clear();
            resetOtpTargetLabel.setText("Mã OTP khôi phục đã được gửi tới " + pendingResetEmail
                    + ". Vui lòng kiểm tra hộp thư (kể cả Spam) và nhập chính xác 6 chữ số để đặt mật khẩu mới.");
            formHost.getChildren().setAll(forgotStep2Form);
            title.setText("Xác minh mã OTP");
            introduction.setText("Bước 2/3: Xác nhận OTP trước khi tạo mật khẩu mới.");
            startResendCountdown(resendResetOtpButton, 30);
            resetOtpField.requestFocus();
        };

        showForgotStep3 = () -> {
            stopResendCountdown();
            clearPasswords();
            resetVerifiedEmailBadge.setText("✓ Đã xác minh email: " + pendingResetEmail);
            formHost.getChildren().setAll(forgotStep3Form);
            title.setText("Đặt mật khẩu mới");
            introduction.setText("Bước 3/3: Nhập mật khẩu mới cho tài khoản của bạn.");
            resetNewPassword.requestFocus();
        };

        showForm.accept(false);
        message.setWrapText(true);
        message.getStyleClass().add("message");
        message.setMinHeight(28);
        message.textProperty().addListener((observable, before, text) -> {
            message.getStyleClass().removeAll("message-error", "message-success");
            if (text.startsWith("Đăng ký thành công") || text.startsWith("Xác minh mã OTP thành công")
                    || text.startsWith("Đã gửi mã") || text.startsWith("Đặt lại mật khẩu thành công")) {
                message.getStyleClass().add("message-success");
            } else if (!text.isEmpty() && !text.startsWith("Đang")) {
                message.getStyleClass().add("message-error");
            }
        });

        VBox card = new VBox(16, label("TÀI KHOẢN BIDION", "eyebrow"), title, introduction,
                formHost, message);
        card.getStyleClass().add("auth-card");
        card.setMinWidth(360);
        card.setPrefWidth(420);
        card.setMaxWidth(440);

        Label heroTitle = label("Find your\nnext skin.", "hero-title");
        heroTitle.setWrapText(true);
        heroTitle.setMaxWidth(600);
        Label description = label("Chọn skin bạn thích. Theo dõi phiên và đặt giá.", "hero-description");
        description.setWrapText(true);
        description.setMaxWidth(520);
        VBox hero = new VBox(18, label("BIDION / SKINS", "eyebrow"),
                heroTitle, description, skinShowcase);
        hero.getStyleClass().add("hero-panel");
        hero.setMinWidth(0);
        GridPane body = new GridPane();
        body.setHgap(36);
        body.setVgap(24);
        body.setAlignment(Pos.CENTER);
        body.setMaxWidth(1280);
        GridPane.setHgrow(hero, Priority.ALWAYS);
        GridPane.setFillHeight(card, false);
        GridPane.setValignment(card, VPos.CENTER);
        body.add(hero, 0, 0);
        body.add(card, 1, 0);
        body.widthProperty().addListener((observable, before, width) -> {
            boolean compact = width.doubleValue() < 950;
            GridPane.setColumnIndex(card, compact ? 0 : 1);
            GridPane.setRowIndex(card, compact ? 1 : 0);
            heroTitle.setStyle(compact ? "-fx-font-size: 30px;" : "");
            card.setMaxWidth(compact ? 600 : 440);
        });

        Button signIn = new Button("Đăng nhập");
        signIn.getStyleClass().add("ghost-button");
        signIn.setOnAction(event -> { showForm.accept(false); loginName.requestFocus(); });
        Button signUp = new Button("Tạo tài khoản  →");
        signUp.getStyleClass().add("primary-button");
        signUp.setOnAction(event -> { showForm.accept(true); registerName.requestFocus(); });
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox navigation = new HBox(12, AuctionTheme.brand(), spacer, AuctionTheme.themeToggle(), signIn, signUp);
        navigation.setAlignment(Pos.CENTER_LEFT);
        navigation.getStyleClass().add("navbar");
        view.getStyleClass().add("auth-page");
        view.setAlignment(Pos.TOP_CENTER);
        view.getChildren().addAll(navigation, body,
                label("BIDION · Đấu giá trực tuyến", "hero-footer"));
        scrollPane.setFitToWidth(true);
        scrollPane.getStyleClass().add("auth-scroll");
        AuctionTheme.apply(scrollPane);
    }

    public Parent getView() {
        return scrollPane;
    }

    private void animateFormChange(boolean registering) {
        if (formTransition != null) {
            formTransition.stop();
            formTransition = null;
        }
        formHost.setOpacity(1);
        formHost.setTranslateX(0);
        // The initial form is displayed immediately before the view is attached.
        if (formHost.getScene() == null) {
            return;
        }

        formHost.setOpacity(0);
        formHost.setTranslateX(registering ? 28 : -28);
        FadeTransition fade = new FadeTransition(Duration.millis(280), formHost);
        fade.setFromValue(0);
        fade.setToValue(1);
        fade.setInterpolator(Interpolator.EASE_OUT);
        TranslateTransition slide = new TranslateTransition(Duration.millis(320), formHost);
        slide.setFromX(formHost.getTranslateX());
        slide.setToX(0);
        slide.setInterpolator(Interpolator.EASE_OUT);
        formTransition = new ParallelTransition(fade, slide);
        formTransition.setOnFinished(event -> formTransition = null);
        formTransition.play();
    }

    /**
     * Hiển thị thông báo từ bên ngoài (ví dụ khi tài khoản bị Admin xóa vĩnh viễn
     * và đăng xuất bắt buộc).
     */
    public void showExternalNotice(String text) {
        if (!closed && text != null && !text.isBlank()) {
            message.setText(text);
        }
    }

    private void submitLogin() {
        if (closed || (pendingTask != null && pendingTask.isRunning())) {
            return;
        }
        String serverHost = targetEndpoint.host();
        int serverPort = targetEndpoint.port();
        String username = loginName.getText().trim();
        String password = loginPassword.getText();
        if (username.isEmpty() || password.isEmpty()) {
            message.setText("Vui lòng nhập tên đăng nhập và mật khẩu.");
            return;
        }
        setBusy(true);
        message.setText("Đang đăng nhập…");
        Task<SocketResponse> task = new Task<>() {
            @Override
            protected SocketResponse call() throws Exception {
                return service.login(serverHost, serverPort, username, password);
            }
        };
        pendingTask = task;
        task.setOnSucceeded(event -> {
            if (closed) {
                return;
            }
            setBusy(false);
            clearPasswords();
            ConnectionPreferences.save(targetEndpoint);
            var data = task.getValue().getData();
            String userId = data.get("userId") != null ? String.valueOf(data.get("userId")) : "";
            String role = data.get("role") != null ? String.valueOf(data.get("role")) : "BIDDER";
            onLogin.accept(new AuthenticatedSession(
                    userId,
                    String.valueOf(data.get("username")),
                    role,
                    serverHost, serverPort, service.getClient()));
            pendingTask = null;
        });
        task.setOnFailed(event -> {
            if (!closed) {
                setBusy(false);
                clearPasswords();
                message.setText("Không thành công: " + task.getException().getMessage());
                pendingTask = null;
            }
        });
        executor.execute(task);
    }

    /**
     * Bước 1: Nhập Tên đăng nhập & Email -> kiểm tra hợp lệ và gửi mã OTP 6 chữ số
     * tới đúng email đó.
     */
    private void requestRegistrationOtp() {
        if (closed || (pendingTask != null && pendingTask.isRunning())) {
            return;
        }
        String username = registerName.getText().trim();
        if (!username.matches("[A-Za-z0-9_]{3,32}")) {
            message.setText("Tên đăng nhập phải dài 3–32 ký tự (chỉ gồm chữ cái không dấu, số hoặc dấu _).");
            registerName.requestFocus();
            return;
        }
        if ("BIDION".equalsIgnoreCase(username)) {
            message.setText("Tên đăng nhập này được dành riêng cho Quản trị viên.");
            registerName.requestFocus();
            return;
        }
        String emailAddress = emailField.getText().trim();
        if (emailAddress.isEmpty() || !emailAddress.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
            message.setText("Vui lòng nhập địa chỉ email hợp lệ để nhận mã OTP.");
            emailField.requestFocus();
            return;
        }
        String serverHost = targetEndpoint.host();
        int serverPort = targetEndpoint.port();
        setBusy(true);
        message.setText("Đang gửi mã OTP đến " + emailAddress + "…");
        Task<SocketResponse> task = new Task<>() {
            @Override
            protected SocketResponse call() throws Exception {
                return service.requestRegisterOtp(serverHost, serverPort, username, emailAddress);
            }
        };
        pendingTask = task;
        task.setOnSucceeded(event -> {
            if (closed) {
                return;
            }
            setBusy(false);
            pendingUsername = username;
            pendingEmail = emailAddress;
            verifiedToken = null;
            showOtpStep.run();
            message.setText(task.getValue().getMessage());
            pendingTask = null;
        });
        task.setOnFailed(event -> {
            if (!closed) {
                setBusy(false);
                message.setText("Không thể gửi OTP: " + task.getException().getMessage());
                pendingTask = null;
            }
        });
        executor.execute(task);
    }

    private void resendRegistrationOtp() {
        if (closed || (pendingTask != null && pendingTask.isRunning()) || pendingEmail == null) {
            return;
        }
        String serverHost = targetEndpoint.host();
        int serverPort = targetEndpoint.port();
        setBusy(true);
        message.setText("Đang gửi lại mã OTP…");
        Task<SocketResponse> task = new Task<>() {
            @Override
            protected SocketResponse call() throws Exception {
                return service.requestRegisterOtp(serverHost, serverPort, pendingUsername, pendingEmail);
            }
        };
        pendingTask = task;
        task.setOnSucceeded(event -> {
            if (closed) {
                return;
            }
            setBusy(false);
            startResendCountdown(resendOtpButton, 30);
            message.setText(task.getValue().getMessage());
            pendingTask = null;
        });
        task.setOnFailed(event -> {
            if (!closed) {
                setBusy(false);
                message.setText("Gửi lại OTP thất bại: " + task.getException().getMessage());
                pendingTask = null;
            }
        });
        executor.execute(task);
    }

    /** Bước 2: Xác minh mã OTP đúng mới mở Bước 3 thiết lập mật khẩu. */
    private void verifyOtpStep() {
        if (closed || (pendingTask != null && pendingTask.isRunning()) || pendingEmail == null) {
            return;
        }
        String otpCode = otpField.getText().trim();
        if (!otpCode.matches("\\d{6}")) {
            message.setText("Vui lòng nhập chính xác mã OTP gồm 6 chữ số đã gửi về email.");
            return;
        }
        String serverHost = targetEndpoint.host();
        int serverPort = targetEndpoint.port();
        setBusy(true);
        message.setText("Đang xác minh mã OTP…");
        Task<SocketResponse> task = new Task<>() {
            @Override
            protected SocketResponse call() throws Exception {
                return service.verifyRegisterOtp(serverHost, serverPort, pendingEmail, otpCode);
            }
        };
        pendingTask = task;
        task.setOnSucceeded(event -> {
            if (closed) {
                return;
            }
            setBusy(false);
            Object tokenObj = task.getValue().getData().get("verificationToken");
            if (tokenObj == null || String.valueOf(tokenObj).isBlank()) {
                message.setText("Phản hồi xác minh OTP không hợp lệ. Vui lòng thử lại.");
                pendingTask = null;
                return;
            }
            verifiedToken = String.valueOf(tokenObj);
            showPasswordSetupStep.run();
            message.setText(task.getValue().getMessage());
            pendingTask = null;
        });
        task.setOnFailed(event -> {
            if (!closed) {
                setBusy(false);
                message.setText("Xác minh OTP thất bại: " + task.getException().getMessage());
                otpField.selectAll();
                otpField.requestFocus();
                pendingTask = null;
            }
        });
        executor.execute(task);
    }

    /** Bước 3: Tạo mật khẩu sau khi đã xác minh OTP để hoàn tất tạo tài khoản. */
    private void completeRegistrationStep() {
        if (closed || (pendingTask != null && pendingTask.isRunning())
                || pendingUsername == null || pendingEmail == null || verifiedToken == null) {
            return;
        }
        String username = pendingUsername;
        String password = registerPassword.getText();
        String confirm = confirmation.getText();
        if (password.isEmpty()) {
            message.setText("Vui lòng nhập mật khẩu mới.");
            return;
        }
        if (password.length() < 8 || password.length() > 128) {
            message.setText("Mật khẩu phải dài từ 8 đến 128 ký tự.");
            return;
        }
        if (!password.equals(confirm)) {
            message.setText("Mật khẩu xác nhận không trùng khớp.");
            return;
        }

        String serverHost = targetEndpoint.host();
        int serverPort = targetEndpoint.port();
        setBusy(true);
        message.setText("Đang tạo tài khoản…");
        Task<SocketResponse> task = new Task<>() {
            @Override
            protected SocketResponse call() throws Exception {
                return service.completeRegistration(serverHost, serverPort,
                        username, password, pendingEmail, verifiedToken);
            }
        };
        pendingTask = task;
        task.setOnSucceeded(event -> {
            if (closed) {
                return;
            }
            setBusy(false);
            ConnectionPreferences.save(targetEndpoint);
            loginName.setText(username);
            showForm.accept(false);
            message.setText("Đăng ký thành công! Bạn có thể đăng nhập bằng mật khẩu vừa tạo.");
            loginPassword.requestFocus();
            pendingTask = null;
        });
        task.setOnFailed(event -> {
            if (!closed) {
                setBusy(false);
                message.setText("Tạo tài khoản thất bại: " + task.getException().getMessage());
                pendingTask = null;
            }
        });
        executor.execute(task);
    }

    /** Quên mật khẩu - Bước 1: Nhập email và gửi mã OTP khôi phục. */
    private void requestPasswordResetOtp() {
        if (closed || (pendingTask != null && pendingTask.isRunning())) {
            return;
        }
        String emailAddress = resetEmailField.getText().trim();
        if (emailAddress.isEmpty() || !emailAddress.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
            message.setText("Vui lòng nhập địa chỉ email hợp lệ đã đăng ký tài khoản.");
            return;
        }
        String serverHost = targetEndpoint.host();
        int serverPort = targetEndpoint.port();
        setBusy(true);
        message.setText("Đang gửi mã OTP khôi phục tới " + emailAddress + "…");
        Task<SocketResponse> task = new Task<>() {
            @Override
            protected SocketResponse call() throws Exception {
                return service.requestPasswordResetOtp(serverHost, serverPort, emailAddress);
            }
        };
        pendingTask = task;
        task.setOnSucceeded(event -> {
            if (closed) {
                return;
            }
            setBusy(false);
            pendingResetEmail = emailAddress;
            verifiedResetToken = null;
            showForgotStep2.run();
            message.setText(task.getValue().getMessage());
            pendingTask = null;
        });
        task.setOnFailed(event -> {
            if (!closed) {
                setBusy(false);
                message.setText("Không thể gửi OTP: " + task.getException().getMessage());
                pendingTask = null;
            }
        });
        executor.execute(task);
    }

    private void resendPasswordResetOtp() {
        if (closed || (pendingTask != null && pendingTask.isRunning()) || pendingResetEmail == null) {
            return;
        }
        String serverHost = targetEndpoint.host();
        int serverPort = targetEndpoint.port();
        setBusy(true);
        message.setText("Đang gửi lại mã OTP khôi phục…");
        Task<SocketResponse> task = new Task<>() {
            @Override
            protected SocketResponse call() throws Exception {
                return service.requestPasswordResetOtp(serverHost, serverPort, pendingResetEmail);
            }
        };
        pendingTask = task;
        task.setOnSucceeded(event -> {
            if (closed) {
                return;
            }
            setBusy(false);
            startResendCountdown(resendResetOtpButton, 30);
            message.setText(task.getValue().getMessage());
            pendingTask = null;
        });
        task.setOnFailed(event -> {
            if (!closed) {
                setBusy(false);
                message.setText("Gửi lại OTP thất bại: " + task.getException().getMessage());
                pendingTask = null;
            }
        });
        executor.execute(task);
    }

    /** Quên mật khẩu - Bước 2: Xác minh mã OTP trước khi cho đặt mật khẩu mới. */
    private void verifyPasswordResetOtpStep() {
        if (closed || (pendingTask != null && pendingTask.isRunning()) || pendingResetEmail == null) {
            return;
        }
        String otpCode = resetOtpField.getText().trim();
        if (!otpCode.matches("\\d{6}")) {
            message.setText("Vui lòng nhập chính xác mã OTP gồm 6 chữ số đã gửi về email.");
            return;
        }
        String serverHost = targetEndpoint.host();
        int serverPort = targetEndpoint.port();
        setBusy(true);
        message.setText("Đang xác minh mã OTP…");
        Task<SocketResponse> task = new Task<>() {
            @Override
            protected SocketResponse call() throws Exception {
                return service.verifyPasswordResetOtp(serverHost, serverPort, pendingResetEmail, otpCode);
            }
        };
        pendingTask = task;
        task.setOnSucceeded(event -> {
            if (closed) {
                return;
            }
            setBusy(false);
            Object tokenObj = task.getValue().getData().get("resetToken");
            if (tokenObj == null || String.valueOf(tokenObj).isBlank()) {
                message.setText("Phản hồi xác minh OTP không hợp lệ. Vui lòng thử lại.");
                pendingTask = null;
                return;
            }
            verifiedResetToken = String.valueOf(tokenObj);
            showForgotStep3.run();
            message.setText(task.getValue().getMessage());
            pendingTask = null;
        });
        task.setOnFailed(event -> {
            if (!closed) {
                setBusy(false);
                message.setText("Xác minh OTP thất bại: " + task.getException().getMessage());
                resetOtpField.selectAll();
                resetOtpField.requestFocus();
                pendingTask = null;
            }
        });
        executor.execute(task);
    }

    /** Quên mật khẩu - Bước 3: Lưu mật khẩu mới sau khi đã xác minh OTP. */
    private void completePasswordResetStep() {
        if (closed || (pendingTask != null && pendingTask.isRunning())
                || pendingResetEmail == null || verifiedResetToken == null) {
            return;
        }
        String newPass = resetNewPassword.getText();
        String confirm = resetConfirmPassword.getText();
        if (newPass.length() < 8 || newPass.length() > 128) {
            message.setText("Mật khẩu mới phải dài từ 8 đến 128 ký tự.");
            return;
        }
        if (!newPass.equals(confirm)) {
            message.setText("Mật khẩu xác nhận không trùng khớp.");
            return;
        }
        String serverHost = targetEndpoint.host();
        int serverPort = targetEndpoint.port();
        setBusy(true);
        message.setText("Đang cập nhật mật khẩu mới…");
        Task<SocketResponse> task = new Task<>() {
            @Override
            protected SocketResponse call() throws Exception {
                return service.resetPassword(serverHost, serverPort, pendingResetEmail, verifiedResetToken, newPass);
            }
        };
        pendingTask = task;
        task.setOnSucceeded(event -> {
            if (closed) {
                return;
            }
            setBusy(false);
            Object usernameObj = task.getValue().getData().get("username");
            showForm.accept(false);
            if (usernameObj != null && !String.valueOf(usernameObj).isBlank()) {
                loginName.setText(String.valueOf(usernameObj));
            }
            message.setText("Đặt lại mật khẩu thành công! Bạn có thể đăng nhập bằng mật khẩu mới.");
            loginPassword.requestFocus();
            pendingTask = null;
        });
        task.setOnFailed(event -> {
            if (!closed) {
                setBusy(false);
                message.setText("Đặt lại mật khẩu thất bại: " + task.getException().getMessage());
                pendingTask = null;
            }
        });
        executor.execute(task);
    }

    private void startResendCountdown(Button targetButton, int seconds) {
        stopResendCountdown();
        activeResendButton = targetButton;
        resendRemainingSeconds = seconds;
        targetButton.setDisable(true);
        targetButton.setText("Gửi lại (" + resendRemainingSeconds + "s)");
        resendCountdown = new Timeline(new KeyFrame(Duration.seconds(1), e -> {
            resendRemainingSeconds--;
            if (resendRemainingSeconds <= 0) {
                stopResendCountdown();
            } else {
                targetButton.setText("Gửi lại (" + resendRemainingSeconds + "s)");
            }
        }));
        resendCountdown.setCycleCount(seconds);
        resendCountdown.play();
    }

    private void stopResendCountdown() {
        if (resendCountdown != null) {
            resendCountdown.stop();
            resendCountdown = null;
        }
        if (activeResendButton != null) {
            activeResendButton.setDisable(false);
            activeResendButton.setText("Gửi lại mã OTP");
            activeResendButton = null;
        } else {
            resendOtpButton.setDisable(false);
            resendOtpButton.setText("Gửi lại mã OTP");
            resendResetOtpButton.setDisable(false);
            resendResetOtpButton.setText("Gửi lại mã OTP");
        }
    }

    private void setBusy(boolean busy) {
        formHost.setDisable(busy);
    }

    private void clearPasswords() {
        loginPasswordInput.conceal();
        registerPasswordInput.conceal();
        confirmationInput.conceal();
        resetNewPasswordInput.conceal();
        resetConfirmPasswordInput.conceal();
        loginPassword.clear();
        registerPassword.clear();
        confirmation.clear();
        resetNewPassword.clear();
        resetConfirmPassword.clear();
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (formTransition != null) {
            formTransition.stop();
            formTransition = null;
        }
        stopResendCountdown();
        skinShowcase.close();
        clearPasswords();
        pendingEmail = null;
        verifiedToken = null;
        pendingResetEmail = null;
        verifiedResetToken = null;
        if (pendingTask != null) {
            pendingTask.cancel(true);
        }
        // Đóng kết nối ở luồng nền để thoát màn hình không phải chờ mạng.
        executor.execute(service::close);
        executor.shutdown();
    }
}
