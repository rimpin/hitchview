package com.tacoma.hitchview;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;

/**
 * Shows the rear camera on demand, flipped the right way up. The stock Rear View app ignores the
 * stereo's Rear Mirror setting.
 *
 * The stereo's own backup view (camerad) needs the same camera. When reverse is selected, camerad's
 * first open attempt fails and tears down our session; its retry about 0.3 s later succeeds. If we
 * call release() after that, the camera HAL also kills camerad's session and the backup picture
 * FREEZES. So never release the camera while in reverse: hold it, and release once reverse is over.
 */
@SuppressWarnings("deprecation")
public class MainActivity extends Activity implements TextureView.SurfaceTextureListener {
    private static final String TAG = "HitchView";
    private static final int REAR_CAMERA = 1;
    private static final int WIDTH = 1920, HEIGHT = 1080;
    private static final String[] FLIP_NAMES = {"Normal", "\u2190 \u2192", "\u2191 \u2193", "\u2190 \u2192 \u2191 \u2193"};
    private static final int DEFAULT_FLIP = 2; // same numbering as the stereo's Rear Mirror menu
    private static final int RETRY_MS = 700, MAX_TRIES = 6;

    private final Handler main = new Handler(Looper.getMainLooper());
    private TextureView view;
    private TextView message, flipButton;
    private Camera camera;
    private boolean resumed;
    private int flip, tries;

    /**
     * Must be out of reverse this long before release, so camerad has closed the camera first. Long
     * because the reverse signal can drop out and return within about 1.3 s while shifting.
     */
    private static final int SAFE_MS = 5000;
    private static final Handler holder = new Handler(Looper.getMainLooper());
    /** Cameras not yet safe to release. Static so that neither the activity's end nor GC releases them. */
    private static final ArrayList<Camera> held = new ArrayList<>();
    private static long lastReverse;

    private static final Runnable releaseWhenSafe = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis();
            if (reversing()) lastReverse = now;
            if (now - lastReverse < SAFE_MS) {
                holder.postDelayed(this, 100);
                return;
            }
            for (Camera c : held) c.release();
            Log.i(TAG, "released " + held.size() + " held camera(s)");
            held.clear();
        }
    };

    private static void hold(Camera c) {
        held.add(c);
        lastReverse = SystemClock.uptimeMillis();
        holder.removeCallbacks(releaseWhenSafe);
        holder.post(releaseWhenSafe);
    }

    private final Runnable reversePoll = new Runnable() {
        @Override public void run() {
            if (camera != null && reversing()) {
                Log.i(TAG, "reverse selected, leaving the camera to the backup view");
                yieldCamera();
                return;
            }
            main.postDelayed(this, 50);
        }
    };
    /** Closes the screen after the held camera is released; staying open until then keeps us alive. */
    private final Runnable finishWhenReleased = new Runnable() {
        @Override public void run() {
            if (held.isEmpty()) finish(); else main.postDelayed(this, 200);
        }
    };
    private final Runnable open = this::openCamera;
    private final Runnable hideButton = () -> flipButton.setVisibility(View.GONE);

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        flip = getPreferences(MODE_PRIVATE).getInt("flip", DEFAULT_FLIP);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        view = new TextureView(this);
        view.setSurfaceTextureListener(this);
        root.addView(view);

        message = new TextView(this);
        message.setTextColor(Color.WHITE);
        message.setTextSize(24);
        message.setGravity(Gravity.CENTER);
        root.addView(message);

        flipButton = new TextView(this);
        flipButton.setTextColor(Color.WHITE);
        flipButton.setTextSize(24);
        flipButton.setPadding(40, 28, 40, 28);
        flipButton.setBackgroundColor(0xB0000000);
        flipButton.setVisibility(View.GONE);
        flipButton.setOnClickListener(v -> {
            flip = (flip + 1) % 4;
            getPreferences(MODE_PRIVATE).edit().putInt("flip", flip).apply();
            applyFlip();
            showButton();
        });
        root.addView(flipButton, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        root.setOnClickListener(v -> showButton());
        setContentView(root);

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.CAMERA}, 1);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        tries = 0;
        main.post(reversePoll);
        openCamera();
    }

    @Override protected void onPause() {
        resumed = false;
        main.removeCallbacksAndMessages(null);
        closeCamera();
        super.onPause();
    }

    /** Stops using the camera without releasing it. */
    private void yieldCamera() {
        if (camera == null) return;
        Camera c = camera;
        camera = null;
        main.removeCallbacksAndMessages(null);
        hold(c);
        main.post(finishWhenReleased);
    }

    private void openCamera() {
        main.removeCallbacks(open);
        if (!resumed || camera != null || !view.isAvailable()
                || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        if (reversing() || !held.isEmpty()) {
            main.postDelayed(open, RETRY_MS);
            return;
        }
        try {
            camera = Camera.open(REAR_CAMERA);
            camera.setErrorCallback((error, c) -> {
                // The backup view took the camera, or it failed: never fight for it.
                Log.w(TAG, "camera error " + error);
                yieldCamera();
            });
            Camera.Parameters p = camera.getParameters();
            p.setPreviewSize(WIDTH, HEIGHT);
            camera.setParameters(p);
            camera.setDisplayOrientation(0);
            SurfaceTexture texture = view.getSurfaceTexture();
            texture.setDefaultBufferSize(WIDTH, HEIGHT);
            camera.setPreviewTexture(texture);
            camera.startPreview();
            applyFlip();
            message.setText("");
            Log.i(TAG, "preview started, flip " + flip);
        } catch (Exception e) {
            Log.w(TAG, "could not start camera, try " + tries, e);
            closeCamera();
            if (++tries < MAX_TRIES) {
                message.setText("Starting camera\u2026");
                main.postDelayed(open, RETRY_MS);
            } else {
                message.setText("The rear camera isn't available.\nGo back and open Hitch View again.");
            }
        }
    }

    private void closeCamera() {
        if (camera == null) return;
        Camera c = camera;
        camera = null;
        if (reversing()) {
            hold(c);
            return;
        }
        try {
            c.setErrorCallback(null);
            c.stopPreview();
        } catch (RuntimeException e) {
            Log.w(TAG, "stop", e);
        }
        c.release();
    }

    private void applyFlip() {
        Matrix m = new Matrix();
        m.setScale((flip & 1) != 0 ? -1 : 1, (flip & 2) != 0 ? -1 : 1, view.getWidth() / 2f, view.getHeight() / 2f);
        view.setTransform(m);
        view.invalidate();
    }

    private void showButton() {
        flipButton.setText("Flip: " + FLIP_NAMES[flip]);
        flipButton.setVisibility(View.VISIBLE);
        main.removeCallbacks(hideButton);
        main.postDelayed(hideButton, 4000);
    }

    /** True in reverse gear. The first flag is set before camerad opens the camera, the second after. */
    private static boolean reversing() {
        return "start".equals(property("runtime.backcar.status")) || "1".equals(property("sys.rev_preview.status"));
    }

    private static String property(String name) {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, name);
        } catch (ReflectiveOperationException e) {
            return "";
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        openCamera();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) { openCamera(); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) { applyFlip(); }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { closeCamera(); return true; }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture s) { }
}
