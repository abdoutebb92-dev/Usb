package dev.abdoutebb92.x6886receiver;

import android.app.Activity;
import android.graphics.Color;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Bundle;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.net.Socket;
import java.nio.ByteBuffer;

public class MainActivity extends Activity implements SurfaceHolder.Callback {
    private static final String TAG="X6886Receiver";
    private EditText ipField;
    private TextView status;
    private SurfaceView video;
    private volatile boolean running;
    private volatile Socket socket;
    private volatile MediaCodec decoder;
    private volatile Surface surface;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(14,18,14,14); root.setBackgroundColor(Color.rgb(15,20,30));
        TextView title=new TextView(this); title.setText("X6886 Desktop Receiver");
        title.setTextColor(Color.WHITE); title.setTextSize(23); root.addView(title);
        ipField=new EditText(this); ipField.setSingleLine(true); ipField.setTextColor(Color.WHITE);
        ipField.setHintTextColor(Color.LTGRAY); ipField.setHint("Sender IP, e.g. 192.168.1.20"); root.addView(ipField);
        Button connect=new Button(this); connect.setText("Connect"); connect.setOnClickListener(v->connect()); root.addView(connect);
        Button disconnect=new Button(this); disconnect.setText("Disconnect"); disconnect.setOnClickListener(v->disconnect()); root.addView(disconnect);
        status=new TextView(this); status.setTextColor(Color.LTGRAY); status.setText("Connect both phones to the same Wi-Fi."); root.addView(status);
        video=new SurfaceView(this); video.getHolder().addCallback(this);
        root.addView(video,new LinearLayout.LayoutParams(-1,0,1)); setContentView(root);
    }

    private void connect() {
        final String host=ipField.getText().toString().trim();
        if(host.isEmpty()){status.setText("Enter the Sender IP address.");return;}
        if(surface==null || !surface.isValid()){status.setText("Video surface is not ready. Try again.");return;}
        disconnect(); running=true; status.setText("Connecting to "+host+"...");
        new Thread(()->receive(host),"X6886-Receiver").start();
    }

    private void receive(String host) {
        try {
            Socket s=new Socket(host,5000); s.setTcpNoDelay(true); s.setKeepAlive(true); socket=s;
            DataInputStream in=new DataInputStream(new BufferedInputStream(s.getInputStream(),256*1024));
            runOnUiThread(()->setStatus("Connected. Waiting for video..."));
            while(running && !s.isClosed()) {
                int type=in.read(); if(type<0) throw new java.io.EOFException("Sender closed the stream");
                int len=in.readInt();
                if(len<0 || len>16*1024*1024) throw new IllegalStateException("Invalid packet size: "+len);
                byte[] payload=new byte[len]; in.readFully(payload);
                if(type==1) configureDecoder(payload);
                else if(type==2) decodeFrame(payload);
                else throw new IllegalStateException("Unknown packet type: "+type);
            }
        } catch(Exception e) {
            Log.e(TAG,"Receive failed",e);
            if(running) runOnUiThread(()->setStatus("STREAM ERROR: "+e.getClass().getSimpleName()+"\n"+e.getMessage()));
        } finally {
            running=false;
            Socket s=socket; socket=null;
            try{if(s!=null)s.close();}catch(Exception ignored){}
            releaseDecoder();
        }
    }

    private void configureDecoder(byte[] p) throws Exception {
        DataInputStream d=new DataInputStream(new ByteArrayInputStream(p));
        int w=d.readInt(), h=d.readInt(), n0=d.readInt();
        if(w<1||h<1||w>4096||h>4096||n0<0||n0>1_000_000) throw new IllegalStateException("Invalid H.264 format header");
        byte[] c0=new byte[n0]; d.readFully(c0);
        int n1=d.readInt(); if(n1<0||n1>1_000_000) throw new IllegalStateException("Invalid H.264 codec config");
        byte[] c1=new byte[n1]; d.readFully(c1);
        if(d.available()!=0) throw new IllegalStateException("Unexpected bytes in format packet");
        releaseDecoder();
        MediaFormat f=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,w,h);
        if(c0.length>0) f.setByteBuffer("csd-0",ByteBuffer.wrap(c0));
        if(c1.length>0) f.setByteBuffer("csd-1",ByteBuffer.wrap(c1));
        MediaCodec dec=MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        dec.configure(f,surface,null,0); dec.start(); decoder=dec;
        Log.i(TAG,"Decoder configured "+w+"x"+h+" csd0="+c0.length+" csd1="+c1.length);
        runOnUiThread(()->setStatus("Decoder ready: "+w+" × "+h+"\nWaiting for video frames..."));
    }

    private void decodeFrame(byte[] p) throws Exception {
        MediaCodec dec=decoder;
        if(dec==null) throw new IllegalStateException("Video frame arrived before H.264 format header");
        if(p.length<=12) throw new IllegalStateException("Empty or truncated video frame");
        DataInputStream d=new DataInputStream(new ByteArrayInputStream(p));
        int outputFlags=d.readInt(); long pts=d.readLong();
        byte[] frame=new byte[p.length-12]; d.readFully(frame);
        int index=-1;
        while(running && index<0) index=dec.dequeueInputBuffer(10000);
        if(!running || index<0) return;
        ByteBuffer input=dec.getInputBuffer(index);
        if(input==null) throw new IllegalStateException("Decoder input buffer unavailable");
        input.clear();
        if(frame.length>input.remaining()) throw new IllegalStateException("H.264 frame exceeds decoder input capacity");
        input.put(frame);
        // Output flags (including KEY_FRAME) must not be copied to decoder input flags.
        dec.queueInputBuffer(index,0,frame.length,pts,0);
        MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
        int out=dec.dequeueOutputBuffer(info,10000);
        while(out>=0) {
            dec.releaseOutputBuffer(out,true);
            out=dec.dequeueOutputBuffer(info,0);
        }
        if((outputFlags & MediaCodec.BUFFER_FLAG_KEY_FRAME)!=0) {
            Log.d(TAG,"Decoded key frame, pts="+pts);
        }
    }

    private void releaseDecoder() {
        MediaCodec dec=decoder; decoder=null;
        if(dec!=null) { try{dec.stop();}catch(Exception ignored){} try{dec.release();}catch(Exception ignored){} }
    }

    private void setStatus(String value) { if(status!=null) status.setText(value); }

    private void disconnect() {
        running=false;
        Socket s=socket; socket=null;
        try{if(s!=null)s.close();}catch(Exception ignored){}
        releaseDecoder();
        if(status!=null)status.setText("Disconnected");
    }
    @Override public void surfaceCreated(SurfaceHolder h){surface=h.getSurface();}
    @Override public void surfaceChanged(SurfaceHolder h,int f,int w,int he){surface=h.getSurface();}
    @Override public void surfaceDestroyed(SurfaceHolder h){surface=null;disconnect();}
    @Override protected void onDestroy(){disconnect();super.onDestroy();}
}