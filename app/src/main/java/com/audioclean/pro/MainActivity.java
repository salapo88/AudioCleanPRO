package com.audioclean.pro;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.MediaExtractor;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService liveWorker = Executors.newSingleThreadExecutor();
    private volatile boolean busy = false;
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView status, fileName;
    private SeekBar strength;
    private Uri selected;
    private volatile boolean live = false;
    private AudioRecord recorder;
    private AudioTrack player;
    private static final int PICK_AUDIO = 41, SAVE_AUDIO = 42, REQ_MIC = 77;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xff101827);
        LinearLayout root = new LinearLayout(this); root.setOrientation(1); root.setPadding(dp(16), dp(24), dp(16), dp(16)); root.setBackgroundColor(0xfff3f6fb);
        TextView title = new TextView(this); title.setText("Audio Clean PRO"); title.setTextSize(27); title.setTextColor(0xff14213d); title.setGravity(Gravity.CENTER); title.setTypeface(null, 1); root.addView(title, lp(-1, -2));
        TextView subtitle = new TextView(this); subtitle.setText("Nettoyage audio hors ligne • WAV, MP3, AAC, M4A"); subtitle.setTextSize(15); subtitle.setTextColor(0xff526078); subtitle.setGravity(Gravity.CENTER); root.addView(subtitle, lp(-1, -2));
        TextView section = label("NETTOYER UN FICHIER AUDIO"); root.addView(section, lp(-1, 64));
        Button choose = button("Importer un fichier audio"); root.addView(choose, lp(-1, 56)); choose.setOnClickListener(v -> pickFile());
        fileName = label("Aucun fichier sélectionné"); root.addView(fileName, lp(-1, 48));
        Button clean = button("Nettoyer et exporter en WAV"); root.addView(clean, lp(-1, 56)); clean.setOnClickListener(v -> cleanFile());
        TextView liveTitle = label("RÉDUCTION DU BRUIT EN DIRECT"); root.addView(liveTitle, lp(-1, 70));
        Button start = button("Démarrer le microphone"); root.addView(start, lp(-1, 56)); start.setOnClickListener(v -> startLive());
        Button stop = button("Arrêter le microphone"); root.addView(stop, lp(-1, 56)); stop.setOnClickListener(v -> stopLive());
        TextView level = label("Intensité de réduction du bruit"); root.addView(level, lp(-1, 42));
        strength = new SeekBar(this); strength.setMax(90); strength.setProgress(55); root.addView(strength, lp(-1, 45));
        status = new TextView(this); status.setText("Prêt — traitement local, sans Internet."); status.setTextColor(0xff2563eb); status.setTextSize(14); status.setPadding(4, 20, 4, 4); root.addView(status, lp(-1, -2));
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(0xfff3f6fb); scroll.addView(root, new ScrollView.LayoutParams(-1, -2));
        scroll.setOnApplyWindowInsetsListener((v, insets) -> { root.setPadding(dp(16), insets.getSystemWindowInsetTop() + dp(24), dp(16), insets.getSystemWindowInsetBottom() + dp(16)); return insets; });
        setContentView(scroll);
    }
    private int dp(int v){return (int)(v*getResources().getDisplayMetrics().density+0.5f);}
    private LinearLayout.LayoutParams lp(int w,int h){return new LinearLayout.LayoutParams(w,h>0?dp(h):h);}
    private TextView label(String s){TextView t=new TextView(this);t.setText(s);t.setTextColor(0xff26344d);t.setTextSize(14);t.setGravity(Gravity.CENTER_VERTICAL);t.setTypeface(null,1);return t;}
    private Button button(String s){Button b=new Button(this);b.setText(s);b.setAllCaps(false);return b;}
    private void say(String s){main.post(()->status.setText(s));}
    private void pickFile(){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);i.setType("audio/*");startActivityForResult(i,PICK_AUDIO);}
    @Override protected void onActivityResult(int r,int c,Intent d){super.onActivityResult(r,c,d);if(c!=RESULT_OK||d==null)return;if(r==PICK_AUDIO){selected=d.getData();if(selected!=null){try{getContentResolver().takePersistableUriPermission(selected,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(Exception ignored){}fileName.setText(displayName(selected));say("Fichier prêt. WAV, MP3, AAC et M4A selon les codecs Android.");}}else if(r==SAVE_AUDIO&&selected!=null){Uri dest=d.getData();if(dest!=null){busy=true;final Uri src=selected;worker.execute(()->{try{processAudio(src,dest);}finally{busy=false;}});}}}
    private String displayName(Uri u){try(android.database.Cursor c=getContentResolver().query(u,null,null,null,null)){if(c!=null&&c.moveToFirst()){int x=c.getColumnIndex(OpenableColumns.DISPLAY_NAME);if(x>=0)return c.getString(x);}}catch(Exception ignored){}return "Fichier audio sélectionné";}
    private void cleanFile(){if(selected==null){toast("Importe d'abord un fichier audio.");return;}if(busy){toast("Un nettoyage est déjà en cours.");return;}Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);i.setType("audio/wav");i.putExtra(Intent.EXTRA_TITLE,"audio_nettoye.wav");startActivityForResult(i,SAVE_AUDIO);}
    private void processAudio(Uri input, Uri output) {
        String name = displayName(input).toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".wav") || "audio/wav".equalsIgnoreCase(getContentResolver().getType(input)) || "audio/x-wav".equalsIgnoreCase(getContentResolver().getType(input))) {
            processWav(input, output);
        } else {
            processCompressedAudio(input, output);
        }
    }

    private void processCompressedAudio(Uri input, Uri output) {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec decoder = null;
        File temp = null;
        try {
            say("Analyse et décodage audio…");
            extractor.setDataSource(this, input, null);
            int track = -1;
            MediaFormat sourceFormat = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { track = i; sourceFormat = f; break; }
            }
            if (track < 0 || sourceFormat == null) throw new IOException("Aucune piste audio compatible trouvée.");
            String mime = sourceFormat.getString(MediaFormat.KEY_MIME);
            extractor.selectTrack(track);
            decoder = MediaCodec.createDecoderByType(mime);
            decoder.configure(sourceFormat, null, null, 0);
            decoder.start();
            temp = File.createTempFile("audioclean_", ".pcmwav", getCacheDir());
            long totalBytes = 0;
            boolean inputDone = false, outputDone = false;
            int sampleRate = sourceFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? sourceFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = sourceFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? sourceFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            double noiseFloor = 120.0;
            int gain = strength.getProgress();
            try (RandomAccessFile pcmFile = new RandomAccessFile(temp, "rw")) {
                pcmFile.write(new byte[44]);
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                while (!outputDone) {
                    if (!inputDone) {
                        int inIndex = decoder.dequeueInputBuffer(10000);
                        if (inIndex >= 0) {
                            ByteBuffer inBuffer = decoder.getInputBuffer(inIndex);
                            if (inBuffer == null) throw new IOException("Tampon de décodage indisponible.");
                            int size = extractor.readSampleData(inBuffer, 0);
                            if (size < 0) {
                                decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                decoder.queueInputBuffer(inIndex, 0, size, extractor.getSampleTime(), 0);
                                extractor.advance();
                            }
                        }
                    }
                    int outIndex = decoder.dequeueOutputBuffer(info, 10000);
                    if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        MediaFormat decoded = decoder.getOutputFormat();
                        if (decoded.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = decoded.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                        if (decoded.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = decoded.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                        if (decoded.containsKey(MediaFormat.KEY_PCM_ENCODING) && decoded.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT)
                            throw new IOException("Le téléphone a fourni un PCM non compatible 16 bits.");
                        if (channels < 1 || channels > 2 || sampleRate < 8000) throw new IOException("Nombre de canaux ou fréquence audio non pris en charge.");
                    } else if (outIndex >= 0) {
                        ByteBuffer outBuffer = decoder.getOutputBuffer(outIndex);
                        if (outBuffer != null && info.size > 0) {
                            outBuffer.position(info.offset); outBuffer.limit(info.offset + info.size);
                            byte[] block = new byte[info.size]; outBuffer.get(block);
                            int usable = block.length - (block.length % 2);
                            for (int i = 0; i < usable; i += 2) {
                                int sample = (short)((block[i] & 255) | ((block[i + 1] & 255) << 8));
                                double abs = Math.abs(sample);
                                noiseFloor = noiseFloor * 0.9995 + Math.min(abs, noiseFloor * 2.0) * 0.0005;
                                double threshold = noiseFloor * (0.8 + gain / 22.0);
                                if (abs < threshold) sample = (int)(sample * (abs / Math.max(1.0, threshold)));
                                block[i] = (byte)sample; block[i + 1] = (byte)(sample >> 8);
                            }
                            pcmFile.write(block, 0, usable);
                            totalBytes += usable;
                            if (totalBytes > 0xffffffffL - 36) throw new IOException("Audio trop long pour un fichier WAV standard de sortie.");
                            if ((totalBytes & 0x7fffff) < usable) say("Nettoyage audio… " + (totalBytes / (1024 * 1024)) + " Mo traités");
                        }
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                        decoder.releaseOutputBuffer(outIndex, false);
                    }
                }
                if (totalBytes == 0) throw new IOException("Aucune donnée PCM décodée.");
                pcmFile.seek(0);
                ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
                header.put("RIFF".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt((int)(36 + totalBytes));
                header.put("WAVEfmt ".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(16).putShort((short)1).putShort((short)channels).putInt(sampleRate).putInt(sampleRate * channels * 2).putShort((short)(channels * 2)).putShort((short)16);
                header.put("data".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt((int)totalBytes);
                pcmFile.write(header.array());
            }
                        OutputStream destStream = getContentResolver().openOutputStream(output);
            if (destStream == null) throw new IOException("Impossible de créer le fichier de sortie.");
            try (InputStream in = new BufferedInputStream(new java.io.FileInputStream(temp), 65536);
                 OutputStream out = new BufferedOutputStream(destStream, 65536)) {
                byte[] copy = new byte[65536]; int n;
                while ((n = in.read(copy)) != -1) out.write(copy, 0, n);
            }
            say("Terminé : audio décodé, nettoyé et exporté en WAV.");
        } catch (Exception e) {
            say("Erreur audio : " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        } finally {
            try { extractor.release(); } catch (Exception ignored) {}
            if (decoder != null) { try { decoder.stop(); } catch (Exception ignored) {} try { decoder.release(); } catch (Exception ignored) {} }
            if (temp != null) temp.delete();
        }
    }

    private void processWav(Uri input,Uri output){
        try {
            say("Analyse du WAV…");
            try(InputStream rawIn=getContentResolver().openInputStream(input);
                OutputStream rawOut=getContentResolver().openOutputStream(output)) {
                if(rawIn==null||rawOut==null) throw new IOException("Ouverture du fichier impossible");
                DataInputStream in=new DataInputStream(new BufferedInputStream(rawIn,65536));
                BufferedOutputStream out=new BufferedOutputStream(rawOut,65536);
                byte[] riff=new byte[12]; readFully(in,riff);
                if(!ascii(riff,0,"RIFF")||!ascii(riff,8,"WAVE")) throw new IOException("Ce fichier n'est pas un WAV RIFF");
                int rate=0,channels=0,bits=0,format=0; long dataSize=-1;
                while(true){
                    byte[] chunk=new byte[8]; readFully(in,chunk);
                    String id=new String(chunk,0,4,java.nio.charset.StandardCharsets.US_ASCII);
                    long size=u32le(chunk,4);
                    if("fmt ".equals(id)){
                        if(size<16||size>65536) throw new IOException("Bloc WAV invalide");
                        byte[] fmt=new byte[(int)size]; readFully(in,fmt);
                        format=u16le(fmt,0); if(format==0xFFFE&&fmt.length>=26) format=u16le(fmt,24); channels=u16le(fmt,2); rate=(int)u32le(fmt,4); bits=u16le(fmt,14);
                    } else if("data".equals(id)) { dataSize=size; break; }
                    else skipFully(in,size);
                    if((size&1)==1) in.read();
                }
                if(format!=1||bits!=16||(channels!=1&&channels!=2)||rate<8000||dataSize<0)
                    throw new IOException("Format requis : WAV PCM 16 bits mono/stéréo");
                if(dataSize>0xffffffffL-36) throw new IOException("Fichier WAV trop volumineux pour le format WAV classique");
                writeWavHeader(out,rate,channels,dataSize);
                int gain=strength.getProgress();
                byte[] buf=new byte[65536]; long remaining=dataSize,done=0; double noiseFloor=120.0;
                while(remaining>0){
                    int want=(int)Math.min(buf.length,remaining); want-=want%2;
                    if(want==0) break;
                    int got=readSome(in,buf,want); if(got<=0) throw new IOException("Fichier audio tronqué"); got-=got%2;
                    for(int i=0;i<got;i+=2){
                        int sample=(short)((buf[i]&255)|((buf[i+1]&255)<<8));
                        double abs=Math.abs(sample);
                        noiseFloor=noiseFloor*0.9995+Math.min(abs,noiseFloor*2.0)*0.0005;
                        double threshold=noiseFloor*(0.8+gain/22.0);
                        if(abs<threshold){ double factor=abs/Math.max(1.0,threshold); sample=(int)(sample*factor); }
                        buf[i]=(byte)sample; buf[i+1]=(byte)(sample>>8);
                    }
                    out.write(buf,0,got); remaining-=got; done+=got;
                    if((done&0x3fffff)<got) say("Nettoyage en cours… "+(done*100/dataSize)+" %");
                }
                out.flush();
            }
            say("Terminé : WAV nettoyé, traité progressivement sans charger tout l'audio en mémoire.");
        } catch(Exception e){ say("Erreur : "+e.getMessage()); }
    }
    private static boolean ascii(byte[] b,int p,String s){for(int i=0;i<s.length();i++)if(b[p+i]!=(byte)s.charAt(i))return false;return true;}
    private static long u32le(byte[] b,int p){return (b[p]&255L)|((b[p+1]&255L)<<8)|((b[p+2]&255L)<<16)|((b[p+3]&255L)<<24);}
    private static int u16le(byte[] b,int p){return (b[p]&255)|((b[p+1]&255)<<8);}
    private static void readFully(InputStream in,byte[] b)throws IOException{int p=0;while(p<b.length){int n=in.read(b,p,b.length-p);if(n<0)throw new IOException("En-tête WAV incomplet");p+=n;}}
    private static int readSome(InputStream in,byte[] b,int len)throws IOException{int p=0;while(p<len){int n=in.read(b,p,len-p);if(n<0)break;p+=n;}return p;}
    private static void skipFully(InputStream in,long n)throws IOException{while(n>0){long k=in.skip(n);if(k<=0){if(in.read()<0)throw new IOException("Fichier WAV incomplet");k=1;}n-=k;}}
    private static void writeWavHeader(OutputStream out,int rate,int ch,long data)throws IOException{
        ByteBuffer h=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        h.put("RIFF".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt((int)(36+data));
        h.put("WAVEfmt ".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(16).putShort((short)1).putShort((short)ch).putInt(rate).putInt(rate*ch*2).putShort((short)(ch*2)).putShort((short)16);
        h.put("data".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt((int)data);out.write(h.array());
    }
    private void startLive(){if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},REQ_MIC);return;}if(live)return;live=true;liveWorker.execute(()->liveLoop());say("Microphone actif. Utilise un casque pour éviter le retour audio.");}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==REQ_MIC&&g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)startLive();}
    private void liveLoop(){int rate=16000,min=AudioRecord.getMinBufferSize(rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);short[] buf=new short[Math.max(512,min/2)];try{recorder=new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,buf.length*2);player=new AudioTrack(3,rate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT,buf.length*2,AudioTrack.MODE_STREAM);recorder.startRecording();player.play();double floor=150;while(live){int n=recorder.read(buf,0,buf.length);if(n>0){double rms=0;for(int i=0;i<n;i++)rms+=(double)buf[i]*buf[i];rms=Math.sqrt(rms/n);floor=floor*.995+Math.min(rms,floor*1.5)*.005;double gate=floor*(1.0+strength.getProgress()/18.0);for(int i=0;i<n;i++){double a=Math.abs((int)buf[i]);if(a<gate)buf[i]=(short)(buf[i]*(a/Math.max(1,gate)));}player.write(buf,0,n);}}}catch(Exception e){say("Microphone : "+e.getMessage());}finally{live=false;try{if(recorder!=null){recorder.stop();recorder.release();}}catch(Exception ignored){}try{if(player!=null){player.stop();player.release();}}catch(Exception ignored){}recorder=null;player=null;}}
    private void stopLive(){live=false;say("Microphone arrêté.");}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    @Override protected void onDestroy(){live=false;worker.shutdown();liveWorker.shutdown();super.onDestroy();}
}
