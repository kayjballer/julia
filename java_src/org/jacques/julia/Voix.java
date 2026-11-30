package org.jacques.julia;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.LibraryLoader;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;
import java.io.File;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/* Voix de Niko : Piper (francais) via sherpa-onnx, 100 % local.
   Deux fils : l'un genere l'audio phrase par phrase, l'autre le joue ; la phrase suivante est donc
   prete pendant que la precedente se dit. Python appelle speak(), stop(), busy(), setSpeed(), stats(). */
public class Voix {
    private static class Item {
        final String text;
        final int ep;
        Item(String t, int e) { text = t; ep = e; }
    }

    private static class Clip {
        final short[] pcm;
        final int rate;
        final int ep;
        Clip(short[] p, int r, int e) { pcm = p; rate = r; ep = e; }
    }

    private static volatile OfflineTts tts = null;
    private static final LinkedBlockingQueue<Item> textQ = new LinkedBlockingQueue<Item>();
    private static final LinkedBlockingQueue<Clip> audioQ = new LinkedBlockingQueue<Clip>(3);
    private static final AtomicInteger pending = new AtomicInteger(0);
    private static volatile int epoch = 0;            /* change a chaque stop() : les phrases anciennes sont jetees */
    private static volatile float speed = 1.0f;
    private static volatile AudioTrack cur = null;
    private static volatile String lastStats = "aucune phrase encore";
    private static boolean started = false;

    private static String pickOnnx(File d) {
        File[] fs = d.listFiles();
        if (fs == null) return null;
        for (File f : fs) {
            if (f.getName().endsWith(".onnx")) return f.getAbsolutePath();
        }
        return null;
    }

    /* dir : dossier du modele Piper (fichier .onnx + tokens.txt + espeak-ng-data/) */
    public static synchronized String load(String dir) {
        if (tts != null) return "ok";
        try {
            LibraryLoader.setAutoLoadEnabled(false);
            try { System.loadLibrary("onnxruntime"); } catch (Throwable e) { }
            System.loadLibrary("sherpa-onnx-jni");
            File d = new File(dir);
            String model = pickOnnx(d);
            File tok = new File(d, "tokens.txt");
            File data = new File(d, "espeak-ng-data");
            if (model == null || !tok.exists() || !data.isDirectory()) {
                return "erreur fichiers de la voix manquants dans " + dir;
            }
            OfflineTtsVitsModelConfig vits = OfflineTtsVitsModelConfig.builder()
                .setModel(model)
                .setTokens(tok.getAbsolutePath())
                .setDataDir(data.getAbsolutePath())
                .build();
            OfflineTtsModelConfig mc = OfflineTtsModelConfig.builder()
                .setVits(vits).setNumThreads(2).setDebug(false).build();
            OfflineTtsConfig cfg = OfflineTtsConfig.builder().setModel(mc).build();
            OfflineTts engine = new OfflineTts(cfg);
            try { engine.generate("Bonjour.", 0, 1.0f); } catch (Throwable e) { }   /* echauffement */
            tts = engine;
            if (!started) { started = true; startThreads(); }
            return "ok";
        } catch (Throwable e) {
            return "erreur " + e;
        }
    }

    public static void setSpeed(float v) {
        if (v < 0.7f) v = 0.7f;
        if (v > 1.5f) v = 1.5f;
        speed = v;
    }

    public static void speak(String text) {
        if (tts == null || text == null) return;
        String t = text.trim();
        if (t.length() == 0) return;
        pending.incrementAndGet();
        textQ.add(new Item(t, epoch));
    }

    /* coupe tout de suite : phrases en attente jetees, lecture en cours arretee */
    public static void stop() {
        epoch++;
        pending.set(0);
        textQ.clear();
        audioQ.clear();
        AudioTrack t = cur;
        if (t != null) {
            try { t.pause(); t.flush(); } catch (Throwable e) { }
            try { t.stop(); } catch (Throwable e) { }
        }
    }

    /* vrai tant qu'une phrase est en attente, en cours de generation ou en cours de lecture */
    public static boolean busy() {
        return pending.get() > 0;
    }

    public static String stats() {
        return lastStats;
    }

    private static void done(int ep) {
        if (ep == epoch) pending.decrementAndGet();
    }

    private static AudioTrack makeTrack(int samples, int rate) {
        AudioAttributes a = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build();
        AudioFormat f = new AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(rate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build();
        return new AudioTrack(a, f, samples * 2, AudioTrack.MODE_STATIC, AudioManager.AUDIO_SESSION_ID_GENERATE);
    }

    private static void startThreads() {
        Thread g = new Thread(new Runnable() {
            public void run() { genLoop(); }
        }, "niko-voix-gen");
        g.setDaemon(true);
        g.start();
        Thread p = new Thread(new Runnable() {
            public void run() { playLoop(); }
        }, "niko-voix-play");
        p.setDaemon(true);
        p.start();
    }

    private static void genLoop() {
        while (true) {
            Item it;
            try { it = textQ.take(); } catch (InterruptedException e) { return; }
            if (it.ep != epoch) continue;
            OfflineTts engine = tts;
            if (engine == null) { done(it.ep); continue; }
            try {
                long t0 = System.nanoTime();
                GeneratedAudio ga = engine.generate(it.text, 0, speed);
                float[] f = ga.getSamples();
                int sr = ga.getSampleRate();
                if (f == null || f.length < 64 || sr <= 0) { done(it.ep); continue; }
                short[] pcm = new short[f.length];
                for (int i = 0; i < f.length; i++) {
                    float v = f[i];
                    if (v > 1f) v = 1f;
                    if (v < -1f) v = -1f;
                    pcm[i] = (short) (v * 32767f);
                }
                long genMs = (System.nanoTime() - t0) / 1000000L;
                long audMs = f.length * 1000L / sr;
                lastStats = String.format(java.util.Locale.US, "gen %d ms pour %d ms d'audio (x%.2f)",
                    genMs, audMs, audMs > 0 ? (double) genMs / audMs : 0.0);
                Clip c = new Clip(pcm, sr, it.ep);
                boolean queued = false;
                while (it.ep == epoch && !queued) {
                    queued = audioQ.offer(c, 200, TimeUnit.MILLISECONDS);
                }
            } catch (Throwable e) {
                lastStats = "erreur generation " + e;
                done(it.ep);
            }
        }
    }

    private static void playLoop() {
        while (true) {
            Clip c;
            try { c = audioQ.take(); } catch (InterruptedException e) { return; }
            if (c.ep != epoch) continue;
            AudioTrack tr = null;
            try {
                tr = makeTrack(c.pcm.length, c.rate);
                cur = tr;
                tr.write(c.pcm, 0, c.pcm.length);
                if (c.ep == epoch) {
                    tr.play();
                    long end = System.currentTimeMillis() + c.pcm.length * 1000L / c.rate + 800;
                    while (c.ep == epoch && System.currentTimeMillis() < end) {
                        int head = tr.getPlaybackHeadPosition();
                        if (head >= c.pcm.length - 64) break;
                        Thread.sleep(10);
                    }
                }
            } catch (Throwable e) {
                lastStats = "erreur lecture " + e;
            } finally {
                cur = null;
                if (tr != null) {
                    try { tr.stop(); } catch (Throwable e) { }
                    try { tr.release(); } catch (Throwable e) { }
                }
                done(c.ep);
            }
        }
    }
}
