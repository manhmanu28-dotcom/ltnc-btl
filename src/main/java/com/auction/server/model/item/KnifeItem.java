package com.auction.server.model.item;

/**
 * KnifeItem: Nhóm Dao trong CS2 (Karambit, Butterfly Knife, M9 Bayonet...).
 */
public class KnifeItem extends Item {
    private final String knifeType;
    private final String wearCondition;

    public KnifeItem(String id, String title, String description, double startingPrice,
                     String knifeType, String wearCondition) {
        super(id, title, description, startingPrice);
        this.knifeType = (knifeType != null && !knifeType.trim().isEmpty())
                ? knifeType.trim() : "Knife";
        this.wearCondition = (wearCondition != null && !wearCondition.trim().isEmpty())
                ? wearCondition.trim() : "Factory New (FN)";
    }

    @Override
    public String getCategoryCode() {
        return "KNIFE";
    }

    @Override
    public String getGroupDisplayName() {
        return "Knives";
    }

    @Override
    public String getSpecificDetails() {
        return String.format("Nhóm: Dao (%s) | Độ hao mòn: %s", knifeType, wearCondition);
    }

    public String getKnifeType() {
        return knifeType;
    }

    public String getWearCondition() {
        return wearCondition;
    }
}
