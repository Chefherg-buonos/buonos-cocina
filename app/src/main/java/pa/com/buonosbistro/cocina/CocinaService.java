package pa.com.buonosbistro.cocina;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;

import com.sunmi.peripheral.printer.InnerPrinterCallback;
import com.sunmi.peripheral.printer.InnerPrinterManager;
import com.sunmi.peripheral.printer.SunmiPrinterService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Segundo plano: cada pocos segundos pregunta a Operaciones por comandas nuevas, suena y las imprime
 * en la impresora interna, aunque la pantalla esté apagada o haya otra app abierta.
 */
public class CocinaService extends Service {

    static final String PREFS = "cocina";
    static final String CANAL = "cocina";
    static final long CADA_MS = 4000;
    static volatile boolean activo = false;
    static volatile long ultimoOk = 0;

    private HandlerThread hilo;
    private Handler h;
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private volatile SunmiPrinterService impresora;

    private final InnerPrinterCallback alConectar = new InnerPrinterCallback() {
        @Override protected void onConnected(SunmiPrinterService service) { impresora = service; }
        @Override protected void onDisconnected() { impresora = null; }
    };

    static void iniciar(Context c) {
        Intent i = new Intent(c, CocinaService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    static boolean configurado(Context c) {
        return c.getSharedPreferences(PREFS, MODE_PRIVATE).getString("clave", "").length() >= 32;
    }

    @Override public void onCreate() {
        super.onCreate();
        try { InnerPrinterManager.getInstance().bindService(this, alConectar); } catch (Exception ignored) { }
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "buonos:cocina");
        wake.setReferenceCounted(false);
        wake.acquire();
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        if (wm != null) { wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "buonos:cocina"); wifi.acquire(); }
        hilo = new HandlerThread("cocina");
        hilo.start();
        h = new Handler(hilo.getLooper());
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, aviso("Esperando comandas…"));
        if (!activo) { activo = true; h.post(ciclo); }
        if (intent != null && "probar".equals(intent.getAction())) h.post(new Runnable() { public void run() { sonar(); imprimir(Ticket.prueba()); } });
        return START_STICKY; // si Android lo cierra, lo vuelve a abrir
    }

    private Notification aviso(String texto) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANAL) == null) {
            nm.createNotificationChannel(new NotificationChannel(CANAL, "Cocina activa", NotificationManager.IMPORTANCE_LOW));
        }
        PendingIntent abrir = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CANAL) : new Notification.Builder(this);
        return nb.setContentTitle("Buonos Cocina activa").setContentText(texto)
                .setSmallIcon(android.R.drawable.ic_menu_agenda).setOngoing(true).setContentIntent(abrir).build();
    }

    private final Runnable ciclo = new Runnable() {
        @Override public void run() {
            try { revisar(); } catch (Exception ignored) { }
            if (activo) h.postDelayed(this, CADA_MS);
        }
    };

    private void revisar() throws Exception {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        String clave = p.getString("clave", ""), base = p.getString("url", "");
        if (clave.length() < 32 || !base.startsWith("https://")) return;
        if (impresora == null) { try { InnerPrinterManager.getInstance().bindService(this, alConectar); } catch (Exception ignored) { } }
        String r = pedir(base + "pendiente", clave, "{}");
        if (r == null) return;
        ultimoOk = System.currentTimeMillis();
        JSONArray coms = new JSONObject(r).optJSONArray("comandas");
        if (coms == null || coms.length() == 0) return;
        if (impresora == null) return; // sin impresora no se marca nada: sale apenas vuelva
        sonar();
        JSONArray hechos = new JSONArray();
        for (int i = 0; i < coms.length(); i++) {
            JSONObject k = coms.getJSONObject(i);
            if (imprimir(Ticket.comanda(k))) {
                JSONArray its = k.optJSONArray("items");
                if (its != null) for (int j = 0; j < its.length(); j++) hechos.put(its.getJSONObject(j).optInt("id"));
            }
        }
        if (hechos.length() > 0) {
            pedir(base + "hecho", clave, new JSONObject().put("items", hechos).toString());
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(1, aviso("Última comanda impresa a las " + android.text.format.DateFormat.format("h:mm a", System.currentTimeMillis())));
        }
    }

    private boolean imprimir(byte[] datos) {
        SunmiPrinterService s = impresora;
        if (s == null) return false;
        try { s.sendRAWData(datos, null); return true; } catch (Exception e) { return false; }
    }

    private void sonar() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
            am.setStreamVolume(AudioManager.STREAM_ALARM, max, 0);
            final ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_ALARM, 100);
            // Timbre de cocina: tres toques, distinto a cualquier otra app
            for (int i = 0; i < 3; i++) { tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 350); Thread.sleep(550); }
            tg.release();
        } catch (Exception ignored) { }
    }

    /** POST con la clave del equipo. Devuelve el cuerpo, o null si falló. Si la clave ya no sirve, la borra. */
    private String pedir(String url, String clave, String cuerpo) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("X-Bo-Cocina", clave);
            OutputStream o = c.getOutputStream();
            o.write(cuerpo.getBytes("UTF-8"));
            o.close();
            int cod = c.getResponseCode();
            if (cod == 401 || cod == 403) { getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove("clave").apply(); return null; }
            if (cod != 200) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return out.toString("UTF-8");
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    @Override public void onDestroy() {
        activo = false;
        try { InnerPrinterManager.getInstance().unBindService(this, alConectar); } catch (Exception ignored) { }
        if (wake != null && wake.isHeld()) wake.release();
        if (wifi != null && wifi.isHeld()) wifi.release();
        if (hilo != null) hilo.quitSafely();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
