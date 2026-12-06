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
            OutputStream destStream = getContentResolver().
