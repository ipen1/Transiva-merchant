package com.transiva.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;
import java.util.Locale;
import java.util.Map;

public class TransivaFirebaseService extends FirebaseMessagingService {

    // Channel IDs are intentionally versioned because Android channel sound is immutable.
    private static final String CHANNEL_ORDER = "transiva_merchant_order_v3";
    private static final String CHANNEL_ARRIVAL = "transiva_merchant_arrival_v3";
    private static final String CHANNEL_NORMAL = "transiva_merchant_general_v3";
    private static final String CHANNEL_CHAT = "transiva_merchant_driver_chat_v1";
    private static final long DEDUPE_WINDOW_MS = 8000L;

    @Override public void onNewToken(String token) {
        MerchantPushRegistration.onToken(this, token);
    }

    @Override
    public void onMessageReceived(RemoteMessage message) {
        Map<String, String> data = message.getData();
        if (data != null && E2eeWorker.handlePush(this,data)) return;

        String title = value(data, "title", "Transiva Merchant");
        String body = value(data, "body", "Ada pembaruan untuk merchant Anda.");
        String type = value(data, "type", value(data, "event", "order"));
        String status = value(data, "status",
                value(data, "order_status", value(data, "driver_status", "")));
        String orderId = value(data, "order_id", value(data, "id", ""));

        if (message.getNotification() != null) {
            if (message.getNotification().getTitle() != null
                    && !message.getNotification().getTitle().trim().isEmpty()) {
                title = message.getNotification().getTitle().trim();
            }
            if (message.getNotification().getBody() != null
                    && !message.getNotification().getBody().trim().isEmpty()) {
                body = message.getNotification().getBody().trim();
            }
        }

        if ("security_policy_changed".equalsIgnoreCase(type)
                || "merchant_security_policy_changed".equalsIgnoreCase(type)) {
            // FCM tidak menentukan ON/OFF secara langsung.
            // Ia hanya memaksa aplikasi membaca policy terbaru dari server.
            RootSecurityGuard.invalidatePolicyCache(this);
            TransivaMerchantApplication.onSecurityPolicyChanged();
            return;
        }

        SessionManager session = new SessionManager(this);
        if (!session.isLoggedIn() || !"merchant".equalsIgnoreCase(session.getRole())
                || MerchantAccounts.CASHIER.equals(session.merchantStaffRole())) return;
        boolean orderStaff = session.isMerchantStaff() && MerchantAccounts.ORDERS.equals(session.merchantStaffRole());
        if (orderStaff && !session.getRestaurantId().equals(value(data, "restaurant_id", ""))) return;
        String receivedForToken = session.getToken();
        String targetUser = value(data, "target_user_id", "");
        if (!targetUser.isEmpty() && !targetUser.equals(session.getUserId())) return;
        if (!value(data, "target_app_scope", "merchant").equals("merchant")) return;
        String targetSession = value(data, "target_session_hash", "");
        boolean barberOrder = "merchant_barber_order".equals(type);
        if (barberOrder && session.isMerchantStaff()) return;
        boolean reminder = "melani_reminder".equals(type);
        if (reminder && session.isMerchantStaff()) return;
        boolean callUpdate = "webrtc_call".equalsIgnoreCase(type);
        boolean sessionBound = barberOrder || reminder || callUpdate || "merchant_driver_chat".equalsIgnoreCase(type)
                || "merchant_driver_arrived_pickup".equalsIgnoreCase(type)
                || "merchant_food_cancel_request".equalsIgnoreCase(type)
                || "merchant_food_driver_timeout".equalsIgnoreCase(type)
                || "merchant_waiting_status".equalsIgnoreCase(type);
        if (sessionBound && (targetUser.isEmpty() || targetSession.isEmpty()
                || !"merchant".equals(value(data, "target_app_scope", "")))) return;
        try {
            if (!targetSession.isEmpty() && !targetSession.equals(MerchantPushRegistration.hash(receivedForToken))) return;
            long expiry = Long.parseLong(value(data, "merchant_expires_epoch", "0"));
            if (reminder && (expiry <= 0 || value(data,"reminder_id","").isEmpty())) return;
            if (expiry > 0 && System.currentTimeMillis() / 1000L >= expiry) return;
        } catch (Exception invalid) { return; }

        if (callUpdate) {
            if (!receivedForToken.equals(session.getToken())) return;
            if ("incoming_call".equals(value(data, "event", ""))
                    && "driver".equals(value(data, "caller_role", ""))) {
                MerchantIncomingCall.show(this, data, targetSession);
                return;
            }
            String callId = value(data, "call_id", "");
            String state = value(data, "call_status", "");
            if (receivedForToken.equals(session.getToken()) && !callId.isEmpty()
                    && ("ended".equals(state) || "rejected".equals(state) || "missed".equals(state))) {
                MerchantIncomingCall.cancel(this, callId);
                sendBroadcast(new Intent(WebRtcCallActivity.ACTION_CALL_STATE).setPackage(getPackageName())
                        .putExtra(WebRtcCallActivity.EXTRA_CALL_ID, callId)
                        .putExtra(WebRtcCallActivity.EXTRA_CALL_STATUS, state));
            }
            return;
        }

        getSharedPreferences("merchant_push_health", MODE_PRIVATE).edit()
                .putLong("received_at", System.currentTimeMillis()).putString("display", "Push diterima").apply();
        String event = value(data, "event", "");
        boolean merchantDriverChat = isMerchantDriverChat(type + " " + event);
        if ("merchant_driver_chat".equalsIgnoreCase(type)) body = value(data, "chat_preview", body);
        String signal = (type + " " + event + " " + status + " " + title
                + (merchantDriverChat ? "" : " " + body)).toLowerCase(Locale.US);
        boolean waitingStatus = "merchant_waiting_status".equalsIgnoreCase(type);
        boolean incomingOrder = !reminder && !waitingStatus && !merchantDriverChat && (barberOrder || isIncomingOrder(signal));
        boolean driverArrived = !reminder && !waitingStatus && !merchantDriverChat && isDriverArrived(signal);
        boolean urgent = incomingOrder || driverArrived || merchantDriverChat;

        if (incomingOrder && (title.equals("Transiva Merchant") || title.isEmpty())) {
            title = "🔔 Pesanan Baru Masuk";
        }
        if (incomingOrder && (body.equals("Ada pembaruan untuk merchant Anda.") || body.isEmpty())) {
            body = orderId.isEmpty()
                    ? "Ada pesanan baru. Buka Transiva Merchant untuk memprosesnya."
                    : "Pesanan #" + orderId + " menunggu konfirmasi merchant.";
        }
        if (driverArrived) {
            if (title.equals("Transiva Merchant") || title.isEmpty()) title = "🛵 Driver Sudah Tiba";
            if (body.equals("Ada pembaruan untuk merchant Anda.") || body.isEmpty()) {
                body = orderId.isEmpty()
                        ? "Driver sudah tiba di titik pickup."
                        : "Driver untuk pesanan #" + orderId + " sudah tiba di titik pickup.";
            }
        }

        if (!receivedForToken.equals(session.getToken()) || !session.isLoggedIn()) return;

        // Refresh visible screens immediately. Polling remains only as a fallback.
        if (!reminder) MerchantRealtime.publish(this, barberOrder ? "barber_order" : incomingOrder ? "new_order" : (driverArrived ? "driver_arrived" : (merchantDriverChat ? "merchant_driver_chat" : "update")), orderId);


        String dedupeKey = (targetSession + "|" + orderId + "|" + type + "|" + status + "|"
                + value(data, "chat_id", "") + "|" + title + "|"
                + value(data,"waiting_started_at","") + "|" + value(data,"waiting_ended_at","")).toLowerCase(Locale.US);
        String reminderId = reminder ? value(data,"reminder_id","") : "";
        if (isDuplicate(reminder ? reminderId : dedupeKey)) return;
        MerchantNotificationStore.add(this, title, body, type, orderId);

        createChannels();

        Intent target = barberOrder ? new Intent(this, MerchantBarberActivity.class)
                : reminder ? new Intent(this, MerchantDashboardActivity.class)
                : waitingStatus || orderStaff ? new Intent(this, MerchantOrdersActivity.class) : targetIntent(type, status, signal);
        target.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        target.putExtra("notification_type", type);
        target.putExtra("notification_status", status);
        target.putExtra("urgent_notification", urgent);
        if (!orderId.isEmpty()) target.putExtra("order_id", orderId);
        if (data != null) {
            for (Map.Entry<String, String> e : data.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) target.putExtra(e.getKey(), e.getValue());
            }
        }

