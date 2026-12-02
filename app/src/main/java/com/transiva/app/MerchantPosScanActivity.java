package com.transiva.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.client.android.Intents;
import com.google.zxing.integration.android.IntentIntegrator;

public final class MerchantPosScanActivity extends Activity {
    private static final int CAMERA_PERMISSION = 1;
    private MerchantSmartScanner scanner;
    private final MerchantSmartScanner.Selection cameraSelection = new MerchantSmartScanner.Selection();
    private boolean returning;
    private boolean resumed;

    @Override protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        if (savedState != null) cameraSelection.front = savedState.getBoolean("front_camera");
        MerchantWindowInsets.enable(getWindow(), false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xff101a2b);
        root.setPadding(dp(12), dp(8), dp(12), dp(8));
        MerchantWindowInsets.apply(root);

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        Button close = new Button(this);
        close.setText("Tutup");
        close.setAllCaps(false);
        close.setOnClickListener(view -> finish());
        controls.addView(close);

        TextView title = label("Scan barcode produk", 17);
        controls.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(controls);

        TextView status = label("Menyiapkan kamera…", 14);
        status.setPadding(dp(6), dp(8), dp(6), dp(8));
        scanner = new MerchantSmartScanner(this, cameraSelection, this::returnBarcode, status::setText);
        root.addView(scanner.cameraControls(false), new LinearLayout.LayoutParams(-1, -2));
        root.addView(scanner, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(status);
        setContentView(root);

        if (savedState == null && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION);
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("front_camera", cameraSelection.front);
        super.onSaveInstanceState(state);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanner.start();
    }

    @Override protected void onPause() {
        resumed = false;
        scanner.stop();
        super.onPause();
    }

    @Override protected void onDestroy() {
        scanner.dispose();
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != CAMERA_PERMISSION) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            if (resumed) scanner.start();
        } else {
            Toast.makeText(this, "Izinkan kamera untuk memindai barcode.", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private void returnBarcode(String code) {
        if (returning || isFinishing()) return;
        returning = true;
        try {
            ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 55);
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 85);
            new Handler(Looper.getMainLooper()).postDelayed(tone::release, 150);
        } catch (RuntimeException ignored) {}
        setResult(RESULT_OK, new Intent(Intents.Scan.ACTION).putExtra(Intents.Scan.RESULT, code));
        finish();
    }

    private TextView label(String value, int size) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextColor(Color.WHITE);
        text.setTextSize(size);
        text.setGravity(Gravity.CENTER);
        return text;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    static void launch(Activity host) {
        new IntentIntegrator(host).setCaptureActivity(MerchantPosScanActivity.class).initiateScan();
    }
}
