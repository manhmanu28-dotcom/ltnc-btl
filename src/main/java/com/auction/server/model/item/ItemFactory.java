package com.auction.server.model.item;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * ItemFactory: Factory Method + EnumMap Registry Pattern khởi tạo các lớp vật phẩm CS2 kế thừa {@link Item}.
 * Tuân thủ Open/Closed Principle (OCP) và hỗ trợ tự động phân loại tương thích ngược cho cả dữ liệu CSDL cũ.
 */
public final class ItemFactory {

    public enum ItemType {
        RIFLE,
        PISTOL,
        KNIFE,
        GLOVE
    }

    @FunctionalInterface
    public interface ItemCreator {
        Item create(String id, String title, String description, double startingPrice, Map<String, Object> attrs);
    }

    private static final Map<ItemType, ItemCreator> CREATORS = new EnumMap<>(ItemType.class);

    static {
        registerCreator(ItemType.RIFLE, (id, title, desc, price, attrs) -> new RifleItem(
                id,
                title,
                desc,
                price,
                parseString(attrs.get("weaponModel"), extractModelFromTitle(title, "Rifle")),
                parseString(attrs.get("wearCondition"), extractWearFromDescription(desc, "Field-Tested (FT)")),
                parseBoolean(attrs.get("statTrak"), title != null && title.contains("StatTrak"))
        ));

        registerCreator(ItemType.PISTOL, (id, title, desc, price, attrs) -> new PistolItem(
                id,
                title,
                desc,
                price,
                parseString(attrs.get("weaponModel"), extractModelFromTitle(title, "Pistol")),
                parseString(attrs.get("wearCondition"), extractWearFromDescription(desc, "Field-Tested (FT)"))
        ));

        registerCreator(ItemType.KNIFE, (id, title, desc, price, attrs) -> new KnifeItem(
                id,
                title,
                desc,
                price,
                parseString(attrs.get("knifeType"), extractModelFromTitle(title, "Knife")),
                parseString(attrs.get("wearCondition"), extractWearFromDescription(desc, "Factory New (FN)")),
                parseInt(attrs.get("patternIndex"), 0)
        ));

        registerCreator(ItemType.GLOVE, (id, title, desc, price, attrs) -> new GloveItem(
                id,
                title,
                desc,
                price,
                parseString(attrs.get("gloveSeries"), extractModelFromTitle(title, "Gloves")),
                parseString(attrs.get("wearCondition"), extractWearFromDescription(desc, "Minimal Wear (MW)"))
        ));
    }

    private ItemFactory() {
    }

    public static void registerCreator(ItemType type, ItemCreator creator) {
        if (type == null || creator == null) {
            throw new IllegalArgumentException("ItemType và ItemCreator không được null!");
        }
        CREATORS.put(type, creator);
    }

    public static Item createItem(ItemType type,
                                  String id,
                                  String title,
                                  String description,
                                  double startingPrice,
                                  Map<String, Object> extraAttributes) {
        if (type == null) {
            throw new IllegalArgumentException("Loại sản phẩm CS2 (ItemType) không được null!");
        }
        ItemCreator creator = CREATORS.get(type);
        if (creator == null) {
            throw new IllegalArgumentException("Chưa đăng ký bộ khởi tạo cho loại sản phẩm: " + type);
        }
        Map<String, Object> safeAttrs = (extraAttributes != null) ? extraAttributes : Collections.emptyMap();
        return creator.create(id, title, description, startingPrice, safeAttrs);
    }

    /**
     * Nhận diện chính xác {@link ItemType} từ mã danh mục hoặc tự suy luận từ tên/mô tả skin
     * (đảm bảo tương thích ngược 100% với các bản ghi cũ lưu 'ART', 'ELECTRONICS', 'OTHER' trên CSDL).
     */
    public static ItemType resolveType(String rawCategory, String title, String description) {
        if (rawCategory != null && !rawCategory.isBlank()) {
            String normalized = rawCategory.trim().toUpperCase(Locale.ROOT);
            switch (normalized) {
                case "RIFLE", "RIFLES" -> {
                    return ItemType.RIFLE;
                }
                case "PISTOL", "PISTOLS" -> {
                    return ItemType.PISTOL;
                }
                case "KNIFE", "KNIVES" -> {
                    return ItemType.KNIFE;
                }
                case "GLOVE", "GLOVES" -> {
                    return ItemType.GLOVE;
                }
                default -> {
                    // Bản ghi cũ ('ART', 'ELECTRONICS', 'OTHER'...) -> phân loại thông minh từ tên & mô tả skin
                }
            }
        }

        String combined = ((title != null ? title : "") + " " + (description != null ? description : ""))
                .toLowerCase(Locale.ROOT);
        if (combined.contains("gloves") || combined.contains("glove") || combined.contains("hand wraps")) {
            return ItemType.GLOVE;
        }
        if (combined.contains("knives") || combined.contains("knife") || combined.contains("karambit")
                || combined.contains("bayonet") || combined.contains("shadow daggers")) {
            return ItemType.KNIFE;
        }
        if (combined.contains("pistols") || combined.contains("pistol")
                || combined.contains("usp-s") || combined.contains("glock-18")
                || combined.contains("desert eagle") || combined.contains("p250")
                || combined.contains("p2000") || combined.contains("five-seven")
                || combined.contains("cz75") || combined.contains("r8 revolver")
                || combined.contains("dual berettas") || combined.contains("tec-9")) {
            return ItemType.PISTOL;
        }
        return ItemType.RIFLE;
    }

    private static String extractModelFromTitle(String title, String defaultValue) {
        if (title == null || title.isBlank()) {
            return defaultValue;
        }
        String cleaned = title.replace("★", "").replace("StatTrak™", "").trim();
        int pipeIdx = cleaned.indexOf('|');
        String left = (pipeIdx > 0 ? cleaned.substring(0, pipeIdx) : cleaned).trim();
        return left.isEmpty() ? defaultValue : left;
    }

    private static String extractWearFromDescription(String description, String defaultValue) {
        if (description == null || description.isBlank()) {
            return defaultValue;
        }
        String marker = "Độ hao mòn:";
        int idx = description.indexOf(marker);
        if (idx >= 0) {
            String rest = description.substring(idx + marker.length()).trim();
            int newline = rest.indexOf('\n');
            String line = (newline >= 0 ? rest.substring(0, newline) : rest).trim();
            if (!line.isEmpty()) {
                return line;
            }
        }
        return defaultValue;
    }

    private static int parseInt(Object val, int defaultValue) {
        if (val instanceof Number number) {
            return number.intValue();
        }
        if (val instanceof String str) {
            try {
                return Integer.parseInt(str.trim());
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    private static String parseString(Object val, String defaultValue) {
        if (val == null) {
            return defaultValue;
        }
        String str = val.toString().trim();
        return str.isEmpty() ? defaultValue : str;
    }

    private static boolean parseBoolean(Object val, boolean defaultValue) {
        if (val instanceof Boolean bool) {
            return bool;
        }
        if (val instanceof String str) {
            return Boolean.parseBoolean(str.trim());
        }
        return defaultValue;
    }
}