        String restaurant = value(data, "restaurant_id", "");
        boolean foodCancellation = "merchant_food_cancel_request".equalsIgnoreCase(type)
                || "merchant_food_driver_timeout".equalsIgnoreCase(type);
        if (!foodCancellation && restaurant.matches("[1-9][0-9]{0,9}")) {
            target.putExtra(MerchantBaseActivity.EXTRA_BRANCH, restaurant);
        }

        int requestCode = reminder ? ("melani|" + reminderId).hashCode() : !orderId.isEmpty()
                ? (orderId + "|" + status + "|" + type).hashCode()
                : (int) (System.currentTimeMillis() & 0x7fffffff);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this, requestCode, target,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

        String channelId = incomingOrder ? CHANNEL_ORDER : (driverArrived ? CHANNEL_ARRIVAL : (merchantDriverChat ? CHANNEL_CHAT : CHANNEL_NORMAL));
        Uri sound = incomingOrder ? rawUri(R.raw.order_new)
                : (driverArrived ? rawUri(R.raw.order_taken) : rawUri(R.raw.order_notif));

        NotificationCompat.Builder b = new NotificationCompat.Builder(this, channelId)
                .setSmallIcon(R.drawable.ic_stat_merchant_order)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setOnlyAlertOnce(reminder)
                .setContentIntent(contentIntent)
                .setPriority(reminder ? NotificationCompat.PRIORITY_DEFAULT
                        : urgent ? NotificationCompat.PRIORITY_MAX : NotificationCompat.PRIORITY_HIGH)
                .setVisibility(merchantDriverChat ? NotificationCompat.VISIBILITY_PRIVATE
                        : NotificationCompat.VISIBILITY_PUBLIC)
                .setCategory(merchantDriverChat ? NotificationCompat.CATEGORY_MESSAGE : NotificationCompat.CATEGORY_STATUS)
                .setSound(sound)
                .setVibrate(urgent ? new long[]{0, 450, 180, 450, 180, 700} : new long[]{0, 250});

