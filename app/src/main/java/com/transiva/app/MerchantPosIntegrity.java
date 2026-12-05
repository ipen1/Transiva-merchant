package com.transiva.app;

import android.content.Context;
import android.util.Base64;

import com.google.android.gms.tasks.Tasks;
import com.google.android.play.core.integrity.IntegrityManagerFactory;
import com.google.android.play.core.integrity.StandardIntegrityException;
import com.google.android.play.core.integrity.StandardIntegrityManager;
import com.google.android.play.core.integrity.model.StandardIntegrityErrorCode;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;

final class MerchantPosIntegrity {
    private static StandardIntegrityManager.StandardIntegrityTokenProvider provider;

    private MerchantPosIntegrity() {}

    static void attach(MerchantBaseActivity context, HttpURLConnection connection, String body) throws Exception {
        if (!"/server/merchant_pos.php".equals(connection.getURL().getPath())) return;
        String query = connection.getURL().getQuery();
        String authorization = "Bearer " + context.screenToken().trim();
        String device = DeviceIdentityManager.getInstallationUuid(context).trim();
        String grant = header(connection, "X-Pos-Grant");
        String request = connection.getRequestMethod() + "\n" + (query == null ? "" : query) + "\n"
                + authorization + "\n" + device + "\n" + grant + "\n" + body;
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(request.getBytes(StandardCharsets.UTF_8));
        String hash = Base64.encodeToString(digest, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        connection.setRequestProperty("X-Pos-Integrity", token(context.getApplicationContext(), hash));
        connection.setReadTimeout(22000);
    }

    private static String header(HttpURLConnection connection, String name) {
        String value = connection.getRequestProperty(name);
        return value == null ? "" : value.trim();
    }

    private static synchronized String token(Context context, String hash) throws IOException {
        try {
            for (int attempt = 0; attempt < 2; attempt++) {
                if (provider == null) {
                    provider = Tasks.await(IntegrityManagerFactory.createStandard(context)
                            .prepareIntegrityToken(StandardIntegrityManager.PrepareIntegrityTokenRequest.builder()
                                    .setCloudProjectNumber(BuildConfig.POS_PLAY_PROJECT).build()), 60, TimeUnit.SECONDS);
                }
                try {
                    return Tasks.await(provider.request(StandardIntegrityManager.StandardIntegrityTokenRequest.builder()
                            .setRequestHash(hash).build()), 25, TimeUnit.SECONDS).token();
                } catch (java.util.concurrent.ExecutionException error) {
                    Throwable cause = error.getCause();
                    if (!(cause instanceof StandardIntegrityException)
                            || ((StandardIntegrityException) cause).getErrorCode()
                            != StandardIntegrityErrorCode.INTEGRITY_TOKEN_PROVIDER_INVALID) throw error;
                    provider = null;
                }
            }
            throw new IOException("Verifikasi Google Play belum siap. Coba lagi.");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Verifikasi Google Play terhenti.", interrupted);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failed) {
            throw new IOException("Verifikasi Kasir gagal. Periksa internet dan Google Play pada perangkat.", failed);
        }
    }
}
