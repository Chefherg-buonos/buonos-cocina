package pa.com.buonosbistro.cocina;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;


/**
 * Buonos Cocina: abre la pantalla de Cocina de Buonos Operaciones y le da a la página
 * acceso directo a la impresora interna del Sunmi (sin RawBT y sin toques).
 * La página llama a window.BuonosNativo.imprimir(base64 ESC/POS).
 */
public class MainActivity extends Activity {

    static final String HOST = "operaciones.buonosbistro.com.pa";
    static final String INICIO = "https://" + HOST + "/?bo_app=1&ir=cocina";

    private WebView web;
    private ConfigImpresora config;
    private final android.os.Handler ui = new android.os.Handler();
    private boolean sinRed = false;

    private void conectarImpresora() { Impresora.conectar(this); }

    /** Sin internet: muestra un aviso propio y reintenta sola cada 5 s. */
    private final Runnable reintentar = new Runnable() {
        @Override public void run() { if (sinRed) web.loadUrl(INICIO); }
    };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); // cocina: pantalla siempre encendida
        conectarImpresora();
        if (CocinaService.configurado(this)) CocinaService.iniciar(this);

        web = new WebView(this);
        // Botón fijo 🖨️ (abajo a la izquierda): impresora interna, externa Bluetooth o ninguna, sin depender de la página.
        android.widget.FrameLayout raiz = new android.widget.FrameLayout(this);
        raiz.addView(web, new android.widget.FrameLayout.LayoutParams(-1, -1));
        android.widget.Button bImp = new android.widget.Button(this);
        bImp.setText("🖨️");
        bImp.setTextSize(20);
        bImp.setAlpha(0.75f);
        bImp.setOnClickListener(v -> { if (config == null) config = new ConfigImpresora(MainActivity.this); config.abrir(); });
        int dp = (int) getResources().getDisplayMetrics().density;
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(56 * dp, 56 * dp, android.view.Gravity.BOTTOM | android.view.Gravity.START);
        lp.setMargins(8 * dp, 8 * dp, 8 * dp, 8 * dp);
        raiz.addView(bImp, lp);
        // Botón fijo 🔊: bajar o subir el volumen de los avisos (las teclas de volumen también lo cambian).
        android.widget.Button bVol = new android.widget.Button(this);
        bVol.setText("🔊");
        bVol.setTextSize(20);
        bVol.setAlpha(0.75f);
        bVol.setOnClickListener(v -> ventanaVolumen());
        android.widget.FrameLayout.LayoutParams lv = new android.widget.FrameLayout.LayoutParams(56 * dp, 56 * dp, android.view.Gravity.BOTTOM | android.view.Gravity.START);
        lv.setMargins(72 * dp, 8 * dp, 8 * dp, 8 * dp);
        raiz.addView(bVol, lv);
        setVolumeControlStream(android.media.AudioManager.STREAM_ALARM);
        setContentView(raiz);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false); // que suene la alerta sin tocar la pantalla
        s.setUserAgentString(s.getUserAgentString() + " BuonosCocina/1");
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Puente(), "BuonosNativo");
        // Que funcionen los avisos de la página (confirmar, escribir un motivo…): sin esto Android los ignora.
        web.setWebChromeClient(new android.webkit.WebChromeClient() {
            @Override public boolean onJsAlert(WebView v, String url, String msg, final android.webkit.JsResult r) {
                new android.app.AlertDialog.Builder(MainActivity.this).setMessage(msg)
                        .setPositiveButton("OK", (d, w) -> r.confirm()).setOnCancelListener(d -> r.confirm()).show();
                return true;
            }
            @Override public boolean onJsConfirm(WebView v, String url, String msg, final android.webkit.JsResult r) {
                new android.app.AlertDialog.Builder(MainActivity.this).setMessage(msg)
                        .setPositiveButton("Sí", (d, w) -> r.confirm()).setNegativeButton("No", (d, w) -> r.cancel())
                        .setOnCancelListener(d -> r.cancel()).show();
                return true;
            }
            @Override public boolean onJsPrompt(WebView v, String url, String msg, String def, final android.webkit.JsPromptResult r) {
                final android.widget.EditText campo = new android.widget.EditText(MainActivity.this);
                campo.setText(def == null ? "" : def);
                new android.app.AlertDialog.Builder(MainActivity.this).setMessage(msg).setView(campo)
                        .setPositiveButton("Aceptar", (d, w) -> r.confirm(campo.getText().toString())).setNegativeButton("Cancelar", (d, w) -> r.cancel())
                        .setOnCancelListener(d -> r.cancel()).show();
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost())) return false; // todo lo de Operaciones se queda dentro de la app
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
            @Override public void onPageFinished(WebView v, String url) { CookieManager.getInstance().flush(); }

            @SuppressWarnings("deprecation")
            @Override public void onReceivedError(WebView v, int codigo, String desc, String url) {
                sinRed = true;
                v.loadDataWithBaseURL(null, "<html><body style='font-family:sans-serif;text-align:center;padding:40px 20px;color:#333'>"
                        + "<h2 style='color:#7A1F2B'>Sin conexión</h2><p>Buonos Cocina está esperando internet.<br>Se conecta sola en unos segundos.</p>"
                        + "<p style='color:#999;font-size:13px'>" + desc + "</p></body></html>", "text/html", "UTF-8", null);
                ui.removeCallbacks(reintentar);
                ui.postDelayed(reintentar, 5000);
            }

            @Override public void onPageStarted(WebView v, String url, android.graphics.Bitmap f) {
                if (url != null && url.startsWith("https://")) sinRed = false;
            }
        });
        if (savedInstanceState != null) web.restoreState(savedInstanceState); else web.loadUrl(INICIO);
    }

    /** Lo que la página puede pedirle al equipo. */
    class Puente {
        @JavascriptInterface public String version() { return "5"; }

        /** ⚙️ Impresora del equipo: interna, externa por Bluetooth o ninguna. */
        @JavascriptInterface public void configImpresora() {
            ui.post(() -> { if (config == null) config = new ConfigImpresora(MainActivity.this); config.abrir(); });
        }
        @JavascriptInterface public String impresora() { return ImpresoraBT.modo(MainActivity.this) + "|" + ImpresoraBT.nombre(MainActivity.this); }

        /** Dice un texto en voz alta con la voz del equipo. */
        @JavascriptInterface public void hablar(final String texto) {
            new Thread(new Runnable() { public void run() { Sonido.decirTexto(MainActivity.this, texto); } }).start();
        }

        /** Diagnóstico para ⚙️: impresora, conexión con Operaciones y último error. */
        @JavascriptInterface public String estado() {
            return "Impresora: " + ImpresoraBT.modo(MainActivity.this) + " · " + Diag.impresora
                    + "\nSegundo plano: " + (CocinaService.activo ? "activo" : "apagado") + (CocinaService.configurado(MainActivity.this) ? "" : " (sin clave)")
                    + "\nÚltima consulta: " + Diag.hace(Diag.ultimaConsulta) + (Diag.ultimoCodigo > 0 ? " (" + Diag.ultimoCodigo + ")" : "")
                    + "\nÚltima impresión: " + Diag.hace(Diag.ultimaImpresion)
                    + (Diag.ultimoError.length() > 0 ? "\nÚltimo error: " + Diag.ultimoError : "");
        }

        /** La página (con la sesión de cocina) entrega la clave del equipo: arranca el segundo plano. */
        @JavascriptInterface public void guardarClave(String clave, String url) {
            if (clave == null || clave.length() < 32 || url == null || !url.startsWith("https://" + HOST + "/")) return;
            getSharedPreferences(CocinaService.PREFS, MODE_PRIVATE).edit().putString("clave", clave).putString("url", url.endsWith("/") ? url : url + "/").apply();
            CocinaService.iniciar(MainActivity.this);
        }

        /** Tono de comanda nueva elegido en ⚙️ (y la dirección del audio propio, si lo hay). */
        @JavascriptInterface public void guardarTono(String tono, String propio) {
            getSharedPreferences(CocinaService.PREFS, MODE_PRIVATE).edit().putString("tono", tono == null ? "buonos" : tono).putString("propio", propio == null ? "" : propio).apply();
        }

        /** Suena el tono elegido, desde el equipo (lo mismo que se oirá con la pantalla apagada). */
        @JavascriptInterface public void sonar() {
            final android.content.SharedPreferences p = getSharedPreferences(CocinaService.PREFS, MODE_PRIVATE);
            new Thread(new Runnable() { public void run() { Sonido.sonar(MainActivity.this, p.getString("tono", "buonos"), p.getString("propio", "")); } }).start();
        }

        /** Categorías que imprime este equipo (JSON de ids; vacío = todas). */
        @JavascriptInterface public void guardarCats(String json) {
            getSharedPreferences(CocinaService.PREFS, MODE_PRIVATE).edit().putString("cats", json == null ? "[]" : json).apply();
        }

        /** ¿El segundo plano está imprimiendo? (para que la página no imprima dos veces) */
        @JavascriptInterface public boolean servicio() {
            return CocinaService.activo && CocinaService.configurado(MainActivity.this);
        }

        @JavascriptInterface public void probar() {
            startService(new android.content.Intent(MainActivity.this, CocinaService.class).setAction("probar"));
        }

        @JavascriptInterface public boolean hayImpresora() {
            conectarImpresora();
            return Impresora.lista();
        }

        /** Imprime bytes ESC/POS (en base64) en la impresora interna. Devuelve false si no hay impresora. */
        @JavascriptInterface public boolean imprimir(String base64) {
            try { return Impresora.imprimir(MainActivity.this, Base64.decode(base64, Base64.DEFAULT)); }
            catch (Exception e) { Diag.ultimoError = "ticket inválido: " + e.getMessage(); return false; }
        }
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req != ConfigImpresora.PERMISO) return;
        for (int r : res) if (r != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            android.widget.Toast.makeText(this, "Sin ese permiso no puedo buscar impresoras Bluetooth.", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (config != null) config.buscar();
    }

    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }

    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); // nunca se sale de la app por accidente
    }

    @Override protected void onDestroy() {
        ui.removeCallbacks(reintentar);
        super.onDestroy();
    }

    /** Ventana del volumen: barra de 10 % a 100 %, se prueba al soltar. */
    private void ventanaVolumen() {
        final android.widget.TextView t = new android.widget.TextView(this);
        final android.widget.SeekBar sb = new android.widget.SeekBar(this);
        sb.setMax(9); // 10 %, 20 % … 100 %
        sb.setProgress(Sonido.volumen(this) / 10 - 1);
        t.setText("Volumen de los avisos: " + Sonido.volumen(this) + " %");
        t.setTextSize(18);
        t.setPadding(0, 0, 0, 24);
        sb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(android.widget.SeekBar s, int p, boolean u) { t.setText("Volumen de los avisos: " + (p + 1) * 10 + " %"); }
            public void onStartTrackingTouch(android.widget.SeekBar s) { }
            public void onStopTrackingTouch(android.widget.SeekBar s) { Sonido.guardarVolumen(MainActivity.this, (s.getProgress() + 1) * 10); probarSonido(); }
        });
        android.widget.LinearLayout ll = new android.widget.LinearLayout(this);
        ll.setOrientation(android.widget.LinearLayout.VERTICAL);
        int dp = (int) getResources().getDisplayMetrics().density;
        ll.setPadding(24 * dp, 16 * dp, 24 * dp, 8 * dp);
        ll.addView(t);
        ll.addView(sb);
        new android.app.AlertDialog.Builder(this).setTitle("🔊 Volumen").setView(ll)
                .setNeutralButton("Probar", (d, w) -> probarSonido())
                .setPositiveButton("Listo", null).show();
    }

    private void probarSonido() {
        final android.content.Context c = getApplicationContext();
        new Thread(() -> Sonido.sonar(c, "campana", "")).start();
    }

    /* Teclas de volumen: suben o bajan el volumen de los avisos de 10 en 10 (y queda guardado). */
    @Override public boolean onKeyDown(int code, android.view.KeyEvent e) {
        if (code == android.view.KeyEvent.KEYCODE_VOLUME_UP || code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) {
            int v = Sonido.volumen(this) + (code == android.view.KeyEvent.KEYCODE_VOLUME_UP ? 10 : -10);
            Sonido.guardarVolumen(this, v);
            android.widget.Toast.makeText(this, "🔊 Volumen de los avisos: " + Sonido.volumen(this) + " %", android.widget.Toast.LENGTH_SHORT).show();
            return true;
        }
        return super.onKeyDown(code, e);
    }
}
