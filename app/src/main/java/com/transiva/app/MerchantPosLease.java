package com.transiva.app;

import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;

final class MerchantPosLease {
    private static final long MAX_DURATION = 7L * 24 * 60 * 60 * 1000;
    final long until;
    private final long issued, wall, elapsed;
    private final int boot;

    private MerchantPosLease(JSONObject license, JSONObject payload) throws Exception {
        until = payload.getLong("until");
        issued = payload.getLong("issued");
        wall = license.getLong("wall");
        elapsed = license.getLong("elapsed");
        boot = license.getInt("boot");
    }

    static JSONObject anchor(MerchantBaseActivity context, String lease) throws Exception {
        return new JSONObject().put("token", lease).put("wall", System.currentTimeMillis())
                .put("elapsed", SystemClock.elapsedRealtime()).put("boot", bootCount(context));
    }

    static MerchantPosLease read(MerchantBaseActivity context, JSONObject license, String outlet) {
        if (license == null || BuildConfig.POS_LEASE_PUBLIC_KEY.isEmpty()) return null;
        try {
            String[] parts = license.getString("token").split("\\.", -1);
            if (parts.length != 2) return null;
            byte[] key = Base64.decode(BuildConfig.POS_LEASE_PUBLIC_KEY, Base64.DEFAULT);
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(key)));
            signature.update(parts[0].getBytes(StandardCharsets.US_ASCII));
            if (!signature.verify(Base64.decode(parts[1], Base64.URL_SAFE))) return null;
            JSONObject payload = new JSONObject(new String(Base64.decode(parts[0], Base64.URL_SAFE), StandardCharsets.UTF_8));
            if (!outlet.equals(payload.optString("outlet"))
                    || !sha256("Bearer " + context.screenToken().trim()).equals(payload.optString("session"))
                    || !sha256(DeviceIdentityManager.getInstallationUuid(context)).equals(payload.optString("device"))) return null;
            MerchantPosLease lease = new MerchantPosLease(license, payload);
            return lease.until > lease.issued && lease.until - lease.issued <= MAX_DURATION ? lease : null;
        } catch (Exception invalid) {
            return null;
        }
    }

    long now(MerchantBaseActivity context) {
        long uptime = SystemClock.elapsedRealtime();
        long wallProgress = System.currentTimeMillis() - wall;
        boolean sameBoot = boot >= 0 && boot == bootCount(context);
        if (sameBoot && uptime >= elapsed) return issued + Math.max(uptime - elapsed, wallProgress);
        return wallProgress < 0 ? Long.MAX_VALUE : issued + wallProgress;
    }

    boolean valid(MerchantBaseActivity context) {
        return now(context) < until;
    }

    private static int bootCount(MerchantBaseActivity context) {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    private static String sha256(String value) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder(64);
        for (byte part : bytes) {
            int valueByte = part & 0xff;
            hex.append(Character.forDigit(valueByte >>> 4, 16)).append(Character.forDigit(valueByte & 15, 16));
        }
        return hex.toString();
    }
}
