package pa.com.buonosbistro.cocina;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;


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

    static void iniciar(Context c) {
        Intent i = new Intent(c, CocinaService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    static boolean configurado(Context c) {
        return c.getSharedPreferences(PREFS, MODE_PRIVATE).getString("clave", "").length() >= 32;
    }

    @Override public void onCreate() {
        super.onCreate();
        Impresora.conectar(this);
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
        Impresora.conectar(this);
        String cats = p.getString("cats", "[]");
        String r = pedir(base + "pendiente", clave, "{\"cats\":" + (cats.startsWith("[") ? cats : "[]") + "}");
        if (r == null) return;
        ultimoOk = System.currentTimeMillis();
        Diag.ultimaConsulta = ultimoOk;
        JSONObject resp = new JSONObject(r);
        JSONArray coms = resp.optJSONArray("comandas");
        imprimirRecibos(base, clave, resp.optJSONArray("recibos"));
        imprimirWeb(base, clave, resp.optJSONArray("web"));
        if (coms == null || coms.length() == 0) return;
        if (!Impresora.lista()) { Diag.ultimoError = "hay comandas pero la impresora no está conectada"; return; } // no se marca nada: sale apenas vuelva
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

    private boolean imprimir(byte[] datos) { return Impresora.imprimir(this, datos); }

    /** Pedidos de la página web: salen como comanda con los datos de entrega. */
    private void imprimirWeb(String base, String clave, JSONArray web) throws Exception {
        if (web == null || web.length() == 0 || !Impresora.lista()) return;
        sonar();
        JSONArray hechos = new JSONArray();
        for (int i = 0; i < web.length(); i++) {
            JSONObject k = web.getJSONObject(i);
            if (imprimir(Ticket.comanda(k))) hechos.put(k.optInt("web_id"));
        }
        if (hechos.length() > 0) pedir(base + "hecho", clave, new JSONObject().put("web", hechos).toString());
    }

    /** Recibos y facturas de Uber Eats / PedidosYa: llegan ya armados desde la caja (igual que siempre, con CUFE y QR). */
    private void imprimirRecibos(String base, String clave, JSONArray recs) throws Exception {
        if (recs == null || recs.length() == 0 || !Impresora.lista()) return;
        JSONArray hechos = new JSONArray();
        for (int i = 0; i < recs.length(); i++) {
            JSONObject x = recs.getJSONObject(i);
            byte[] datos;
            try { datos = android.util.Base64.decode(x.optString("datos"), android.util.Base64.DEFAULT); } catch (Exception e) { continue; }
            if (imprimir(datos)) hechos.put(x.optString("id"));
        }
        if (hechos.length() > 0) pedir(base + "hecho", clave, new JSONObject().put("recibos", hechos).toString());
    }

    private void sonar() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        Sonido.sonar(this, p.getString("tono", "buonos"), p.getString("propio", ""));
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
            Diag.ultimoCodigo = cod;
            if (cod == 401 || cod == 403) { Diag.ultimoError = "la clave del equipo ya no sirve: vuelve a entrar con el usuario de cocina"; getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove("clave").apply(); return null; }
            if (cod != 200) { Diag.ultimoError = "el servidor respondió " + cod; return null; }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return out.toString("UTF-8");
        } catch (Exception e) {
            Diag.ultimoError = "sin conexión: " + e.getMessage();
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    @Override public void onDestroy() {
        activo = false;
        if (wake != null && wake.isHeld()) wake.release();
        if (wifi != null && wifi.isHeld()) wifi.release();
        if (hilo != null) hilo.quitSafely();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
