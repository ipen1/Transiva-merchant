package com.transiva.app;

import android.view.Gravity;
import java.util.Locale;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

final class MerchantIncomingOrderCard {
    interface Decision {
        void submit(String status,String reason);
    }

    private MerchantIncomingOrderCard() {}

    static LinearLayout build(MerchantBaseActivity a,JSONObject order,boolean enabled,Decision decision,Runnable expiredRefresh) {
        MerchantOrderCardUi ui = new MerchantOrderCardUi(a);
        LinearLayout card = ui.card(false);
        String display = a.s(order, "order_id", "id");
        String id = a.s(order, "id", "order_numeric_id", "order_db_id", "order_id");
        String suffix = display.length() > 8 ? display.substring(display.length() - 8) : display;
        ui.header(card, display.startsWith("FGS-") ? "Pesanan gabungan baru" : "Pesanan baru", a.s(order, "restaurant_name"),
                a.s(order, "customer_name", "customer_username"), suffix, display, true);
        boolean hasItems = addItems(a, card, order, false);
        addCustomerNote(a, card, a.s(order, "customer_note"));
        ui.divider(card, 6);
        MerchantOrderFinanceView.attach(a, card, order);
        ui.divider(card, 6);
        MerchantCountdownView timer = addTimer(a, card, order);
        boolean canRespond = enabled && hasItems && !expired(order);
        Button accept = ui.action("✓  Terima pesanan", true, false);
        Button reject = ui.action("Tolak", false, true);
        accept.setEnabled(canRespond);
        reject.setEnabled(canRespond);
        timer.onComplete(() -> {
            accept.setEnabled(false);
            reject.setEnabled(false);
            expiredRefresh.run();
        });
        accept.setOnClickListener(v -> decision.submit("merchant_accepted", ""));
        reject.setOnClickListener(v -> showReject(a, reason -> decision.submit("merchant_rejected", reason)));
        card.addView(ui.decisions(accept, reject));
        String driver = a.s(order, "driver_name", "driver");
        if (!driver.isEmpty()) MerchantDriverCommunication.attach(a, card, order, id, display, driver, false);
        return card;
    }

    static boolean addItems(MerchantBaseActivity a, LinearLayout card, JSONObject order, boolean showDiscount) {
        MerchantOrderCardUi ui = new MerchantOrderCardUi(a);
        JSONArray items = order.optJSONArray("items");
        int shown = 0;
        if (items != null) for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            if (shown++ > 0) ui.divider(card, 7);
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.TOP);
            int qty = Math.max(1, item.optInt("qty", item.optInt("quantity", 1)));
            TextView quantity = ui.label(qty + "×", 16, a.NAVY, true);
            quantity.setGravity(Gravity.CENTER);
            quantity.setMinimumHeight(a.dp(40));
            quantity.setMinimumWidth(a.dp(42));
            quantity.setPadding(a.dp(4), a.dp(5), a.dp(4), a.dp(5));
            quantity.setBackground(a.round(MerchantAppSettings.isDarkMode(a) ? 0xff23415f : 0xffe1efff, a.dp(8)));
            quantity.setContentDescription(qty + " porsi");
            row.addView(quantity);
            LinearLayout content = ui.column();
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            params.setMarginStart(a.dp(9));
            row.addView(content, params);
            String name = a.s(item, "name", "menu_name", "food_name", "item_name");
            content.addView(ui.label(name.isEmpty() ? "Menu" : name, 19, a.NAVY, true));

