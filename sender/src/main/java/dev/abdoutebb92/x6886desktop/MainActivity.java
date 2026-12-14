package dev.abdoutebb92.x6886desktop;

import android.app.Activity;
import android.app.Presentation;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.ImageReader;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.Display;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.graphics.Color;

public class MainActivity extends Activity {
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private DesktopPresentation presentation;
    private TextView status;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL); root.setPadding(24, 32, 24, 24);
        root.setBackgroundColor(Color.rgb(18, 22, 31));
        TextView title = new TextView(this); title.setText("X6886 Desktop"); title.setTextSize(26); title.setTextColor(Color.WHITE);
        root.addView(title);
        status = new TextView(this); status.setText("Virtual desktop is stopped"); status.setTextColor(Color.LTGRAY); status.setPadding(0,20,0,20); root.addView(status);
        Button start = new Button(this); start.setText("Start virtual desktop"); start.setOnClickListener(v -> startDesktop()); root.addView(start);
        Button stop = new Button(this); stop.setText("Stop"); stop.setOnClickListener(v -> stopDesktop()); root.addView(stop);
        setContentView(root);
    }

    private void startDesktop() {
        if (virtualDisplay != null) return;
        try {
            int width = 1920, height = 1080, density = 160;
            imageReader = ImageReader.newInstance(width, height, android.graphics.PixelFormat.RGBA_8888, 3);
            virtualDisplay = ((DisplayManager)getSystemService(DISPLAY_SERVICE)).createVirtualDisplay(
                "X6886Desktop", width, height, density, imageReader.getSurface(),
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION);
            Display display = virtualDisplay.getDisplay();
            presentation = new DesktopPresentation(this, display);
            presentation.show();
            status.setText("Running: virtual display " + display.getDisplayId() + " (1920 × 1080).\nThis is a real secondary display; video transport is the next milestone.");
        } catch (Exception e) { status.setText("Could not start: " + e.getClass().getSimpleName() + ": " + e.getMessage()); stopDesktop(); }
    }

    private void stopDesktop() {
        if (presentation != null) { presentation.dismiss(); presentation = null; }
        if (virtualDisplay != null) { virtualDisplay.release(); virtualDisplay = null; }
        if (imageReader != null) { imageReader.close(); imageReader = null; }
        if (status != null) status.setText("Virtual desktop is stopped");
    }
    @Override protected void onDestroy() { stopDesktop(); super.onDestroy(); }

    private static class DesktopPresentation extends Presentation {
        DesktopPresentation(Activity context, Display display) { super(context, display); }
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            LinearLayout desktop = new LinearLayout(getContext()); desktop.setOrientation(LinearLayout.VERTICAL);
            desktop.setPadding(48, 36, 48, 36); desktop.setBackgroundColor(Color.rgb(25, 32, 47));
            TextView bar = new TextView(getContext()); bar.setText("X6886 DESKTOP     •     Wi-Fi desktop session"); bar.setTextColor(Color.WHITE); bar.setTextSize(20); bar.setPadding(20,18,20,18); bar.setBackgroundColor(Color.rgb(38,49,70)); desktop.addView(bar);
            TextView welcome = new TextView(getContext()); welcome.setText("Welcome\n\nVirtual secondary display is active.\n\nNext: H.264 streaming, receiver pairing and remote input."); welcome.setTextColor(Color.WHITE); welcome.setTextSize(26); welcome.setGravity(Gravity.CENTER); desktop.addView(welcome, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            setContentView(desktop);
        }
    }
}
