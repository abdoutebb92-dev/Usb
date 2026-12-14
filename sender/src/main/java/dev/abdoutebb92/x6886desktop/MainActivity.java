package dev.abdoutebb92.x6886desktop;

import android.app.Activity;
import android.app.Presentation;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.Display;
import android.view.Surface;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.graphics.Color;

public class MainActivity extends Activity {
    private static final String TAG = "X6886Desktop";
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private DesktopPresentation presentation;
    private TextView status;
    private boolean stopping;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 32, 24, 24);
        root.setBackgroundColor(Color.rgb(18, 22, 31));

        TextView title = new TextView(this);
        title.setText("X6886 Desktop");
        title.setTextSize(26);
        title.setTextColor(Color.WHITE);
        root.addView(title);

        status = new TextView(this);
        status.setText("Virtual desktop is stopped");
        status.setTextColor(Color.LTGRAY);
        status.setPadding(0, 20, 0, 20);
        root.addView(status);

        Button start = new Button(this);
        start.setText("Start virtual desktop");
        start.setOnClickListener(v -> startDesktop());
        root.addView(start);

        Button stop = new Button(this);
        stop.setText("Stop");
        stop.setOnClickListener(v -> stopDesktop());
        root.addView(stop);

        setContentView(root);
    }

    private void startDesktop() {
        if (virtualDisplay != null) {
            status.setText("Desktop is already running.");
            return;
        }

        try {
            final int width = 1920;
            final int height = 1080;
            final int densityDpi = 160;

            imageReader = ImageReader.newInstance(
                width, height, android.graphics.PixelFormat.RGBA_8888, 3
            );

            // Drain frames so the ImageReader queue cannot fill up.
            imageReader.setOnImageAvailableListener(reader -> {
                Image image = null;
                try {
                    image = reader.acquireLatestImage();
                } catch (IllegalStateException e) {
                    Log.w(TAG, "Could not acquire virtual display frame", e);
                } finally {
                    if (image != null) image.close();
                }
            }, new Handler(Looper.getMainLooper()));

            int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
                      | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY;

            DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
            Surface surface = imageReader.getSurface();
            virtualDisplay = dm.createVirtualDisplay(
                "X6886Desktop", width, height, densityDpi, surface, flags
            );

            if (virtualDisplay == null) {
                throw new IllegalStateException("Android returned a null VirtualDisplay");
            }

            Display display = virtualDisplay.getDisplay();
            if (display == null) {
                throw new IllegalStateException("VirtualDisplay has no Display object");
            }

            presentation = new DesktopPresentation(this, display);
            presentation.show();

            status.setText("RUNNING\nVirtual display ID: " + display.getDisplayId()
                + "\nResolution: 1920 x 1080\nPresentation is active.");
            Log.i(TAG, "Virtual desktop started, displayId=" + display.getDisplayId());

        } catch (Exception e) {
            Log.e(TAG, "Failed to start virtual desktop", e);
            String message = e.getClass().getSimpleName() + ": " + e.getMessage();
            releaseDesktop();
            status.setText("START FAILED\n" + message);
        }
    }

    private void releaseDesktop() {
        stopping = true;
        if (presentation != null) {
            try { presentation.dismiss(); } catch (Exception e) {
                Log.w(TAG, "Presentation dismiss failed", e);
            }
            presentation = null;
        }
        if (virtualDisplay != null) {
            try { virtualDisplay.release(); } catch (Exception e) {
                Log.w(TAG, "VirtualDisplay release failed", e);
            }
            virtualDisplay = null;
        }
        if (imageReader != null) {
            try { imageReader.setOnImageAvailableListener(null, null); } catch (Exception ignored) {}
            try { imageReader.close(); } catch (Exception ignored) {}
            imageReader = null;
        }
        stopping = false;
    }

    private void stopDesktop() {
        releaseDesktop();
        if (status != null) status.setText("Virtual desktop is stopped");
    }

    @Override protected void onDestroy() {
        releaseDesktop();
        super.onDestroy();
    }

    private static class DesktopPresentation extends Presentation {
        DesktopPresentation(Activity context, Display display) {
            super(context, display);
        }

        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            LinearLayout desktop = new LinearLayout(getContext());
            desktop.setOrientation(LinearLayout.VERTICAL);
            desktop.setPadding(48, 36, 48, 36);
            desktop.setBackgroundColor(Color.rgb(25, 32, 47));

            TextView bar = new TextView(getContext());
            bar.setText("X6886 DESKTOP     •     Wi-Fi desktop session");
            bar.setTextColor(Color.WHITE);
            bar.setTextSize(20);
            bar.setPadding(20, 18, 20, 18);
            bar.setBackgroundColor(Color.rgb(38, 49, 70));
            desktop.addView(bar);

            TextView welcome = new TextView(getContext());
            welcome.setText("Welcome\n\nVirtual secondary display is active.\n\nNext: H.264 streaming, receiver pairing and remote input.");
            welcome.setTextColor(Color.WHITE);
            welcome.setTextSize(26);
            welcome.setGravity(Gravity.CENTER);
            desktop.addView(welcome, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1
            ));
            setContentView(desktop);
        }
    }
}