            JSONArray options = item.optJSONArray("selected_options");
            boolean shownChoice = false;
            if (options != null) for (int j = 0; j < options.length(); j++) {
                JSONObject option = options.optJSONObject(j);
                String value = a.s(option, "name");
                if (value.isEmpty()) continue;
                String label = a.s(option, "label");
                boolean topping = a.s(option, "type").toLowerCase(Locale.ROOT).contains("topping")
                        || label.toLowerCase(Locale.ROOT).contains("topping");
                ui.choice(content, topping ? "Topping yang dipilih" : label.isEmpty() ? "Pilihan menu" : label, Character.toTitleCase(value.charAt(0)) + value.substring(1));
                shownChoice = true;
            }
            String legacy = a.s(item, "variant", "variant_name", "option", "options");
            if (!shownChoice && !legacy.isEmpty()) ui.choice(content, "Pilihan menu", legacy);
            if (showDiscount) {
                long merchantBase = item.optLong("merchant_price", item.optLong("original_price", 0));
                double discount = Math.max(0d, item.optDouble("discount_percent", 0d));
                if (discount > 0 && item.optLong("original_price", merchantBase) > merchantBase) {
                    String percent = discount == Math.rint(discount) ? String.valueOf((int) discount) : String.valueOf(discount);
                    content.addView(ui.label("Diskon merchant " + percent + "% · Harga bersih dasar "
                            + a.rupiah(merchantBase), 12, a.TEXT, true));
                }
            }
            addNote(a, content, "Catatan menu", a.s(item, "note", "notes", "item_note", "catatan"));
            card.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        if (shown == 0) {
            card.addView(ui.label("Rincian menu belum tersedia. Coba perbarui pesanan.", 13, a.TEXT, false));
        }
        return shown > 0;
    }

    static void addCustomerNote(MerchantBaseActivity a, LinearLayout card, String note) {
        addNote(a, card, "Catatan pelanggan", note);
    }

    private static void addNote(MerchantBaseActivity a, LinearLayout card, String title, String note) {
        if (note.isEmpty()) return;
        MerchantOrderCardUi ui = new MerchantOrderCardUi(a);
        TextView text = ui.label(title + " · " + note, 13, a.TEXT, false);
        text.setPadding(0, a.dp(6), 0, a.dp(2));
        card.addView(text);
    }


    static void showReject(MerchantBaseActivity a,java.util.function.Consumer<String> decision) {
        String[] reasons={"Menu habis","Restoran terlalu ramai","Restoran akan segera tutup","Pesanan tidak dapat dibuat","Lainnya"};
        PremiumDialogs.builder(a).setTitle("Alasan tolak pesanan")
                .setItems(reasons,(dialog,which)->{
                    if (which<reasons.length-1) {
                        PremiumDialogs.builder(a).setTitle("Tolak pesanan?")
                                .setMessage(reasons[which]).setNegativeButton("Kembali",null)
                                .setPositiveButton("Tolak pesanan",(d,w)->decision.accept(reasons[which])).show();
                        return;
                    }
                    android.widget.EditText field=new android.widget.EditText(a);
                    field.setHint("Tulis alasan penolakan");
                    field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(250)});
                    android.app.AlertDialog custom=PremiumDialogs.builder(a).setTitle("Alasan penolakan")
                            .setView(field).setNegativeButton("Kembali",null)
                            .setPositiveButton("Tolak pesanan",null).create();
                    custom.setOnShowListener(d->{
                        PremiumDialogs.applyPremiumStyle(custom);
                        custom.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                            String text=field.getText().toString().trim();
                            if (text.isEmpty()) field.setError("Isi alasan penolakan.");
                            else { custom.dismiss(); decision.accept(text); }
                        });
                    });
                    custom.show();
                }).setNegativeButton("Kembali",null).show();
    }

    private static long deadline(JSONObject order) {
        long created=order.optLong("merchant_response_epoch")*1000L;
        if (created<=0) created=MerchantServerClock.createdAt(order);
        return created>0?created+300000L:0;
    }

    static boolean expired(JSONObject order) {
        long until=deadline(order);
        return until>0 && MerchantServerClock.now()>=until;
    }

    static MerchantCountdownView addTimer(MerchantBaseActivity a, LinearLayout box, JSONObject order) {
        MerchantOrderCardUi ui = new MerchantOrderCardUi(a);
        MerchantCountdownView timer = new MerchantCountdownView(a, deadline(order), 300000L,
                "Sisa konfirmasi", "Waktu konfirmasi habis", true);
        timer.setTextSize(16);
        timer.setIncludeFontPadding(false);
        timer.setGravity(Gravity.CENTER);
        timer.setPadding(a.dp(8), a.dp(4), a.dp(8), a.dp(4));
        timer.setBackground(a.round(MerchantAppSettings.isDarkMode(a) ? 0xff223a57 : 0xffe3efff, a.dp(9)));
        TextView caption = ui.accessoryLabel("Sisa konfirmasi", 14, a.TEXT, false, R.drawable.ic_merchant_activity);
        android.widget.FrameLayout badge = new android.widget.FrameLayout(a);
        timer.setMinimumWidth(a.dp(68));
        badge.addView(timer, new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.END));
        LinearLayout row = ui.pair(caption, badge, 1.7f, 1f, 220);
        row.setGravity(Gravity.CENTER_VERTICAL);
        box.addView(row);
        ui.divider(box, 6);
        return timer;
    }
}
