package com.transiva.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.Size;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.MeteringPoint;
import androidx.camera.core.Preview;
import androidx.camera.core.UseCaseGroup;
import androidx.camera.core.ViewPort;
import androidx.camera.core.ZoomState;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;

import com.google.common.util.concurrent.ListenableFuture;

import java.nio.ByteBuffer;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class MerchantSmartScanner extends FrameLayout implements LifecycleOwner {
    private static final long ZOOM_RESET_MS = 1300;
    private final LifecycleRegistry lifecycle = new LifecycleRegistry(this);
    private final PreviewView preview;
    private final Executor main;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final MerchantBarcodeReader reader = new MerchantBarcodeReader();
    private final Consumer<String> result;
    private final Consumer<String> status;
    private final Runnable resetZoom = () -> zoomToWide();

    private ProcessCameraProvider provider;
    private Preview stream;
    private ImageAnalysis analysis;
    private Camera camera;
    private boolean running;
    private boolean disposed;
    private final Selection selection;
    private boolean frontAvailable, backAvailable, flashAvailable, binding;
    private Button flipButton, flashButton;

    static final class Selection {
        boolean front;
        boolean torch;
    }
    private int session;
    private long lastFocus, lastZoom, lastCandidate;
    private MerchantBarcodeReader.Region previousCandidate;
    // Frame data is only accessed by the analyzer executor.
    private byte[] luminance;
    private long lastFrame;

    MerchantSmartScanner(Context context, Selection selection, Consumer<String> result, Consumer<String> status) {
        super(context);
        this.selection = selection;
        this.result = result;
        this.status = status;
        main = ContextCompat.getMainExecutor(context);
        lifecycle.setCurrentState(Lifecycle.State.CREATED);

        setBackgroundColor(Color.BLACK);
        preview = new PreviewView(context);
        preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        preview.setScaleType(PreviewView.ScaleType.FILL_CENTER);
        preview.setContentDescription("Pratinjau barcode. Ketuk untuk fokus ke tengah.");
        preview.setOnClickListener(view -> focus(preview.getWidth() / 2f, preview.getHeight() / 2f));
        addView(preview, new LayoutParams(-1, -1));
        preview.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (running && (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop)) {
                releaseUseCases();
                startWhenReady();
            }
        });
    }

    LinearLayout cameraControls(boolean stacked) {
        LinearLayout controls = new LinearLayout(getContext());
        controls.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        flipButton = controlButton("Balik Kamera", this::flipCamera);
        flashButton = controlButton("Nyalakan flash", () -> {
            if (camera == null || !camera.getCameraInfo().hasFlashUnit()) return;
            selection.torch = !selection.torch;
            applyTorch();
            updateControls();
        });
        for (Button button : new Button[]{flipButton, flashButton}) {
            LinearLayout.LayoutParams params = stacked
                    ? new LinearLayout.LayoutParams(-1, -2)
                    : new LinearLayout.LayoutParams(0, -2, 1f);
            if (stacked) params.topMargin = dp(4);
            else if (button == flashButton) params.setMarginStart(dp(6));
            controls.addView(button, params);
        }
        updateControls();
        return controls;
    }

    private Button controlButton(String text, Runnable action) {
        Button button = new Button(getContext());
        button.setAllCaps(false);
        button.setText(text);
        button.setTextSize(13);
        button.setTextColor(0xff08488e);
        button.setMinimumHeight(dp(48));
        button.setMinHeight(dp(48));
        button.setMinWidth(0);
        button.setPadding(dp(8), dp(5), dp(8), dp(5));
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xffe8f2ff);
        background.setCornerRadius(dp(9));
        background.setStroke(dp(1), 0xff79a8df);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2672a6fc), background, null));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void updateControls() {
        if (flipButton != null) {
            flipButton.setVisibility(frontAvailable && backAvailable ? VISIBLE : GONE);
            flipButton.setEnabled(running && !binding);
            flipButton.setContentDescription(selection.front ? "Balik ke kamera belakang" : "Balik ke kamera depan");
        }
        if (flashButton != null) {
            flashButton.setVisibility(flashAvailable ? VISIBLE : GONE);
            flashButton.setEnabled(running && !binding && camera != null && flashAvailable);
            flashButton.setText(selection.torch ? "Matikan flash" : "Nyalakan flash");
        }
    }

    private void flipCamera() {
        if (!running || binding || !frontAvailable || !backAvailable) return;
        selection.front = !selection.front;
        selection.torch = false;
        releaseUseCases();
        startWhenReady();
    }

    @Override public Lifecycle getLifecycle() { return lifecycle; }

    void start() {
        if (running || disposed) return;
        running = true;
        lifecycle.setCurrentState(Lifecycle.State.STARTED);
        startWhenReady();
    }

    private void startWhenReady() {
        if (preview.getViewPort() == null) return;
        int token = ++session;
        binding = true;
        updateControls();
        status.accept("Menyiapkan kamera…");
        try {
            ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(getContext());
            future.addListener(() -> {
                if (!running || token != session) return;
                try {
                    provider = future.get();
                    bind(token);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    failed();
                } catch (Exception error) {
                    failed();
                }
            }, main);
        } catch (RuntimeException error) {
            failed();
        }
    }

    private void bind(int token) throws Exception {
        ViewPort viewport = preview.getViewPort();
        if (viewport == null) return;
        backAvailable = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA);
        frontAvailable = provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA);
        if (!backAvailable && !frontAvailable) {
            failed();
            return;
        }
        if (selection.front ? !frontAvailable : !backAvailable) {
            selection.front = frontAvailable;
            selection.torch = false;
        }
        CameraSelector selector = selection.front
                ? CameraSelector.DEFAULT_FRONT_CAMERA : CameraSelector.DEFAULT_BACK_CAMERA;
        ResolutionSelector resolution = new ResolutionSelector.Builder()
                .setResolutionStrategy(new ResolutionStrategy(new Size(1280, 960),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build();
        stream = new Preview.Builder().setTargetRotation(viewport.getRotation()).build();
        analysis = new ImageAnalysis.Builder().setTargetRotation(viewport.getRotation())
                .setResolutionSelector(resolution)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();
        analysis.setAnalyzer(worker, image -> analyze(image, token));
        stream.setSurfaceProvider(preview.getSurfaceProvider());
        UseCaseGroup group = new UseCaseGroup.Builder().setViewPort(viewport)
                .addUseCase(stream).addUseCase(analysis).build();
        camera = provider.bindToLifecycle(this, selector, group);
        camera.getCameraInfo().getCameraState().observe(this, state -> {
            if (current(token) && state.getError() != null) {
                status.accept("Kamera sedang tidak siap. Coba buka ulang scanner.");
            }
        });
        binding = false;
        flashAvailable = camera.getCameraInfo().hasFlashUnit();
        if (!flashAvailable) selection.torch = false;
        applyTorch();
        updateControls();
        status.accept(selection.front ? "Kamera depan · Mencari barcode…" : "Kamera belakang · Mencari barcode…");
    }

    private void failed() {
        flashAvailable = false;
        releaseUseCases();
        status.accept("Kamera tidak tersedia. Coba buka ulang scanner.");
    }

    private void analyze(ImageProxy image, int token) {
        try {
            long now = SystemClock.elapsedRealtime();
            if (now - lastFrame < 90) return;
            lastFrame = now;
            Rect crop = image.getCropRect();
            int width = crop.width(), height = crop.height();
            if (width < 32 || height < 32) return;

            ImageProxy.PlaneProxy plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer().duplicate();
            int base = buffer.position();
            int rowStride = plane.getRowStride(), pixelStride = plane.getPixelStride();
            if (luminance == null || luminance.length != width * height) luminance = new byte[width * height];
            for (int y = 0; y < height; y++) {
                int offset = base + (crop.top + y) * rowStride + crop.left * pixelStride;
                if (pixelStride == 1) {
                    buffer.position(offset);
                    buffer.get(luminance, y * width, width);
                } else {
                    for (int x = 0; x < width; x++) luminance[y * width + x] = buffer.get(offset + x * pixelStride);
                }
            }

            MerchantBarcodeReader.Detection detection = reader.read(luminance, width, height);
            if (detection.code != null) {
                main.execute(() -> {
                    if (!current(token)) return;
                    previousCandidate = null;
                    result.accept(detection.code);
                });
            } else if (detection.region != null) {
                MerchantBarcodeReader.Region region = detection.region;
                // Detection uses the crop as its origin. Sensor mapping uses the full image buffer.
                float[] focusPoint = {crop.left + (region.left + region.right) * .5f,
                        crop.top + (region.top + region.bottom) * .5f};
                Matrix bufferToSensor = new Matrix();
                if (image.getImageInfo().getSensorToBufferTransformMatrix().invert(bufferToSensor)) {
                    bufferToSensor.mapPoints(focusPoint);
                    main.execute(() -> {
                        if (current(token)) track(region, width, height, focusPoint);
                    });
                }
            }
        } finally {
            image.close();
        }
    }

    private boolean current(int token) {
        return running && camera != null && token == session;
    }

    private void track(MerchantBarcodeReader.Region region, int width, int height, float[] focusPoint) {
        long now = SystemClock.elapsedRealtime();
        boolean stable = previousCandidate != null && now - lastCandidate < 450
                && region.vertical == previousCandidate.vertical
                && Math.abs(region.left + region.right - previousCandidate.left - previousCandidate.right) < width / 5
                && Math.abs(region.top + region.bottom - previousCandidate.top - previousCandidate.bottom) < height / 5;
        lastCandidate = now;
        previousCandidate = region;
        if (!stable) return;
        if (now - lastFocus >= 750) {
            Matrix sensorToView = preview.getSensorToViewTransform();
            if (sensorToView != null) {
                sensorToView.mapPoints(focusPoint);
                focus(focusPoint[0], focusPoint[1]);
            }
        }
        ZoomState state = camera.getCameraInfo().getZoomState().getValue();
        if (state == null || now - lastZoom < 490) return;
        float zoom = state.getZoomRatio();
        float next = Math.min(Math.min(state.getMaxZoomRatio(), 2.5f),
                zoom * Math.min(region.zoomFactor(width, height), 1.65f));
        if (next < zoom * 1.16f) return;
        lastZoom = now;
        camera.getCameraControl().setZoomRatio(next);
        status.accept("Memperbesar barcode…");
        removeCallbacks(resetZoom);
        postDelayed(resetZoom, ZOOM_RESET_MS);
    }

    private void focus(float x, float y) {
        if (camera == null || x < 0 || y < 0 || x > preview.getWidth() || y > preview.getHeight()) return;
        MeteringPoint point = preview.getMeteringPointFactory().createPoint(x, y, .20f);
        FocusMeteringAction action = new FocusMeteringAction.Builder(point,
                FocusMeteringAction.FLAG_AF | FocusMeteringAction.FLAG_AE)
                .setAutoCancelDuration(2, TimeUnit.SECONDS).build();
        lastFocus = SystemClock.elapsedRealtime();
        if (camera.getCameraInfo().isFocusMeteringSupported(action)) {
            camera.getCameraControl().startFocusAndMetering(action);
        }
    }

    private void zoomToWide() {
        removeCallbacks(resetZoom);
        if (camera == null) return;
        ZoomState state = camera.getCameraInfo().getZoomState().getValue();
        if (state != null && state.getZoomRatio() > 1.03f) {
            camera.getCameraControl().setZoomRatio(1f);
            lastZoom = SystemClock.elapsedRealtime();
            status.accept("Mencari barcode…");
        }
    }

    private void applyTorch() {
        if (camera != null && camera.getCameraInfo().hasFlashUnit())
            camera.getCameraControl().enableTorch(selection.torch);
    }

    void stop() {
        if (!running) return;
        running = false;
        releaseUseCases();
        lifecycle.setCurrentState(Lifecycle.State.CREATED);
    }

    private void releaseUseCases() {
        session++;
        removeCallbacks(resetZoom);
        if (camera != null) {
            camera.getCameraInfo().getCameraState().removeObservers(this);
            if (camera.getCameraInfo().hasFlashUnit()) camera.getCameraControl().enableTorch(false);
        }
        camera = null;
        binding = false;
        updateControls();
        if (analysis != null) analysis.clearAnalyzer();
        if (provider != null && stream != null && analysis != null) provider.unbind(stream, analysis);
        stream = null;
        analysis = null;
        lastFocus = lastZoom = lastCandidate = 0;
        previousCandidate = null;
    }

    void dispose() {
        stop();
        disposed = true;
        lifecycle.setCurrentState(Lifecycle.State.DESTROYED);
        worker.shutdown();
    }
}
