package com.auction.server.model.item;

/**
 * KnifeItem: Nhóm Dao cận chiến hạng Đặc biệt hiếm (★) trong CS2 (Karambit, Butterfly Knife, M9 Bayonet...).
 */
public class KnifeItem extends Item {
    private final String knifeType;
    private final String wearCondition;
    private final int patternIndex;

    public KnifeItem(String id, String title, String description, double startingPrice,
                     String knifeType, String wearCondition, int patternIndex) {
        super(id, title, description, startingPrice);
        if (patternIndex < 0 || patternIndex > 1000) {
            throw new IllegalArgumentException("Chỉ số Pattern Index của Dao CS2 phải nằm trong khoảng 0 đến 1000!");
        }
        this.knifeType = (knifeType != null && !knifeType.trim().isEmpty())
                ? knifeType.trim() : "Knife";
        this.wearCondition = (wearCondition != null && !wearCondition.trim().isEmpty())
                ? wearCondition.trim() : "Factory New (FN)";
        this.patternIndex = patternIndex;
    }

    @Override
    public String getCategoryCode() {
        return "KNIFE";
    }

    @Override
    public double calculateInspectionFee(double tradePrice) {
        validateTradePrice(tradePrice);
        // Dao hiếm ★ cần giám định Pattern Index / Fade / Doppler chuyên sâu: 100.000đ + 2.5% giá trị giao dịch
        return 100_000 + (tradePrice * 0.025);
    }

    @Override
    public String getSpecificDetails() {
        return String.format("Nhóm: Dao hiếm ★ (%s) | Độ hao mòn: %s | Pattern: #%d",
                knifeType, wearCondition, patternIndex);
    }

    public String getKnifeType() {
        return knifeType;
    }

    public String getWearCondition() {
        return wearCondition;
    }

    public int getPatternIndex() {
        return patternIndex;
    }
}
