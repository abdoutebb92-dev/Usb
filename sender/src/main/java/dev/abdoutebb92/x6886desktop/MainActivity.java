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
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.Surface;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.Enumeration;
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
    private DataOutputStream clientOut;
    private volatile boolean running;
    private volatile byte[] formatPacket;
    private final Object outputLock=new Object();
    private volatile long framesEncoded=0, framesSent=0;
    private volatile String encoderState="Starting";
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
            framesEncoded=framesSent=0; formatPacket=null; encoderState="Configuring H.264";
            MediaFormat f=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,WIDTH,HEIGHT);
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            f.setInteger(MediaFormat.KEY_BIT_RATE,3_000_000);
            f.setInteger(MediaFormat.KEY_FRAME_RATE,30);
            f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
            encoder=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            encoder.configure(f,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoderSurface=encoder.createInputSurface();
            encoder.start(); encoderState="Encoder started; creating virtual display";

            DisplayManager dm=(DisplayManager)getSystemService(DISPLAY_SERVICE);
            virtualDisplay=dm.createVirtualDisplay("X6886Desktop",WIDTH,HEIGHT,160,encoderSurface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY);
            if(virtualDisplay==null) throw new IllegalStateException("VirtualDisplay creation returned null");
            presentation=new DesktopPresentation(this,virtualDisplay.getDisplay());
            presentation.show();

            serverSocket=new ServerSocket(PORT);
            running=true;
            new Thread(this::acceptClients,"X6886-Accept").start();
            new Thread(this::drainEncoder,"X6886-Encoder").start();
            status.setText("STREAMING READY\nWi-Fi IP: "+getWifiIp()+"\nPort: "+PORT+"\nWaiting for Receiver...");
        } catch(Exception e) {
            Log.e(TAG,"Start failed",e); status.setText("START FAILED: "+e.getClass().getSimpleName()+"\n"+e.getMessage()); stopDesktop();
        }
    }

    private String getWifiIp() {
        try {
            for(Enumeration<NetworkInterface> en=NetworkInterface.getNetworkInterfaces();en.hasMoreElements();) {
                NetworkInterface ni=en.nextElement();
                for(Enumeration<java.net.InetAddress> ae=ni.getInetAddresses();ae.hasMoreElements();) {
                    java.net.InetAddress a=ae.nextElement();
                    if(a instanceof Inet4Address && !a.isLoopbackAddress() && ni.isUp())
                        return a.getHostAddress();
                }
            }
        } catch(Exception e) { Log.w(TAG,"IP lookup failed",e); }
        return "Check phone Wi-Fi details";
    }

    private void acceptClients() {
        while(running) {
            try {
                Socket s=serverSocket.accept(); s.setTcpNoDelay(true);
                s.setKeepAlive(true);
                synchronized(outputLock) {
                    Socket old=client; if(old!=null) try{old.close();}catch(Exception ignored){}
                    client=s;
                    clientOut=new DataOutputStream(new BufferedOutputStream(s.getOutputStream(),256*1024));
                    byte[] fp=formatPacket;
                    if(fp!=null) writePacketLocked(1,fp);
                }
                try {
                    if(encoder!=null) { Bundle p=new Bundle(); p.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME,0); encoder.setParameters(p); }
                } catch(Exception e) { Log.w(TAG,"Could not request key frame",e); }
                runOnUiThread(()->updateStatus("CONNECTED"));
            } catch(IOException e) { if(running) Log.e(TAG,"Accept failed",e); }
        }
    }

    private void drainEncoder() {
        MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
        long lastUi=0;
        while(running) {
            try {
                MediaCodec enc=encoder; if(enc==null) break;
                int index=enc.dequeueOutputBuffer(info,10000);
                if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat out=enc.getOutputFormat();
                    byte[] a=bytes(out.getByteBuffer("csd-0"));
                    byte[] b=bytes(out.getByteBuffer("csd-1"));
                    ByteArrayOutputStream bos=new ByteArrayOutputStream();
                    DataOutputStream d=new DataOutputStream(bos);
                    d.writeInt(WIDTH); d.writeInt(HEIGHT); d.writeInt(a.length); d.write(a); d.writeInt(b.length); d.write(b); d.flush();
                    formatPacket=bos.toByteArray();
                    writePacket(1,formatPacket);
                    encoderState="H.264 format ready";
                    Log.i(TAG,"Encoder output format ready; csd0="+a.length+" csd1="+b.length);
                } else if(index>=0) {
                    try {
                        ByteBuffer buf=enc.getOutputBuffer(index);
                        if(buf!=null && info.size>0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0) {
                            buf.position(info.offset); buf.limit(info.offset+info.size);
                            byte[] data=new byte[info.size]; buf.get(data);
                            ByteArrayOutputStream bos=new ByteArrayOutputStream(data.length+12);
                            DataOutputStream d=new DataOutputStream(bos);
                            d.writeInt(info.flags); d.writeLong(info.presentationTimeUs); d.write(data); d.flush();
                            framesEncoded++;
                            if(writePacket(2,bos.toByteArray())) framesSent++;
                        }
                    } finally { enc.releaseOutputBuffer(index,false); }
                    long now=System.currentTimeMillis();
                    if(now-lastUi>1000) { lastUi=now; updateStatus(client==null?"STREAMING READY":"CONNECTED"); }
                }
            } catch(Exception e) {
                encoderState="Encoder error: "+e.getClass().getSimpleName()+": "+e.getMessage();
                Log.e(TAG,"Encoder stream error",e);
                updateStatus("VIDEO ERROR");
                try { Thread.sleep(250); } catch(InterruptedException ignored) { Thread.currentThread().interrupt(); break; }
            }
        }
    }

    private byte[] bytes(ByteBuffer source) {
        if(source==null) return new byte[0];
        ByteBuffer b=source.duplicate(); byte[] a=new byte[b.remaining()]; b.get(a); return a;
    }

    private boolean writePacket(int type,byte[] payload) {
        synchronized(outputLock) { return writePacketLocked(type,payload); }
    }

    private boolean writePacketLocked(int type,byte[] payload) {
        DataOutputStream out=clientOut; Socket s=client;
        if(out==null || s==null || s.isClosed()) return false;
        try {
            out.writeByte(type); out.writeInt(payload.length); out.write(payload); out.flush();
            return true;
        } catch(IOException e) {
            Log.w(TAG,"Receiver write failed",e);
            try{s.close();}catch(Exception ignored){}
            if(client==s){client=null;clientOut=null;}
            runOnUiThread(()->updateStatus("Receiver disconnected"));
            return false;
        }
    }

    private void updateStatus(String state) {
        runOnUiThread(()->{
            if(status!=null && running)
                status.setText(state+"\nWi-Fi IP: "+getWifiIp()+"  Port: "+PORT+
                    "\nEncoder: "+encoderState+"\nFrames encoded: "+framesEncoded+
                    "\nFrames sent: "+framesSent);
        });
    }

    private void stopDesktop() {
        running=false;
        try{if(serverSocket!=null)serverSocket.close();}catch(Exception ignored){} serverSocket=null;
        synchronized(outputLock) {
            try{if(clientOut!=null)clientOut.close();}catch(Exception ignored){}
            try{if(client!=null)client.close();}catch(Exception ignored){}
            clientOut=null; client=null;
        }
        if(presentation!=null){try{presentation.dismiss();}catch(Exception ignored){} presentation=null;}
        if(virtualDisplay!=null){try{virtualDisplay.release();}catch(Exception ignored){} virtualDisplay=null;}
        if(encoder!=null){try{encoder.stop();}catch(Exception ignored){} try{encoder.release();}catch(Exception ignored){} encoder=null;}
        if(encoderSurface!=null){try{encoderSurface.release();}catch(Exception ignored){} encoderSurface=null;}
        formatPacket=null; encoderState="Stopped";
        if(status!=null)status.setText("Stopped");
    }
    @Override protected void onDestroy(){stopDesktop();super.onDestroy();}

    private static class DesktopPresentation extends Presentation {
        private final Handler refreshHandler = new Handler(Looper.getMainLooper());
        private TextView heartbeat;
        private long refreshCount = 0;
        private final Runnable refreshFrame = new Runnable() {
            @Override public void run() {
                if (heartbeat == null) return;
                // Change visible pixels periodically so SurfaceFlinger submits fresh
                // buffers to the virtual display even when the desktop is otherwise idle.
                heartbeat.setText("Live stream frame: " + (++refreshCount));
                heartbeat.invalidate();
                refreshHandler.postDelayed(this, 100);
            }
        };

        DesktopPresentation(Activity c,Display d){super(c,d);}
        @Override protected void onCreate(Bundle b){
            super.onCreate(b);
            LinearLayout root=new LinearLayout(getContext()); root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(36,28,36,28); root.setBackgroundColor(Color.rgb(25,32,47));
            TextView bar=new TextView(getContext()); bar.setText("X6886 DESKTOP     •     Wi-Fi session");
            bar.setTextColor(Color.WHITE); bar.setTextSize(20); bar.setPadding(18,16,18,16);
            bar.setBackgroundColor(Color.rgb(38,49,70)); root.addView(bar);
            TextView welcome=new TextView(getContext());
            welcome.setText("Virtual desktop is live\n\nH.264 stream active");
            welcome.setTextColor(Color.WHITE); welcome.setTextSize(25); welcome.setGravity(Gravity.CENTER);
            root.addView(welcome,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1));
            heartbeat = new TextView(getContext());
            heartbeat.setTextColor(Color.LTGRAY); heartbeat.setTextSize(13);
            heartbeat.setGravity(Gravity.CENTER); root.addView(heartbeat);
            setContentView(root);
            refreshHandler.post(refreshFrame);
        }
        @Override protected void onStop() {
            refreshHandler.removeCallbacks(refreshFrame);
            heartbeat = null;
            super.onStop();
        }
    }
}