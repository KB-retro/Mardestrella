package es.kbretro.mardestrella;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaPlayer;
import android.net.Uri;
import android.util.Log;

import java.nio.ByteBuffer;

/** Reproductor continuo de música del lanzador (AudioTrack PCM con respaldo MediaPlayer). */
final class MusicaLanzador {
    private static final String TAG = "MardestrellaBGM";
    private static MediaPlayer player;
    private static Thread pcmThread;
    private static volatile boolean pcmStop;
    private static volatile String pistaActual = "";

    private MusicaLanzador() {}

    static synchronized void entrar(Context c) {
        if (c == null || !Ajustes.musicaLanzador(c)) {
            parar();
            return;
        }
        String uriStr = Ajustes.bsoUri(c);
        if (uriStr == null || uriStr.isEmpty()) {
            parar();
            return;
        }
        if (uriStr.equals(pistaActual) && (pcmThread != null && pcmThread.isAlive() || (player != null && player.isPlaying()))) {
            return;
        }
        parar();
        pistaActual = uriStr;
        final Context app = c.getApplicationContext();
        final Uri uri = Uri.parse(uriStr);
        if (!iniciarPcm(app, uri)) {
            iniciarMediaPlayer(app, uri);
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
        pcmStop = true;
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
        if (uriStr == null || uriStr.isEmpty()) return Idioma.t(c, "Música: sin pista seleccionada");
        return Idioma.t(c, "Música: reproduciendo pista personalizada");
    }

    private static boolean iniciarPcm(Context c, Uri uri) {
        try {
            final MediaExtractor probe = new MediaExtractor();
            probe.setDataSource(c, uri, null);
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
            if (track < 0 || fmt == null) return false;

            pcmStop = false;
            final int audioTrackIdx = track;
            pcmThread = new Thread(() -> buclePcm(c, uri, audioTrackIdx), "MardestrellaBGM");
            pcmThread.setDaemon(true);
            pcmThread.start();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "AudioTrack PCM fallback a MediaPlayer: " + t.getMessage());
            return false;
        }
    }

    private static void buclePcm(Context c, Uri uri, int trackIdx) {
        MediaExtractor ex = null;
        MediaCodec codec = null;
        AudioTrack at = null;
        try {
            ex = new MediaExtractor();
            ex.setDataSource(c, uri, null);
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
                    .setBufferSizeInBytes(Math.max(minBuf * 2, 16384))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            at.setVolume(0.55f);
            at.play();

            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            byte[] pcmBuf = new byte[8192];
            while (!pcmStop && !Thread.currentThread().isInterrupted()) {
                int inIdx = codec.dequeueInputBuffer(10000);
                if (inIdx >= 0) {
                    ByteBuffer ib = codec.getInputBuffer(inIdx);
                    if (ib != null) {
                        int read = ex.readSampleData(ib, 0);
                        if (read < 0) {
                            ex.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
                            codec.queueInputBuffer(inIdx, 0, 0, 0, 0);
                        } else {
                            codec.queueInputBuffer(inIdx, 0, read, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 10000);
                if (outIdx >= 0) {
                    ByteBuffer ob = codec.getOutputBuffer(outIdx);
                    if (ob != null && info.size > 0) {
                        if (pcmBuf.length < info.size) pcmBuf = new byte[info.size];
                        ob.position(info.offset);
                        ob.get(pcmBuf, 0, info.size);
                        at.write(pcmBuf, 0, info.size);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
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

    private static void iniciarMediaPlayer(Context c, Uri uri) {
        try {
            player = new MediaPlayer();
            player.setDataSource(c, uri);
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
