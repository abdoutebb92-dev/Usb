package dev.abdoutebb92.x6886desktop;

import android.app.Activity;
import android.app.Presentation;
import android.graphics.Color;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Bundle;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.Surface;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final String TAG="X6886Desktop";
    private static final int PORT=5000, WIDTH=1280, HEIGHT=720;
    private VirtualDisplay virtualDisplay;
    private Presentation presentation;
    private MediaCodec encoder;
    private Surface encoderSurface;
    private ServerSocket serverSocket;
    private volatile Socket client;
    private volatile boolean running;
    private volatile byte[] formatPacket;
    private final Object outputLock=new Object();
    private TextView status;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24,32,24,24); root.setBackgroundColor(Color.rgb(18,22,31));
        TextView title=new TextView(this); title.setText("X6886 Desktop Sender"); title.setTextSize(25); title.setTextColor(Color.WHITE); root.addView(title);
        status=new TextView(this); status.setTextColor(Color.LTGRAY); status.setTextSize(16); status.setPadding(0,22,0,22); status.setText("Stopped"); root.addView(status);
        Button start=new Button(this); start.setText("Start desktop + Wi-Fi stream"); start.setOnClickListener(v->startDesktop()); root.addView(start);
        Button stop=new Button(this); stop.setText("Stop"); stop.setOnClickListener(v->stopDesktop()); root.addView(stop);
        setContentView(root);
    }

    private void startDesktop() {
        if(running) return;
        try {
            MediaFormat f=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,WIDTH,HEIGHT);
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            f.setInteger(MediaFormat.KEY_BIT_RATE,4_000_000);
            f.setInteger(MediaFormat.KEY_FRAME_RATE,30);
            f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
            encoder=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            encoder.configure(f,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoderSurface=encoder.createInputSurface();
            encoder.start();

            DisplayManager dm=(DisplayManager)getSystemService(DISPLAY_SERVICE);
            virtualDisplay=dm.createVirtualDisplay("X6886Desktop",WIDTH,HEIGHT,160,encoderSurface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY);
            if(virtualDisplay==null) throw new IllegalStateException("VirtualDisplay creation returned null");
            Display display=virtualDisplay.getDisplay();
            presentation=new DesktopPresentation(this,display); presentation.show();

            serverSocket=new ServerSocket(PORT);
            running=true;
            new Thread(this::acceptClients,"X6886-Accept").start();
            new Thread(this::drainEncoder,"X6886-Encoder").start();
            status.setText("STREAMING READY\nWi-Fi IP: "+getWifiIp()+"\nPort: "+PORT+"\nOn Receiver enter this IP and tap Connect.");
        } catch(Exception e) {
            Log.e(TAG,"Start failed",e); status.setText("START FAILED: "+e.getClass().getSimpleName()+"\n"+e.getMessage()); stopDesktop();
        }
    }

    private String getWifiIp() {
        try {
            android.net.wifi.WifiManager wm=(android.net.wifi.WifiManager)getApplicationContext().getSystemService(WIFI_SERVICE);
            int ip=wm.getConnectionInfo().getIpAddress();
            return String.format(Locale.US,"%d.%d.%d.%d",ip&255,(ip>>8)&255,(ip>>16)&255,(ip>>24)&255);
        } catch(Exception e) { return "Check phone Wi-Fi details"; }
    }

    private void acceptClients() {
        while(running) {
            try {
                Socket s=serverSocket.accept(); s.setTcpNoDelay(true);
                Socket old=client; if(old!=null) try{old.close();}catch(Exception ignored){}
                client=s;
                byte[] fp=formatPacket; if(fp!=null) writePacket(1,fp);
                runOnUiThread(()->status.setText("CONNECTED\nWi-Fi IP: "+getWifiIp()+"\nPort: "+PORT+"\nReceiver connected."));
            } catch(IOException e) { if(running) Log.e(TAG,"Accept failed",e); }
        }
    }

    private void drainEncoder() {
        MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
        while(running) {
            try {
                int index=encoder.dequeueOutputBuffer(info,10000);
                if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat out=encoder.getOutputFormat();
                    ByteBuffer c0=out.getByteBuffer("csd-0"), c1=out.getByteBuffer("csd-1");
                    byte[] a=bytes(c0), b=bytes(c1);
                    java.io.ByteArrayOutputStream bos=new java.io.ByteArrayOutputStream();
                    DataOutputStream d=new DataOutputStream(bos);
                    d.writeInt(WIDTH); d.writeInt(HEIGHT); d.writeInt(a.length); d.write(a); d.writeInt(b.length); d.write(b); d.flush();
                    formatPacket=bos.toByteArray(); writePacket(1,formatPacket);
                } else if(index>=0) {
                    ByteBuffer buf=encoder.getOutputBuffer(index);
                    if(buf!=null && info.size>0) {
                        buf.position(info.offset); buf.limit(info.offset+info.size);
                        byte[] data=new byte[info.size]; buf.get(data);
                        if((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0) {
                            java.io.ByteArrayOutputStream bos=new java.io.ByteArrayOutputStream();
                            DataOutputStream d=new DataOutputStream(bos); d.writeInt(info.flags); d.writeLong(info.presentationTimeUs); d.write(data); d.flush();
                            writePacket(2,bos.toByteArray());
                        }
                    }
                    encoder.releaseOutputBuffer(index,false);
                }
            } catch(Exception e) { if(running) Log.e(TAG,"Encoder stream error",e); }
        }
    }

    private byte[] bytes(ByteBuffer source) {
        if(source==null) return new byte[0];
        ByteBuffer b=source.duplicate(); byte[] a=new byte[b.remaining()]; b.get(a); return a;
    }

    private void writePacket(int type,byte[] payload) {
        Socket s=client; if(s==null || s.isClosed()) return;
        synchronized(outputLock) {
            try {
                DataOutputStream out=new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
                out.writeByte(type); out.writeInt(payload.length); out.write(payload); out.flush();
            } catch(IOException e) { Log.w(TAG,"Receiver disconnected",e); try{s.close();}catch(Exception ignored){} if(client==s) client=null; }
        }
    }

    private void stopDesktop() {
        running=false;
        try{if(serverSocket!=null)serverSocket.close();}catch(Exception ignored){} serverSocket=null;
        try{if(client!=null)client.close();}catch(Exception ignored){} client=null;
        if(presentation!=null){try{presentation.dismiss();}catch(Exception ignored){} presentation=null;}
        if(virtualDisplay!=null){try{virtualDisplay.release();}catch(Exception ignored){} virtualDisplay=null;}
        if(encoder!=null){try{encoder.stop();}catch(Exception ignored){} try{encoder.release();}catch(Exception ignored){} encoder=null;}
        if(encoderSurface!=null){try{encoderSurface.release();}catch(Exception ignored){} encoderSurface=null;}
        formatPacket=null;
        if(status!=null)status.setText("Stopped");
    }
    @Override protected void onDestroy(){stopDesktop();super.onDestroy();}

    private static class DesktopPresentation extends Presentation {
        DesktopPresentation(Activity c,Display d){super(c,d);}
        @Override protected void onCreate(Bundle b){
            super.onCreate(b); LinearLayout root=new LinearLayout(getContext()); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(36,28,36,28); root.setBackgroundColor(Color.rgb(25,32,47));
            TextView bar=new TextView(getContext()); bar.setText("X6886 DESKTOP     •     Wi-Fi session"); bar.setTextColor(Color.WHITE); bar.setTextSize(20); bar.setPadding(18,16,18,16); bar.setBackgroundColor(Color.rgb(38,49,70)); root.addView(bar);
            TextView welcome=new TextView(getContext()); welcome.setText("Virtual desktop is live\n\nConnect the Receiver over the same Wi-Fi network."); welcome.setTextColor(Color.WHITE); welcome.setTextSize(25); welcome.setGravity(Gravity.CENTER);
            root.addView(welcome,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1)); setContentView(root);
        }
    }
}