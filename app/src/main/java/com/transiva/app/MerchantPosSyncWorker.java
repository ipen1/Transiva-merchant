package com.transiva.app;

import android.content.Context;
import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

public final class MerchantPosSyncWorker extends Worker {
    public MerchantPosSyncWorker(@NonNull Context context, @NonNull WorkerParameters parameters) {
        super(context, parameters);
    }

    static void schedule(Context context, SessionManager session) {
        MerchantPosPending disk = disk(context, session);
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(MerchantPosSyncWorker.class)
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(new Data.Builder().putString("account", disk.path().getName()).build()).build();
        WorkManager.getInstance(context).enqueueUniqueWork(disk.path().getName(), ExistingWorkPolicy.KEEP, request);
    }

    @NonNull @Override public Result doWork() {
        Context context = getApplicationContext();
        SessionManager session = new SessionManager(context);
        String token = session.getToken();
        MerchantPosPending disk = disk(context, session);
        if (token.isEmpty() || !disk.path().getName().equals(getInputData().getString("account"))) return Result.success();
        MerchantPosOfflineJournal journal = MerchantPosOfflineJournal.open(disk);
        if (!journal.claimSync(true)) return Result.retry();
        try {
            journal.load();
            String outlet = journal.state().optString("outlet");
            for (int i = 0; i < 12; i++) {
                if (isStopped() || !token.equals(session.getToken())) return Result.success();
                JSONObject job = journal.queue().optJSONObject(0);
                if (job == null) return Result.success();
                JSONObject reply = post(context, token, outlet, job);
                if (isStopped() || !token.equals(session.getToken())) return Result.success();
                if (journal.applyReply(job,reply,journal.state().optInt("revision")).isEmpty()) {
                    String code=reply.optString("code");
                    if ("POS_TEMPORARY".equals(code)) return Result.retry();
                    // Keep the sale in the journal and expose the reason on that receipt.
                    return Result.failure(new Data.Builder().putString("code",code).build());
                }
            }
            return journal.queue().length() == 0 ? Result.success() : Result.retry();
        } catch (Exception error) {
            return Result.retry();
        } finally {
            journal.releaseSync();
        }
    }

    private static MerchantPosPending disk(Context context, SessionManager session) {
        return new MerchantPosPending(context, session.getUserId(), session.getUsername().trim(),
                session.isMerchantStaff(), "pos-offline-");
    }

    private static JSONObject post(Context context, String token, String outlet, JSONObject job) throws Exception {
        HttpURLConnection connection = MerchantApiClient.open(context,
                MerchantBaseActivity.BASE + "merchant_pos.php?outlet=" + Uri.encode(outlet));
        try {
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            try (OutputStream out = connection.getOutputStream()) {
                out.write(job.toString().getBytes(StandardCharsets.UTF_8));
            }
            int status = connection.getResponseCode();
            if (status == 429 || status >= 500) throw new java.io.IOException("POS sementara tidak tersedia");
            try (InputStream in = status >= 400 ? connection.getErrorStream() : connection.getInputStream()) {
                return new JSONObject(MerchantHttpClient.read(in));
            }
        } finally {
            connection.disconnect();
        }
    }
}
