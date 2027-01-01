package pa.com.buonosbistro.cocina;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.speech.tts.TextToSpeech;

import java.util.Locale;

/** Los mismos tonos que elige Cocina en ⚙️ (Melodía Buonos, Campana, Timbre…), sonando desde el equipo. */
class Sonido {
    static final int HZ = 22050;
    private static TextToSpeech voz;

    // {frecuencia, inicio s, duración s (0 = la del tono)}
    private static final double[][] BUONOS = {{784,0,.14},{659,.15,.14},{784,.3,.14},{1047,.45,.8},{880,1.35,.14},{784,1.5,.14},{659,1.65,.14},{587,1.8,.14},{523,1.95,.95}};
    private static final double[][] CAMPANA = {{880,0,0},{1175,.18,0},{1568,.36,0}};
    private static final double[][] TIMBRE = {{1568,0,0},{1568,.35,0}};
    private static final double[][] ALARMA = {{988,0,0},{740,.25,0},{988,.5,0},{740,.75,0}};
    private static final double[][] MARIMBA = {{523,0,0},{659,.15,0},{784,.3,0},{1047,.45,0}};

    /** onda: 0 seno, 1 triángulo, 2 cuadrada */
    private static short[] sintetizar(double[][] notas, int veces, int onda, double durTono) {
        double fin = 0;
        for (int r = 0; r < veces; r++) for (double[] n : notas) fin = Math.max(fin, r * 0.9 + n[1] + (n[2] > 0 ? n[2] : durTono));
        int total = (int) ((fin + 0.1) * HZ);
        double[] mez = new double[total];
        for (int r = 0; r < veces; r++) for (double[] n : notas) {
            double d = n[2] > 0 ? n[2] : durTono, t0 = r * 0.9 + n[1], vol = onda == 2 ? 0.35 : 0.8;
            int ini = (int) (t0 * HZ), len = (int) (d * HZ);
            for (int i = 0; i < len && ini + i < total; i++) {
                double t = (double) i / HZ, fase = (n[0] * t) % 1.0, v;
                if (onda == 2) v = fase < 0.5 ? 1 : -1;
                else if (onda == 1) v = 4 * Math.abs(fase - 0.5) - 1;
                else v = Math.sin(2 * Math.PI * fase);
                double env = Math.exp(-6.9 * t / d) * Math.min(1, i / (HZ * 0.004)); // caída como en la página, sin «clic»
                mez[ini + i] += v * vol * env;
            }
        }
        short[] pcm = new short[total];
        for (int i = 0; i < total; i++) pcm[i] = (short) (Math.max(-1, Math.min(1, mez[i])) * 32000);
        return pcm;
    }

    /** Volumen elegido con el botón 🔊 (10 a 100 %). Por defecto 60 %. */
    static int volumen(Context c) {
        return Math.max(10, Math.min(100, c.getSharedPreferences(CocinaService.PREFS, Context.MODE_PRIVATE).getInt("volumen", 60)));
    }

    static void guardarVolumen(Context c, int pct) {
        c.getSharedPreferences(CocinaService.PREFS, Context.MODE_PRIVATE).edit().putInt("volumen", Math.max(10, Math.min(100, pct))).apply();
        ponerVolumen(c);
    }

    static void ponerVolumen(Context c) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
            am.setStreamVolume(AudioManager.STREAM_ALARM, Math.max(1, Math.round(max * volumen(c) / 100f)), 0);
        } catch (Exception ignored) { }
    }

    static void sonar(Context c, String tono, String propio) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        ponerVolumen(c);
        if ("voz".equals(tono)) { hablar(c); return; }
        if ("propio".equals(tono) && propio != null && propio.startsWith("https://")) {
            try {
                MediaPlayer mp = new MediaPlayer();
                mp.setAudioStreamType(AudioManager.STREAM_ALARM);
                mp.setDataSource(propio);
                mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() { public void onCompletion(MediaPlayer m) { m.release(); } });
                mp.prepare();
                mp.start();
                Thread.sleep(Math.min(8000, Math.max(500, mp.getDuration())));
                return;
            } catch (Exception ignored) { /* si falla, suena la melodía */ }
        }
        short[] pcm;
        if ("campana".equals(tono)) pcm = sintetizar(CAMPANA, 3, 0, .16);
        else if ("timbre".equals(tono)) pcm = sintetizar(TIMBRE, 2, 1, .3);
        else if ("alarma".equals(tono)) pcm = sintetizar(ALARMA, 2, 2, .22);
        else if ("marimba".equals(tono)) pcm = sintetizar(MARIMBA, 2, 0, .25);
        else pcm = sintetizar(BUONOS, 1, 0, .2);
        tocar(pcm);
    }

    @SuppressWarnings("deprecation")
    private static void tocar(short[] pcm) {
        AudioTrack at = null;
        try {
            at = new AudioTrack(AudioManager.STREAM_ALARM, HZ, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, pcm.length * 2, AudioTrack.MODE_STATIC);
            at.write(pcm, 0, pcm.length);
            at.play();
            Thread.sleep(pcm.length * 1000L / HZ + 100);
        } catch (Exception ignored) {
        } finally {
            if (at != null) try { at.release(); } catch (Exception ignored) { }
        }
    }

    private static void hablar(final Context c) { decirTexto(c, "¡Nueva comanda en Buonos Bistró!"); }

    /** Dice un texto en voz alta (alertas de tiempo). Espera a que termine más o menos. */
    static void decirTexto(final Context c, final String texto) {
        if (texto == null || texto.trim().length() == 0) return;
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        ponerVolumen(c);
        if (voz == null) {
            voz = new TextToSpeech(c.getApplicationContext(), new TextToSpeech.OnInitListener() {
                public void onInit(int st) { if (st == TextToSpeech.SUCCESS) { voz.setLanguage(new Locale("es", "ES")); decir(texto); } }
            });
        } else decir(texto);
        try { Thread.sleep(Math.min(9000, 1500 + texto.length() * 70L)); } catch (Exception ignored) { }
    }

    /** Alarma fuerte (tiempo límite). */
    static void alarma(Context c) { sonar(c, "alarma", ""); }

    @SuppressWarnings("deprecation")
    private static void decir(String t) {
        java.util.HashMap<String, String> p = new java.util.HashMap<String, String>();
        p.put(TextToSpeech.Engine.KEY_PARAM_STREAM, String.valueOf(AudioManager.STREAM_ALARM));
        voz.speak(t, TextToSpeech.QUEUE_FLUSH, p);
    }
}
