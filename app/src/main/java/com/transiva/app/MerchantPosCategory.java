package com.transiva.app;

import org.json.JSONObject;

final class MerchantPosCategory {
    static final String[] CODES = {"", "food", "fashion", "beauty", "retail", "elektronik", "otomotif", "atk", "sport", "kesehatan"};
    static final String[] LABELS = {"Belum dikategorikan", "Makanan & Minuman", "Fashion", "Beauty", "Retail",
            "Elektronik", "Otomotif", "ATK", "Sport", "Kesehatan"};

    private MerchantPosCategory() {}

    static int index(String code) {
        for (int i = 1; i < CODES.length; i++) if (CODES[i].equals(code)) return i;
        return 0;
    }

    static String code(JSONObject product) {
        if (product.optString("id").startsWith("menu:")) return "food";
        return CODES[index(product.optString("transivaCategory"))];
    }

    static String label(JSONObject product) {
        return LABELS[index(code(product))];
    }
}