        if (barberOrder) b.addAction(R.drawable.ic_stat_merchant_order, "Lihat pesanan", contentIntent);

        if (waitingStatus && "waiting_started".equals(event)) {
            try {
                long start=Long.parseLong(value(data,"waiting_started_at","0"));
                long free=Long.parseLong(value(data,"waiting_free_seconds","0"));
                long deadline=(start+free)*1000;
                if (deadline>System.currentTimeMillis()) {
                    b.setWhen(deadline).setUsesChronometer(true).setChronometerCountDown(true);
                }
            } catch (NumberFormatException ignored) { }
        }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        try {
            boolean enabled = androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled();
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(channelId) != null)
                enabled = enabled && nm.getNotificationChannel(channelId).getImportance() != NotificationManager.IMPORTANCE_NONE;
            if (!enabled) {
                getSharedPreferences("merchant_push_health", MODE_PRIVATE).edit().putString("display", "Notifikasi/kanal dinonaktifkan").apply();
                return;
            }
            if (!receivedForToken.equals(session.getToken()) || !session.isLoggedIn()) return;
            nm.notify(requestCode, b.build());
            ChatNotificationAck.posted(this,data,channelId);
            getSharedPreferences("merchant_push_health", MODE_PRIVATE).edit()
                    .putString("display", "Notifikasi ditampilkan").putLong("displayed_at", System.currentTimeMillis()).apply();
        } catch (RuntimeException error) {
            getSharedPreferences("merchant_push_health", MODE_PRIVATE).edit().putString("display", "Gagal menampilkan notifikasi").apply();
        }
    }

    private boolean isDuplicate(String key) {
        if (key == null || key.trim().isEmpty()) return false;
        SharedPreferences sp = getSharedPreferences("merchant_notification_dedupe", MODE_PRIVATE);
        String oldKey = sp.getString("key", "");
        long oldAt = sp.getLong("at", 0L);
        long now = System.currentTimeMillis();
        if (key.equals(oldKey) && now - oldAt < DEDUPE_WINDOW_MS) return true;
        sp.edit().putString("key", key).putLong("at", now).apply();
        return false;
    }



    private Intent targetIntent(String type, String status, String signal) {
        String low = ((type == null ? "" : type) + " " + (status == null ? "" : status) + " " + (signal == null ? "" : signal)).toLowerCase(Locale.US);
        if (isMerchantDriverChat(low)) return new Intent(this, MerchantDriverChatActivity.class);
        if (low.contains("review")) return new Intent(this, MerchantReviewsActivity.class);
        if (low.contains("menu") && !low.contains("order")) return new Intent(this, MerchantMenuListActivity.class);
        return new Intent(this, MerchantOrdersActivity.class);
    }

    private boolean isIncomingOrder(String signal) {
        return signal != null && (signal.contains("new_food_order")
                || signal.contains("merchant_food_order")
                || signal.contains("new_order")
                || signal.contains("order_new")
                || signal.contains("order_created")
                || signal.contains("incoming_order")
                || signal.contains("pesanan baru")
                || signal.contains("order baru")
                || signal.contains("menunggu merchant")
                || signal.contains("merchant_pending")
                || (signal.contains("order") && signal.contains("pending")));
    }

    private boolean isMerchantDriverChat(String signal) {
        if (signal == null) return false;
        String low = signal.toLowerCase(Locale.US);
        return low.contains("merchant_driver_chat") || low.contains("driver_merchant_chat")
                || (low.contains("chat") && low.contains("merchant") && low.contains("driver"));
    }

    private boolean isDriverArrived(String signal) {
        return signal != null && (signal.contains("arrived_pickup")
                || signal.contains("driver_arrived_pickup")
                || signal.contains("driver_arrived")
                || signal.contains("driver tiba")
                || signal.contains("tiba di resto")
                || signal.contains("tiba di restoran")
                || signal.contains("titik pickup"));
    }

    private Uri rawUri(int resId) {
        return Uri.parse("android.resource://" + getPackageName() + "/" + resId);
    }

    private void createChannels() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();

        NotificationChannel order = new NotificationChannel(CHANNEL_ORDER, "Pesanan Baru", NotificationManager.IMPORTANCE_HIGH);
        order.setDescription("Pesanan baru Transiva Merchant");
        order.enableVibration(true);
        order.setVibrationPattern(new long[]{0, 450, 180, 450, 180, 700});
        order.enableLights(true);
        order.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        order.setSound(rawUri(R.raw.order_new), attrs);
        nm.createNotificationChannel(order);

        NotificationChannel arrival = new NotificationChannel(CHANNEL_ARRIVAL, "Driver Tiba", NotificationManager.IMPORTANCE_HIGH);
        arrival.setDescription("Driver tiba di titik pickup merchant");
        arrival.enableVibration(true);
        arrival.setVibrationPattern(new long[]{0, 350, 150, 350});
        arrival.enableLights(true);
        arrival.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        arrival.setSound(rawUri(R.raw.order_taken), attrs);
        nm.createNotificationChannel(arrival);

        NotificationChannel chat = new NotificationChannel(CHANNEL_CHAT, "Chat Driver", NotificationManager.IMPORTANCE_HIGH);
        chat.setDescription("Pesan penting antara merchant dan driver");
        chat.enableVibration(true);
        chat.setVibrationPattern(new long[]{0, 350, 120, 350, 120, 500});
        chat.enableLights(true);
        chat.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        chat.setSound(rawUri(R.raw.order_notif), attrs);
        nm.createNotificationChannel(chat);

        NotificationChannel normal = new NotificationChannel(CHANNEL_NORMAL, "Notifikasi Merchant", NotificationManager.IMPORTANCE_DEFAULT);
        normal.setDescription("Pembaruan umum Transiva Merchant");
        normal.enableVibration(true);
        normal.setSound(rawUri(R.raw.order_notif), attrs);
        nm.createNotificationChannel(normal);
    }

    private String value(Map<String, String> data, String key, String fallback) {
        if (data == null) return fallback;
        String v = data.get(key);
        return v == null || v.trim().isEmpty() ? fallback : v.trim();
    }
}
