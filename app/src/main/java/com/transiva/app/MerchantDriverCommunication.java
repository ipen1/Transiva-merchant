package com.transiva.app;

import android.app.Activity;
import android.content.Intent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;

/** Single stable entry point for Merchant <-> Driver communication. */
public final class MerchantDriverCommunication {
    private MerchantDriverCommunication() {}

    public static void attach(MerchantBaseActivity a, LinearLayout box, JSONObject order,
                              String actionId, String displayId, String driverName, boolean includeVehicle) {
        MerchantOrderCardUi ui = new MerchantOrderCardUi(a);
        ui.divider(box, 8);
        LinearLayout identity = ui.column();
        identity.addView(ui.label("Driver · " + driverName, 13, a.NAVY, true));
        if (includeVehicle) {
            String vehicle = a.s(order, "driver_vehicle_model");
            String type = a.s(order, "driver_vehicle_type");
            if (vehicle.isEmpty()) {
                if ("car".equalsIgnoreCase(type)) vehicle = "Mobil";
                else if ("bike".equalsIgnoreCase(type) || "motor".equalsIgnoreCase(type)) vehicle = "Motor";
            }
            String plate = a.s(order, "driver_plate");
            String vehicleLine = vehicle.isEmpty() ? plate : plate.isEmpty() ? vehicle : vehicle + " · " + plate;
            if (!vehicleLine.isEmpty()) {
                TextView description = ui.label(vehicleLine, 11, a.TEXT, false);
                description.setPadding(0, a.dp(3), 0, 0);
                identity.addView(description);
            }
        }
        Button chat = ui.action("Pesan", false, false);
        Button call = ui.action("Panggil", false, false);
        MerchantPremiumUi palette = new MerchantPremiumUi(a);
        chat.setCompoundDrawablesRelative(palette.iconDrawable(R.drawable.ic_merchant_reviews, palette.accent(), 16), null, null, null);
        call.setCompoundDrawablesRelative(palette.iconDrawable(R.drawable.ic_merchant_phone, palette.accent(), 16), null, null, null);
        for (Button button : new Button[]{chat, call}) {
            button.setTextSize(12);
            button.setPadding(a.dp(6), a.dp(5), a.dp(6), a.dp(5));
            button.setCompoundDrawablePadding(a.dp(4));
        }
        LinearLayout contacts = ui.pair(chat, call, 1f, 1f, 153);
        box.addView(ui.pair(identity, contacts, 1f, 1.16f, 309));

        chat.setOnClickListener(v -> {
            Intent i = new Intent(a, MerchantDriverChatActivity.class);
            i.putExtra("order_id", displayId);
            i.putExtra("order_db_id", actionId);
            i.putExtra("driver_name", driverName);
            if (order.optInt("restaurant_id") > 0) i.putExtra(MerchantBaseActivity.EXTRA_BRANCH, order.optString("restaurant_id"));
            a.startActivity(i);
        });
        call.setOnClickListener(v -> chooseCall(a, displayId, actionId, driverName));
    }

    static void chooseCall(Activity activity, String orderId, String orderDbId, String driverName) {
        String id = CallPeerIdentity.first(orderId, orderDbId);
        if (id.isEmpty()) return;
        PremiumDialogs.builder(activity)
                .setTitle("Panggil Driver")
                .setItems(new String[]{"Panggilan suara", "Panggilan video"}, (dialog, choice) -> {
                    Intent call = new Intent(activity, WebRtcCallActivity.class)
                            .putExtra("order_id", id)
                            .putExtra("order_db_id", orderDbId != null && orderDbId.matches("[0-9]+") ? orderDbId : "")
                            .putExtra("source", "orders")
                            .putExtra("peer_name", driverName)
                            .putExtra("call_type", choice == 0 ? "audio" : "video");
                    activity.startActivity(call);
                })
                .setNegativeButton("Batal", null)
                .show();
    }
}
