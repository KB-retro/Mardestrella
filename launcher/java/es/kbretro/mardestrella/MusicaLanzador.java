package es.kbretro.mardestrella;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.Set;

/** Reproductor continuo de música del lanzador (usa el tema del título extraído del APK por defecto, o pista personalizada). */
final class MusicaLanzador {
    private static final String TAG = "MardestrellaBGM";
    private static final String[] DEFAULT_ASSETS = {
        Estilo.ASSETS_DIR + "bgm_title.ogg",
        Estilo.ASSETS_DIR + "bgm_title_moon.ogg",
        Estilo.ASSETS_DIR + "bgm_coral.ogg",
        Estilo.ASSETS_DIR + "bgm_brisk.ogg",
        Estilo.ASSETS_DIR + "bgm_serai.ogg",
    };

    private static MediaPlayer player;
    private static Thread pcmThread;
    private static volatile int pcmGen = 0;
    private static volatile String pistaActual = "";

    private static final Set<Activity> visibles = new HashSet<>();
    private static boolean vigilando;

    private MusicaLanzador() {}

    /** Para la música cuando no queda ninguna pantalla visible (pantalla apagada, Inicio...). */
    private static void vigilar(Context c) {
        if (!(c instanceof Activity)) return;
        visibles.add((Activity) c);
        if (vigilando) return;
        vigilando = true;
        ((Activity) c).getApplication().registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityStarted(Activity a) { visibles.add(a); }
            @Override public void onActivityStopped(Activity a) {
                visibles.remove(a);
                // onResume vuelve a llamar a entrar() al regresar
                if (visibles.isEmpty() && !a.isChangingConfigurations()) parar();
            }
            @Override public void onActivityDestroyed(Activity a) { visibles.remove(a); }
            @Override public void onActivityCreated(Activity a, Bundle b) {}
            @Override public void onActivityResumed(Activity a) {}
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
        });
    }

    private static boolean existeAsset(Context c, String path) {
        try (AssetFileDescriptor afd = c.getAssets().openFd(path)) {
            return afd.getLength() > 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String encontrarAssetJuego(Context c) {
        int idx = Math.max(0, Math.min(DEFAULT_ASSETS.length - 1, Ajustes.bgmTrack(c)));
        if (existeAsset(c, DEFAULT_ASSETS[idx])) {
            return DEFAULT_ASSETS[idx];
        }
        for (String path : DEFAULT_ASSETS) {
            if (existeAsset(c, path)) return path;
        }
        return null;
    }

    static synchronized void entrar(Context c) {
        vigilar(c);
        if (c == null || !Ajustes.musicaLanzador(c)) {
            parar();
            return;
        }
        final Context app = c.getApplicationContext();
        String uriStr = Ajustes.bsoUri(app);
        String key;
        Uri uri = null;
        String assetPath = null;

        if (uriStr != null && !uriStr.isEmpty()) {
            key = "uri:" + uriStr;
            uri = Uri.parse(uriStr);
        } else {
            assetPath = encontrarAssetJuego(app);
            if (assetPath == null) {
                parar();
                return;
            }
            key = "asset:" + assetPath;
        }

        if (key.equals(pistaActual) && ((pcmThread != null && pcmThread.isAlive()) || (player != null && player.isPlaying()))) {
            return;
        }
        parar();
        pistaActual = key;

        if (uri != null) {
            if (!iniciarPcm(app, uri, null)) {
                iniciarMediaPlayer(app, uri, null);
            }
        } else {
            if (!iniciarPcm(app, null, assetPath)) {
                iniciarMediaPlayer(app, null, assetPath);
            }
        }
    }

    static synchronized void actualizar(Context c) {
        if (c == null || !Ajustes.musicaLanzador(c)) {
            parar();
        } else {
            entrar(c);
        }
    }

    static synchronized void parar() {
        pcmGen++;
        if (pcmThread != null) {
            pcmThread.interrupt();
            pcmThread = null;
        }
        if (player != null) {
            try { player.stop(); } catch (Throwable ignored) {}
            try { player.release(); } catch (Throwable ignored) {}
            player = null;
        }
        pistaActual = "";
    }

    static String estado(Context c) {
        if (!Ajustes.musicaLanzador(c)) return Idioma.t(c, "Música: desactivada");
        String uriStr = Ajustes.bsoUri(c);
        if (uriStr != null && !uriStr.isEmpty()) return Idioma.t(c, "Música: reproduciendo pista personalizada");
        if (encontrarAssetJuego(c) != null) return Idioma.t(c, "Música: tema de Sea of Stars (del APK)");
        return Idioma.t(c, "Música: sin pista disponible");
    }

    private static void setDataSource(MediaExtractor ex, Context c, Uri uri, String assetPath) throws Exception {
        if (uri != null) {
            ex.setDataSource(c, uri, null);
        } else {
            try (AssetFileDescriptor afd = c.getAssets().openFd(assetPath)) {
                ex.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            }
        }
    }

    private static boolean iniciarPcm(Context c, Uri uri, String assetPath) {
        MediaExtractor probe = null;
        try {
            probe = new MediaExtractor();
            setDataSource(probe, c, uri, assetPath);
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < probe.getTrackCount(); i++) {
                MediaFormat f = probe.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    fmt = f;
                    break;
                }
            }
            probe.release();
            probe = null;
            if (track < 0 || fmt == null) return false;

            final int myGen = ++pcmGen;
            final int audioTrackIdx = track;
            pcmThread = new Thread(() -> buclePcm(c, uri, assetPath, audioTrackIdx, myGen), "MardestrellaBGM");
            pcmThread.setDaemon(true);
            pcmThread.start();
            return true;
        } catch (Throwable t) {
            if (probe != null) try { probe.release(); } catch (Throwable ignored) {}
            Log.w(TAG, "AudioTrack PCM fallback a MediaPlayer: " + t.getMessage());
            return false;
        }
    }

    private static void buclePcm(Context c, Uri uri, String assetPath, int trackIdx, int myGen) {
        MediaExtractor ex = null;
        MediaCodec codec = null;
        AudioTrack at = null;
        try {
            ex = new MediaExtractor();
            setDataSource(ex, c, uri, assetPath);
            ex.selectTrack(trackIdx);
            MediaFormat fmt = ex.getTrackFormat(trackIdx);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            int sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            int chMask = (channels == 1) ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
            int minBuf = AudioTrack.getMinBufferSize(sampleRate, chMask, AudioFormat.ENCODING_PCM_16BIT);

            at = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(chMask)
                            .build())
                    .setBufferSizeInBytes(Math.max(minBuf * 4, 65536))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            at.setVolume(0.55f);
            at.play();

            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            byte[] pcmBuf = new byte[16384];
            boolean inputEos = false;
            boolean trimmingLead = true;
            while (myGen == pcmGen && !Thread.currentThread().isInterrupted()) {
                if (!inputEos) {
                    int inIdx = codec.dequeueInputBuffer(8000);
                    if (inIdx >= 0) {
                        ByteBuffer ib = codec.getInputBuffer(inIdx);
                        if (ib != null) {
                            int read = ex.readSampleData(ib, 0);
                            if (read < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputEos = true;
                            } else {
                                codec.queueInputBuffer(inIdx, 0, read, ex.getSampleTime(), 0);
                                ex.advance();
                            }
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 8000);
                if (outIdx >= 0) {
                    ByteBuffer ob = codec.getOutputBuffer(outIdx);
                    if (ob != null && info.size > 0) {
                        if (pcmBuf.length < info.size) pcmBuf = new byte[info.size];
                        ob.position(info.offset);
                        ob.get(pcmBuf, 0, info.size);
                        int start = 0;
                        if (trimmingLead) {
                            for (int i = 0; i + 1 < info.size; i += 2) {
                                int sample = (short) ((pcmBuf[i] & 0xFF) | (pcmBuf[i + 1] << 8));
                                if (Math.abs(sample) >= 32) {
                                    start = i;
                                    trimmingLead = false;
                                    break;
                                }
                            }
                            if (trimmingLead) start = info.size;
                        }
                        if (start < info.size) {
                            at.write(pcmBuf, start, info.size - start);
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        codec.flush();
                        ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                        inputEos = false;
                        trimmingLead = true;
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Error en bucle PCM: " + t.getMessage());
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Throwable ignored) {}
                try { codec.release(); } catch (Throwable ignored) {}
            }
            if (ex != null) {
                try { ex.release(); } catch (Throwable ignored) {}
            }
            if (at != null) {
                try { at.stop(); } catch (Throwable ignored) {}
                try { at.release(); } catch (Throwable ignored) {}
            }
        }
    }

    private static void iniciarMediaPlayer(Context c, Uri uri, String assetPath) {
        try {
            player = new MediaPlayer();
            if (uri != null) {
                player.setDataSource(c, uri);
            } else {
                try (AssetFileDescriptor afd = c.getAssets().openFd(assetPath)) {
                    player.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                }
            }
            player.setLooping(true);
            player.setVolume(0.55f, 0.55f);
            player.setOnPreparedListener(MediaPlayer::start);
            player.prepareAsync();
        } catch (Throwable t) {
            Log.w(TAG, "Error en MediaPlayer: " + t.getMessage());
            player = null;
        }
    }
}
