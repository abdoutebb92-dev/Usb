package dev.abdoutebb92.x6886receiver;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setGravity(Gravity.CENTER); root.setPadding(28,28,28,28); root.setBackgroundColor(Color.rgb(15,20,30));
        TextView title = new TextView(this); title.setText("X6886 Desktop Receiver"); title.setTextColor(Color.WHITE); title.setTextSize(24); root.addView(title);
        TextView info = new TextView(this); info.setText("Receiver shell is installed.\n\nNext milestone: pair with the sender over local Wi-Fi and decode its H.264 stream."); info.setTextColor(Color.LTGRAY); info.setTextSize(16); info.setGravity(Gravity.CENTER); info.setPadding(0,24,0,0); root.addView(info);
        setContentView(root);
    }
}
