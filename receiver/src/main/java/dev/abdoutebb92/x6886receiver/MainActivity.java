package dev.abdoutebb92.x6886receiver;

import android.app.Activity;
import android.graphics.Color;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.net.Socket;
import java.nio.ByteBuffer;

public class MainActivity extends Activity implements SurfaceHolder.Callback {
    private EditText ipField;
    private TextView status;
    private SurfaceView video;
    private volatile boolean running;
    private Socket socket;
    private MediaCodec decoder;
    private Surface surface;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(14,18,14,14); root.setBackgroundColor(Color.rgb(15,20,30));
        TextView title=new TextView(this); title.setText("X6886 Desktop Receiver"); title.setTextColor(Color.WHITE); title.setTextSize(23); root.addView(title);
        ipField=new EditText(this); ipField.setSingleLine(true); ipField.setTextColor(Color.WHITE); ipField.setHintTextColor(Color.LTGRAY); ipField.setHint("Sender IP, e.g. 192.168.1.20"); root.addView(ipField);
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
            socket=new Socket(host,5000); socket.setTcpNoDelay(true);
            DataInputStream in=new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            runOnUiThread(()->status.setText("Connected. Waiting for video..."));
            while(running) {
                int type=in.read(); if(type<0) break;
                int len=in.readInt(); if(len<0 || len>8*1024*1024) throw new IllegalStateException("Invalid packet size: "+len);
                byte[] payload=new byte[len]; in.readFully(payload);
                if(type==1) configureDecoder(payload);
                else if(type==2) decodeFrame(payload);
            }
        } catch(Exception e) {
            if(running) runOnUiThread(()->status.setText("Connection ended: "+e.getMessage()));
        } finally { running=false; try{if(socket!=null)socket.close();}catch(Exception ignored){} }
    }

    private void configureDecoder(byte[] p) throws Exception {
        DataInputStream d=new DataInputStream(new java.io.ByteArrayInputStream(p));
        int w=d.readInt(), h=d.readInt(), n0=d.readInt();
        if(w<1||h<1||n0<0||n0>1_000_000) throw new IllegalStateException("Bad video format");
        byte[] c0=new byte[n0]; d.readFully(c0); int n1=d.readInt();
        if(n1<0||n1>1_000_000) throw new IllegalStateException("Bad codec config");
        byte[] c1=new byte[n1]; d.readFully(c1);
        if(decoder!=null){try{decoder.stop();}catch(Exception ignored){} decoder.release();}
        MediaFormat f=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,w,h);
        if(c0.length>0)f.setByteBuffer("csd-0",ByteBuffer.wrap(c0));
        if(c1.length>0)f.setByteBuffer("csd-1",ByteBuffer.wrap(c1));
        decoder=MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        decoder.configure(f,surface,null,0); decoder.start();
        runOnUiThread(()->status.setText("Receiving "+w+" × "+h+" H.264 video"));
    }

    private void decodeFrame(byte[] p) throws Exception {
        if(decoder==null)return;
        DataInputStream d=new DataInputStream(new java.io.ByteArrayInputStream(p));
        int flags=d.readInt(); long pts=d.readLong(); byte[] frame=new byte[p.length-12]; d.readFully(frame);
        int index=-1;
        while(running && index<0) index=decoder.dequeueInputBuffer(10000);
        if(!running || index<0)return;
        ByteBuffer input=decoder.getInputBuffer(index); if(input==null)return;
        input.clear(); if(frame.length>input.remaining())throw new IllegalStateException("Frame too large");
        input.put(frame); decoder.queueInputBuffer(index,0,frame.length,pts,flags & MediaCodec.BUFFER_FLAG_KEY_FRAME);
        MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
        int out=decoder.dequeueOutputBuffer(info,0);
        while(out>=0){decoder.releaseOutputBuffer(out,true);out=decoder.dequeueOutputBuffer(info,0);}
    }

    private void disconnect() {
        running=false; try{if(socket!=null)socket.close();}catch(Exception ignored){} socket=null;
        if(decoder!=null){try{decoder.stop();}catch(Exception ignored){} try{decoder.release();}catch(Exception ignored){} decoder=null;}
        if(status!=null)status.setText("Disconnected");
    }
    @Override public void surfaceCreated(SurfaceHolder h){surface=h.getSurface();}
    @Override public void surfaceChanged(SurfaceHolder h,int f,int w,int he){surface=h.getSurface();}
    @Override public void surfaceDestroyed(SurfaceHolder h){surface=null;disconnect();}
    @Override protected void onDestroy(){disconnect();super.onDestroy();}
}