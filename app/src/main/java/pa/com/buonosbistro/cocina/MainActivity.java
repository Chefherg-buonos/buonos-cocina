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

import com.sunmi.peripheral.printer.InnerPrinterCallback;
import com.sunmi.peripheral.printer.InnerPrinterManager;
import com.sunmi.peripheral.printer.SunmiPrinterService;

/**
 * Buonos Cocina: abre la pantalla de Cocina de Buonos Operaciones y le da a la página
 * acceso directo a la impresora interna del Sunmi (sin RawBT y sin toques).
 * La página llama a window.BuonosNativo.imprimir(base64 ESC/POS).
 */
public class MainActivity extends Activity {

    static final String HOST = "operaciones.buonosbistro.com.pa";
    static final String INICIO = "https://" + HOST + "/?bo_app=1&ir=cocina";

    private WebView web;
    private volatile SunmiPrinterService impresora;

    private final InnerPrinterCallback alConectar = new InnerPrinterCallback() {
        @Override protected void onConnected(SunmiPrinterService service) { impresora = service; }
        @Override protected void onDisconnected() { impresora = null; }
    };

    private void conectarImpresora() {
        try { InnerPrinterManager.getInstance().bindService(this, alConectar); } catch (Exception ignored) { }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); // cocina: pantalla siempre encendida
        conectarImpresora();
        if (CocinaService.configurado(this)) CocinaService.iniciar(this);

        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false); // que suene la alerta sin tocar la pantalla
        s.setUserAgentString(s.getUserAgentString() + " BuonosCocina/1");
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Puente(), "BuonosNativo");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost())) return false; // todo lo de Operaciones se queda dentro de la app
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
            @Override public void onPageFinished(WebView v, String url) { CookieManager.getInstance().flush(); }
        });
        if (savedInstanceState != null) web.restoreState(savedInstanceState); else web.loadUrl(INICIO);
    }

    /** Lo que la página puede pedirle al equipo. */
    class Puente {
        @JavascriptInterface public String version() { return "2"; }

        /** La página (con la sesión de cocina) entrega la clave del equipo: arranca el segundo plano. */
        @JavascriptInterface public void guardarClave(String clave, String url) {
            if (clave == null || clave.length() < 32 || url == null || !url.startsWith("https://" + HOST + "/")) return;
            getSharedPreferences(CocinaService.PREFS, MODE_PRIVATE).edit().putString("clave", clave).putString("url", url.endsWith("/") ? url : url + "/").apply();
            CocinaService.iniciar(MainActivity.this);
        }

        /** ¿El segundo plano está imprimiendo? (para que la página no imprima dos veces) */
        @JavascriptInterface public boolean servicio() {
            return CocinaService.activo && CocinaService.configurado(MainActivity.this);
        }

        @JavascriptInterface public void probar() {
            startService(new android.content.Intent(MainActivity.this, CocinaService.class).setAction("probar"));
        }

        @JavascriptInterface public boolean hayImpresora() {
            if (impresora == null) conectarImpresora();
            return impresora != null;
        }

        /** Imprime bytes ESC/POS (en base64) en la impresora interna. Devuelve false si no hay impresora. */
        @JavascriptInterface public boolean imprimir(String base64) {
            SunmiPrinterService p = impresora;
            if (p == null) { conectarImpresora(); return false; }
            try {
                byte[] datos = Base64.decode(base64, Base64.DEFAULT);
                p.sendRAWData(datos, null);
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }

    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); // nunca se sale de la app por accidente
    }

    @Override protected void onDestroy() {
        try { InnerPrinterManager.getInstance().unBindService(this, alConectar); } catch (Exception ignored) { }
        super.onDestroy();
    }
}
