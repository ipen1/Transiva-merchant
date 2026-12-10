package com.transiva.app;

import org.json.JSONObject;

final class MerchantCategory {
    static final String[] CODES = {"food", "barber", "shop"};
    static final String[] LABELS = {"Food · Makanan dan minuman", "Barber · Barbershop panggilan",
            "Shop · Produk dan kebutuhan harian"};
    private static final String URL = MerchantBaseActivity.BASE + "merchant_account_category.php";
    private final MerchantBaseActivity host;
    private final java.util.function.Consumer<String> listener;
    private boolean reading, saving;
    private String current = "";

    MerchantCategory(MerchantBaseActivity host, java.util.function.Consumer<String> listener) {
        this.host = host;
        this.listener = listener;
    }

    static int index(String category) {
        for (int i = 0; i < CODES.length; i++) if (CODES[i].equals(category)) return i;
        return -1;
    }

    static String label(String category) {
        int index = index(category);
        return index < 0 ? "Belum ditetapkan" : LABELS[index];
    }

    void read() {
        if (reading || saving) return;
        reading = true;
        if (MerchantNetworkExecutor.executeRead(host, "merchant-category", () -> {
            try {
                JSONObject result = new JSONObject(host.get(URL));
                host.runOnUiThread(() -> {
                    reading = false;
                    if (active() && result.optBoolean("success")) receive(result);
                });
            } catch (Exception unavailable) {
                host.runOnUiThread(() -> reading = false);
            }
        }) == null) reading = false;
    }

    void choose() {
        if (host.isStaff() || saving) return;
        PremiumDialogs.builder(host).setTitle("Tetapkan kategori akun")
                .setSingleChoiceItems(LABELS, index(current), (dialog, which) -> {
                    dialog.dismiss();
                    if (!CODES[which].equals(current)) save(CODES[which]);
                }).setNegativeButton("Batal", null).show();
    }

    private void save(String category) {
        saving = true;
        boolean queued = MerchantNetworkExecutor.executeWrite("merchant-category", () -> {
            try {
                JSONObject result = new JSONObject(host.postJson(URL, new JSONObject().put("account_category", category)));
                host.runOnUiThread(() -> {
                    if (!active()) return;
                    saving = false;
                    if (result.optBoolean("success")) receive(result);
                    else host.toast(result.optString("message", "Kategori belum disimpan."));
                });
            } catch (Exception unavailable) {
                host.runOnUiThread(() -> {
                    saving = false;
                    if (active()) host.toast("Kategori belum dapat disimpan. Coba lagi.");
                });
            }
        });
        if (!queued) {
            saving = false;
            host.toast("Sistem sedang sibuk. Coba lagi.");
        }
    }

    private void receive(JSONObject result) {
        String category = result.optString("account_category", "");
        current = index(category) < 0 ? "" : category;
        listener.accept(current);
    }

    private boolean active() {
        return !host.isFinishing() && !host.isDestroyed() && host.screenToken().equals(host.sessionManager.getToken());
    }
}
