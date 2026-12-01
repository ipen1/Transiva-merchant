package com.transiva.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

final class MerchantAccounts {
    static final String EXTRA_USERNAME = "merchant_account_username";
    static final String CASHIER = "cashier", ORDERS = "orders", GENERAL = "general";
    private static final String PROFILES = "profiles";

    private MerchantAccounts() {}

    static Class<? extends Activity> destination(SessionManager session) {
        if (!session.isMerchantStaff()) return PinActivity.class;
        switch (session.merchantStaffRole()) {
            case CASHIER: return MerchantPosActivity.class;
            case ORDERS: return MerchantOrdersActivity.class;
            default: return MerchantDashboardActivity.class;
        }
    }

    static String label(String role) {
        switch (role) {
            case CASHIER: return "Staf Kasir";
            case ORDERS: return "Staf Pesanan";
            case GENERAL: return "Staf Cabang";
            default: return "Pemilik";
        }
    }

    static void show(Activity activity, SessionManager session) {
        remember(activity, session);
        List<JSONObject> profiles = profiles(activity);
        List<String> labels = new ArrayList<>();
        List<String> usernames = new ArrayList<>();
        for (JSONObject profile : profiles) {
            String username = profile.optString("username");
            if (username.equalsIgnoreCase(session.getUsername())) continue;
            labels.add(username + " · " + label(profile.optString("role")));
            usernames.add(username);
        }
        labels.add("Tambah akun");
        PremiumDialogs.builder(activity).setTitle("Ganti akun")
                .setItems(labels.toArray(new String[0]), (dialog, choice) -> {
                    Intent login = new Intent(activity, LoginActivity.class);
                    if (choice < usernames.size()) login.putExtra(EXTRA_USERNAME, usernames.get(choice));
                    activity.startActivity(login);
                })
                .setNegativeButton("Batal", null)
                .setNeutralButton("Kelola daftar", (dialog, which) -> forget(activity))
                .show();
    }

    static void pickSaved(LoginActivity activity, java.util.function.Consumer<String> select) {
        List<JSONObject> profiles = profiles(activity);
        String[] labels = new String[profiles.size()];
        for (int i = 0; i < profiles.size(); i++) {
            JSONObject profile = profiles.get(i);
            labels[i] = profile.optString("username") + " · " + label(profile.optString("role"));
        }
        if (labels.length == 0) return;
        PremiumDialogs.builder(activity).setTitle("Akun tersimpan")
                .setItems(labels, (d, i) -> select.accept(profiles.get(i).optString("username")))
                .setNegativeButton("Batal", null)
                .setNeutralButton("Kelola daftar", (d, w) -> forget(activity))
                .show();
    }

    private static void forget(Activity activity) {
        List<JSONObject> profiles = profiles(activity);
        if (profiles.isEmpty()) return;
        String[] names = new String[profiles.size()];
        for (int i = 0; i < profiles.size(); i++) names[i] = profiles.get(i).optString("username");
        PremiumDialogs.builder(activity).setTitle("Hapus akun dari daftar perangkat")
                .setItems(names, (d, i) -> {
                    List<JSONObject> current = profiles(activity);
                    current.removeIf(profile -> names[i].equalsIgnoreCase(profile.optString("username")));
                    save(activity, current);
                }).setNegativeButton("Batal", null).show();
    }

    static void remember(Context context, SessionManager session) {
        String username = session.getUsername();
        if (!session.isLoggedIn() || username.isEmpty()) return;
        try {
            JSONObject entry = new JSONObject().put("username", username)
                    .put("role", session.isMerchantStaff() ? session.merchantStaffRole() : "owner");
            List<JSONObject> profiles = profiles(context);
            profiles.removeIf(profile -> username.equalsIgnoreCase(profile.optString("username")));
            profiles.add(0, entry);
            save(context, profiles);
        } catch (org.json.JSONException ignored) {}
    }

    static boolean hasProfiles(Context context) {
        return !profiles(context).isEmpty();
    }

    private static List<JSONObject> profiles(Context context) {
        List<JSONObject> profiles = new ArrayList<>();
        try {
            JSONArray data = new JSONArray(prefs(context).getString(PROFILES, "[]"));
            for (int i = 0; i < data.length(); i++) {
                JSONObject profile = data.optJSONObject(i);
                if (profile != null && !profile.optString("username").isEmpty()) profiles.add(profile);
            }
        } catch (org.json.JSONException ignored) {}
        return profiles;
    }

    private static void save(Context context, List<JSONObject> profiles) {
        prefs(context).edit().putString(PROFILES, new JSONArray(profiles).toString()).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("merchant_account_names", Context.MODE_PRIVATE);
    }
}
