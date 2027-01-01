package id.kameraku;

import android.Manifest;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Range;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.camera.core.*;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.*;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends ComponentActivity {
    private static final int YELLOW = Color.rgb(255, 204, 0);
    private final Handler handler = new Handler(Looper.getMainLooper());

    private static final String[] FILTERS = {"Asli", "Vivid", "Vivid Hangat", "Vivid Dingin",
            "Dramatis", "Dramatis Hangat", "Dramatis Dingin", "Mono", "Silvertone", "Noir", "Dingin"};
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final TextView[] filterTabs = new TextView[FILTERS.length];
    private HorizontalScrollView filterBar;
    private int filter = 0;

    private PreviewView preview;
    private View grid, shutter;
    private TextView flashBtn, timerBtn, ratioBtn, gridBtn, photoTab, videoTab, status, zoom1, zoom2;
    private SeekBar exposure;
    private ImageView thumb;

    private ProcessCameraProvider provider;
    private Camera camera;
    private ImageCapture imageCapture;
    private VideoCapture<Recorder> videoCapture;
    private Recording recording;
    private Recording liveClip;
    private boolean live = false;
    private TextView liveBtn;
    private Uri lastUri;

    private boolean videoMode = false, front = false, wide = false, counting = false;
    private int flash = ImageCapture.FLASH_MODE_OFF;
    private int timer = 0;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        buildUi();
        if (has(Manifest.permission.CAMERA)) startCamera();
        else requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, 1);
    }

    private boolean has(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (has(Manifest.permission.CAMERA)) startCamera();
        else toast("Izin kamera diperlukan. Aktifkan di Pengaturan.");
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private TextView label(String s, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(Color.WHITE);
        t.setTextSize(14);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), dp(10), dp(14), dp(10));
        t.setOnClickListener(l);
        return t;
    }

    private GradientDrawable circle(int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        d.setStroke(dp(4), stroke);
        return d;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER);
        return r;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        root.setFitsSystemWindows(true);

        LinearLayout top = row();
        flashBtn = label("Flash: Mati", v -> cycleFlash());
        timerBtn = label("Timer: Mati", v -> {
            timer = timer == 0 ? 3 : timer == 3 ? 10 : 0;
            timerBtn.setText(timer == 0 ? "Timer: Mati" : "Timer: " + timer + " dtk");
        });
        ratioBtn = label("4:3", v -> {
            if (busy()) return;
            wide = !wide;
            ratioBtn.setText(wide ? "16:9" : "4:3");
            bind();
        });
        gridBtn = label("Grid", v -> {
            boolean on = grid.getVisibility() != View.VISIBLE;
            grid.setVisibility(on ? View.VISIBLE : View.GONE);
            gridBtn.setTextColor(on ? YELLOW : Color.WHITE);
        });
        top.addView(flashBtn);
        top.addView(timerBtn);
        top.addView(ratioBtn);
        top.addView(gridBtn);
        liveBtn = label("Live: Mati", v -> {
            if (busy()) return;
            if (videoMode) {
                toast("Live hanya untuk mode Foto");
                return;
            }
            setLive(!live);
            bind();
        });
        top.addView(liveBtn);
        for (int i = 0; i < top.getChildCount(); i++) {
            TextView t = (TextView) top.getChildAt(i);
            t.setTextSize(12);
            t.setPadding(0, dp(12), 0, dp(12));
            t.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        }
        root.addView(top, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout stage = new FrameLayout(this);
        preview = new PreviewView(this);
        preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        preview.setScaleType(PreviewView.ScaleType.FIT_CENTER);
        stage.addView(preview);

        grid = new View(this) {
            private final Paint p = new Paint();
            @Override
            protected void onDraw(Canvas c) {
                p.setColor(0x80FFFFFF);
                p.setStrokeWidth(dp(1));
                float w = getWidth(), h = getHeight();
                for (int i = 1; i < 3; i++) {
                    c.drawLine(w * i / 3, 0, w * i / 3, h, p);
                    c.drawLine(0, h * i / 3, w, h * i / 3, p);
                }
            }
        };
        grid.setVisibility(View.GONE);
        stage.addView(grid);

        status = label("", null);
        status.setTextSize(28);
        status.setTextColor(YELLOW);
        stage.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        LinearLayout zooms = row();
        zoom1 = label("1x", v -> setZoom(1f));
        zoom2 = label("2x", v -> setZoom(2f));
        zooms.addView(zoom1);
        zooms.addView(zoom2);
        stage.addView(zooms, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        ScaleGestureDetector pinch = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector d) {
                        if (camera == null) return true;
                        ZoomState z = camera.getCameraInfo().getZoomState().getValue();
                        if (z != null) setZoom(z.getZoomRatio() * d.getScaleFactor());
                        return true;
                    }
                });
        final boolean[] pinched = {false};
        preview.setOnTouchListener((v, e) -> {
            pinch.onTouchEvent(e);
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) pinched[0] = false;
            if (e.getPointerCount() > 1) pinched[0] = true;
            if (e.getActionMasked() == MotionEvent.ACTION_UP && !pinched[0] && camera != null) {
                MeteringPoint point = preview.getMeteringPointFactory().createPoint(e.getX(), e.getY());
                camera.getCameraControl().startFocusAndMetering(new FocusMeteringAction.Builder(point).build());
            }
            return true;
        });
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1f));

        filterBar = new HorizontalScrollView(this);
        LinearLayout filters = row();
        for (int i = 0; i < FILTERS.length; i++) {
            final int index = i;
            filterTabs[i] = label(FILTERS[i], v -> setFilter(index));
            // "Dingin" ditaruh tepat setelah "Asli" supaya mudah dipilih
            filters.addView(filterTabs[i], i == FILTERS.length - 1 ? 1 : -1);
        }
        filterTabs[0].setTextColor(YELLOW);
        filterBar.addView(filters);
        root.addView(filterBar, new LinearLayout.LayoutParams(-1, -2));

        exposure = new SeekBar(this);
        exposure.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int value, boolean user) {
                if (!user || camera == null) return;
                int min = camera.getCameraInfo().getExposureState().getExposureCompensationRange().getLower();
                camera.getCameraControl().setExposureCompensationIndex(min + value);
            }
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
        });
        root.addView(exposure, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout modes = row();
        videoTab = label("VIDEO", v -> setMode(true));
        photoTab = label("FOTO", v -> setMode(false));
        photoTab.setTextColor(YELLOW);
        modes.addView(videoTab);
        modes.addView(photoTab);
        root.addView(modes);

        LinearLayout bottom = row();
        bottom.setPadding(0, dp(8), 0, dp(20));
        thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackgroundColor(Color.DKGRAY);
        thumb.setOnClickListener(v -> openLast());
        shutter = new View(this);
        shutter.setBackground(circle(Color.WHITE, Color.GRAY));
        shutter.setOnClickListener(v -> onShutter());
        TextView flip = label("Putar", v -> {
            if (busy()) return;
            front = !front;
            bind();
        });
        bottom.addView(thumb, new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(76), dp(76));
        sp.setMargins(dp(60), 0, dp(60), 0);
        bottom.addView(shutter, sp);
        bottom.addView(flip, new LinearLayout.LayoutParams(dp(56), dp(56)));
        root.addView(bottom);

        setContentView(root);
    }

    private boolean busy() {
        return recording != null || liveClip != null || counting;
    }

    private void setMode(boolean video) {
        if (busy() || video == videoMode) return;
        videoMode = video;
        filterBar.setVisibility(video ? View.INVISIBLE : View.VISIBLE);
        videoTab.setTextColor(video ? YELLOW : Color.WHITE);
        photoTab.setTextColor(video ? Color.WHITE : YELLOW);
        shutter.setBackground(circle(video ? Color.RED : Color.WHITE, Color.GRAY));
        applyPreviewFilter();
        bind();
    }

    private void cycleFlash() {
        flash = flash == ImageCapture.FLASH_MODE_OFF ? ImageCapture.FLASH_MODE_AUTO
                : flash == ImageCapture.FLASH_MODE_AUTO ? ImageCapture.FLASH_MODE_ON
                : ImageCapture.FLASH_MODE_OFF;
        flashBtn.setText(flash == ImageCapture.FLASH_MODE_OFF ? "Flash: Mati"
                : flash == ImageCapture.FLASH_MODE_AUTO ? "Flash: Auto" : "Flash: Nyala");
        if (imageCapture != null) imageCapture.setFlashMode(flash);
        if (recording != null && camera != null)
            camera.getCameraControl().enableTorch(flash == ImageCapture.FLASH_MODE_ON);
    }

    private void setLive(boolean on) {
        live = on;
        liveBtn.setText(on ? "Live: Nyala" : "Live: Mati");
        liveBtn.setTextColor(on ? YELLOW : Color.WHITE);
    }

    private void setZoom(float ratio) {
        if (camera == null) return;
        ZoomState z = camera.getCameraInfo().getZoomState().getValue();
        if (z == null) return;
        float r = Math.max(z.getMinZoomRatio(), Math.min(ratio, z.getMaxZoomRatio()));
        camera.getCameraControl().setZoomRatio(r);
        zoom1.setTextColor(r < 1.5f ? YELLOW : Color.WHITE);
        zoom2.setTextColor(r >= 1.5f ? YELLOW : Color.WHITE);
    }

    private void startCamera() {
        com.google.common.util.concurrent.ListenableFuture<ProcessCameraProvider> future =
                ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                provider = future.get();
                bind();
            } catch (Exception e) {
                toast("Kamera gagal dibuka: " + e.getMessage());
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void bind() {
        if (provider == null) return;
        provider.unbindAll();
        ResolutionSelector size = new ResolutionSelector.Builder()
                .setAspectRatioStrategy(wide
                        ? AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
                        : AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build();
        Preview p = new Preview.Builder().setResolutionSelector(size).build();
        p.setSurfaceProvider(preview.getSurfaceProvider());
        CameraSelector selector = front ? CameraSelector.DEFAULT_FRONT_CAMERA : CameraSelector.DEFAULT_BACK_CAMERA;
        try {
            if (videoMode) {
                imageCapture = null;
                Recorder recorder = new Recorder.Builder()
                        .setAspectRatio(wide ? AspectRatio.RATIO_16_9 : AspectRatio.RATIO_4_3)
                        .setQualitySelector(QualitySelector.from(Quality.FHD,
                                FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD)))
                        .build();
                videoCapture = VideoCapture.withOutput(recorder);
                camera = provider.bindToLifecycle(this, selector, p, videoCapture);
            } else {
                videoCapture = null;
                imageCapture = new ImageCapture.Builder()
                        .setResolutionSelector(size)
                        .setCaptureMode(live ? ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                                : ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .setFlashMode(flash)
                        .build();
                if (live) {
                    videoCapture = VideoCapture.withOutput(new Recorder.Builder()
                            .setQualitySelector(QualitySelector.from(Quality.HD,
                                    FallbackStrategy.lowerQualityOrHigherThan(Quality.HD)))
                            .build());
                    camera = provider.bindToLifecycle(this, selector, p, imageCapture, videoCapture);
                } else {
                    camera = provider.bindToLifecycle(this, selector, p, imageCapture);
                }
            }
        } catch (Exception e) {
            if (live && !videoMode) {
                setLive(false);
                toast("Live tidak didukung di kamera ini");
                bind();
                return;
            }
            toast("Mode ini tidak didukung: " + e.getMessage());
            return;
        }
        ExposureState ex = camera.getCameraInfo().getExposureState();
        Range<Integer> range = ex.getExposureCompensationRange();
        exposure.setEnabled(ex.isExposureCompensationSupported());
        exposure.setMax(range.getUpper() - range.getLower());
        exposure.setProgress(ex.getExposureCompensationIndex() - range.getLower());
        zoom1.setTextColor(YELLOW);
        zoom2.setTextColor(Color.WHITE);
    }

    private void onShutter() {
        if (camera == null || counting || liveClip != null) return;
        if (recording != null) {
            recording.stop();
            return;
        }
        if (timer == 0) capture();
        else {
            counting = true;
            countdown(timer);
        }
    }

    private void countdown(int left) {
        if (left == 0) {
            counting = false;
            status.setText("");
            capture();
            return;
        }
        status.setText(String.valueOf(left));
        handler.postDelayed(() -> countdown(left - 1), 1000);
    }

    private ContentValues values(String mime, String folder) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, "KameraKu_" + System.currentTimeMillis());
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, folder);
        return v;
    }

    private void capture() {
        if (videoMode) record();
        else if (live) takeLivePhoto();
        else takePhoto();
    }

    // Live: klip 3 detik, foto diambil di tengahnya (1,5 detik setelah tombol ditekan)
    private void takeLivePhoto() {
        if (videoCapture == null) return;
        MediaStoreOutputOptions options = new MediaStoreOutputOptions.Builder(
                getContentResolver(), MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                .setContentValues(values("video/mp4", "DCIM/KameraKu"))
                .build();
        PendingRecording pending = videoCapture.getOutput().prepareRecording(this, options);
        if (has(Manifest.permission.RECORD_AUDIO)) pending = pending.withAudioEnabled();
        status.setText("LIVE");
        liveClip = pending.start(ContextCompat.getMainExecutor(this), event -> {
            if (event instanceof VideoRecordEvent.Finalize) {
                liveClip = null;
                status.setText("");
                if (((VideoRecordEvent.Finalize) event).hasError()) toast("Klip Live gagal");
            }
        });
        handler.postDelayed(this::takePhoto, 1500);
        handler.postDelayed(() -> {
            if (liveClip != null) liveClip.stop();
        }, 3000);
    }

    private void takePhoto() {
        if (imageCapture == null) return;
        if (filter != 0) {
            takeFilteredPhoto(filter);
            return;
        }
        ImageCapture.OutputFileOptions options = new ImageCapture.OutputFileOptions.Builder(
                getContentResolver(), MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                values("image/jpeg", "DCIM/KameraKu")).build();
        imageCapture.takePicture(options, ContextCompat.getMainExecutor(this),
                new ImageCapture.OnImageSavedCallback() {
                    public void onImageSaved(ImageCapture.OutputFileResults r) {
                        showLast(r.getSavedUri());
                        toast("Foto tersimpan");
                    }
                    public void onError(ImageCaptureException e) {
                        toast("Gagal memotret: " + e.getMessage());
                    }
                });
    }

    private void setFilter(int index) {
        filter = index;
        for (int i = 0; i < filterTabs.length; i++)
            filterTabs[i].setTextColor(i == index ? YELLOW : Color.WHITE);
        applyPreviewFilter();
    }

    private static Paint filterPaint(int index) {
        ColorMatrix m = new ColorMatrix();
        if (index >= 1 && index <= 3) {            // Vivid
            m.setSaturation(1.35f);
            m.postConcat(contrast(1.1f, 0));
        } else if (index >= 4 && index <= 6) {     // Dramatis
            m.setSaturation(0.8f);
            m.postConcat(contrast(1.3f, -6));
        } else if (index == 7) {                   // Mono
            m.setSaturation(0f);
        } else if (index == 8) {                   // Silvertone
            m.setSaturation(0f);
            m.postConcat(contrast(1.15f, 14));
        } else if (index == 9) {                   // Noir
            m.setSaturation(0f);
            m.postConcat(contrast(1.45f, -18));
        }
        if (index == 10) {                         // Dingin: bayangan biru, kontras tegas
            m.setSaturation(1.1f);
            m.postConcat(new ColorMatrix(new float[]{
                    1.08f, 0, 0, 0, -12,
                    0, 1.07f, 0, 0, -9,
                    0, 0, 0.96f, 0, 22,
                    0, 0, 0, 1, 0}));
        }
        if (index == 2 || index == 5) m.postConcat(tint(1.09f, 1.01f, 0.89f));
        if (index == 3 || index == 6) m.postConcat(tint(0.90f, 1.0f, 1.11f));
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        paint.setColorFilter(new ColorMatrixColorFilter(m));
        return paint;
    }

    private static ColorMatrix contrast(float c, float light) {
        float t = 128 * (1 - c) + light;
        return new ColorMatrix(new float[]{
                c, 0, 0, 0, t,
                0, c, 0, 0, t,
                0, 0, c, 0, t,
                0, 0, 0, 1, 0});
    }

    private static ColorMatrix tint(float r, float g, float b) {
        ColorMatrix m = new ColorMatrix();
        m.setScale(r, g, b, 1f);
        return m;
    }

    private void applyPreviewFilter() {
        if (videoMode || filter == 0) preview.setLayerType(View.LAYER_TYPE_NONE, null);
        else preview.setLayerType(View.LAYER_TYPE_HARDWARE, filterPaint(filter));
    }

    private void takeFilteredPhoto(int chosen) {
        imageCapture.takePicture(worker, new ImageCapture.OnImageCapturedCallback() {
            @Override
            public void onCaptureSuccess(ImageProxy image) {
                try {
                    int rotation = image.getImageInfo().getRotationDegrees();
                    ByteBuffer buffer = image.getPlanes()[0].getBuffer();
                    byte[] jpeg = new byte[buffer.remaining()];
                    buffer.get(jpeg);
                    Uri uri = saveFiltered(jpeg, rotation, chosen);
                    runOnUiThread(() -> {
                        showLast(uri);
                        toast("Foto tersimpan");
                    });
                } catch (Exception | OutOfMemoryError e) {
                    runOnUiThread(() -> toast("Gagal menyimpan filter"));
                } finally {
                    image.close();
                }
            }

            @Override
            public void onError(ImageCaptureException e) {
                runOnUiThread(() -> toast("Gagal memotret: " + e.getMessage()));
            }
        });
    }

    private Uri saveFiltered(byte[] jpeg, int rotation, int chosen) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
        // Batasi sekitar 13 MP supaya memori HP cukup
        o.inSampleSize = 1;
        while ((long) (o.outWidth / o.inSampleSize) * (o.outHeight / o.inSampleSize) > 13_000_000L)
            o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        Bitmap source = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);

        Matrix turn = new Matrix();
        turn.postRotate(rotation);
        boolean sideways = rotation % 180 != 0;
        Bitmap result = Bitmap.createBitmap(
                sideways ? source.getHeight() : source.getWidth(),
                sideways ? source.getWidth() : source.getHeight(),
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        canvas.translate(result.getWidth() / 2f, result.getHeight() / 2f);
        turn.preTranslate(-source.getWidth() / 2f, -source.getHeight() / 2f);
        canvas.drawBitmap(source, turn, filterPaint(chosen));
        source.recycle();

        Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                values("image/jpeg", "DCIM/KameraKu"));
        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
            if (!result.compress(Bitmap.CompressFormat.JPEG, 95, out))
                throw new IllegalStateException("kompres gagal");
        } catch (Exception e) {
            getContentResolver().delete(uri, null, null);
            throw e;
        } finally {
            result.recycle();
        }
        return uri;
    }

    private void record() {
        if (videoCapture == null) return;
        MediaStoreOutputOptions options = new MediaStoreOutputOptions.Builder(
                getContentResolver(), MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                .setContentValues(values("video/mp4", "DCIM/KameraKu"))
                .build();
        PendingRecording pending = videoCapture.getOutput().prepareRecording(this, options);
        if (has(Manifest.permission.RECORD_AUDIO)) pending = pending.withAudioEnabled();
        if (flash == ImageCapture.FLASH_MODE_ON) camera.getCameraControl().enableTorch(true);
        recording = pending.start(ContextCompat.getMainExecutor(this), event -> {
            if (event instanceof VideoRecordEvent.Status) {
                long s = event.getRecordingStats().getRecordedDurationNanos() / 1_000_000_000L;
                status.setText(String.format("%02d:%02d", s / 60, s % 60));
            } else if (event instanceof VideoRecordEvent.Finalize) {
                VideoRecordEvent.Finalize done = (VideoRecordEvent.Finalize) event;
                Uri uri = done.getOutputResults().getOutputUri();
                if (!Uri.EMPTY.equals(uri)) {
                    showLast(uri);
                    toast("Video tersimpan");
                } else toast("Rekaman gagal");
                recording = null;
                status.setText("");
                camera.getCameraControl().enableTorch(false);
            }
        });
    }

    private void showLast(Uri uri) {
        if (uri == null) return;
        lastUri = uri;
        try {
            thumb.setImageBitmap(getContentResolver().loadThumbnail(uri, new android.util.Size(200, 200), null));
        } catch (Exception ignored) { }
    }

    private void openLast() {
        if (lastUri == null) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, lastUri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) {
            toast("Tidak ada aplikasi galeri");
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        handler.removeCallbacksAndMessages(null);
        counting = false;
        status.setText("");
        if (recording != null) recording.stop();
        if (liveClip != null) liveClip.stop();
    }
}
