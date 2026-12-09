package com.auction.client.ui;

import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Tooltip;
import javafx.util.StringConverter;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Tiện ích dùng chung cho biểu đồ diễn biến giá theo thời gian thực (trục X là timestamp).
 */
public final class PriceChartSupport {

    public static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");
    public static final DateTimeFormatter DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("dd/MM HH:mm");

    private PriceChartSupport() {
    }

    /** Trục thời gian dựa trên offset (giây) so với mốc bắt đầu, hiển thị nhãn HH:mm:ss. */
    public static final class TimeAxis {
        private final NumberAxis axis;
        private final AtomicReference<LocalDateTime> baseTime = new AtomicReference<>(LocalDateTime.now());
        private final AtomicBoolean multiDay = new AtomicBoolean(false);

        private TimeAxis(NumberAxis axis) {
            this.axis = axis;
        }

        public NumberAxis axis() {
            return axis;
        }

        public void reset(LocalDateTime base, boolean spanMultiDay) {
            baseTime.set(base != null ? base : LocalDateTime.now());
            multiDay.set(spanMultiDay);
        }

        public double offsetSeconds(LocalDateTime timestamp) {
            return PriceChartSupport.offsetSeconds(baseTime.get(), timestamp);
        }
    }

    public static TimeAxis createTimeAxis() {
        NumberAxis axis = new NumberAxis();
        axis.setLabel("Thời gian (HH:mm:ss)");
        axis.setAutoRanging(true);
        axis.setForceZeroInRange(false);
        axis.setMinorTickVisible(false);

        TimeAxis handle = new TimeAxis(axis);
        axis.setTickLabelFormatter(new StringConverter<>() {
            @Override
            public String toString(Number value) {
                if (value == null || !Double.isFinite(value.doubleValue())) {
                    return "";
                }
                return formatOffset(handle.baseTime.get(), value.doubleValue(), handle.multiDay.get());
            }

            @Override
            public Number fromString(String string) {
                return 0;
            }
        });
        return handle;
    }

    public static double offsetSeconds(LocalDateTime base, LocalDateTime timestamp) {
        if (base == null || timestamp == null) {
            return 0.0;
        }
        return Duration.between(base, timestamp).toMillis() / 1000.0;
    }

    public static String formatOffset(LocalDateTime base, double offsetSeconds, boolean multiDay) {
        if (base == null || !Double.isFinite(offsetSeconds)) {
            return "";
        }
        LocalDateTime pointTime = base.plus(Duration.ofMillis(Math.round(offsetSeconds * 1000.0)));
        return pointTime.format(multiDay ? DATE_TIME_FORMAT : TIME_FORMAT);
    }

    public static XYChart.Data<Number, Number> createPoint(double offsetSeconds, double amountVnd, String tooltipText) {
        XYChart.Data<Number, Number> point = new XYChart.Data<>(offsetSeconds, amountVnd / 1_000_000.0);
        if (tooltipText != null && !tooltipText.isBlank()) {
            point.nodeProperty().addListener((observable, before, node) -> {
                if (node != null) {
                    Tooltip.install(node, new Tooltip(tooltipText));
                }
            });
        }
        return point;
    }
}
