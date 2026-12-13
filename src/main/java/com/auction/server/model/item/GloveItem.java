package com.auction.server.model.item;

/**
 * GloveItem: Nhóm Găng tay hạng Đặc biệt hiếm (★) trong CS2 (Sport Gloves, Specialist Gloves...).
 */
public class GloveItem extends Item {
    private final String gloveSeries;
    private final String wearCondition;

    public GloveItem(String id, String title, String description, double startingPrice,
                     String gloveSeries, String wearCondition) {
        super(id, title, description, startingPrice);
        this.gloveSeries = (gloveSeries != null && !gloveSeries.trim().isEmpty())
                ? gloveSeries.trim() : "Gloves";
        this.wearCondition = (wearCondition != null && !wearCondition.trim().isEmpty())
                ? wearCondition.trim() : "Minimal Wear (MW)";
    }

    @Override
    public String getCategoryCode() {
        return "GLOVE";
    }

    @Override
    public double calculateInspectionFee(double tradePrice) {
        validateTradePrice(tradePrice);
        // Găng tay hiếm ★ cần kiểm định độ sờn bề mặt & bảo hiểm ký quỹ: 80.000đ + 2.0% giá trị giao dịch
        return 80_000 + (tradePrice * 0.02);
    }

    @Override
    public String getSpecificDetails() {
        return String.format("Nhóm: Găng tay hiếm ★ (%s) | Độ hao mòn: %s", gloveSeries, wearCondition);
    }

    public String getGloveSeries() {
        return gloveSeries;
    }

    public String getWearCondition() {
        return wearCondition;
    }
}
