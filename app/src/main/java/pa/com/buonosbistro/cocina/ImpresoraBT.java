package pa.com.buonosbistro.cocina;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.SharedPreferences;

import java.io.OutputStream;
import java.util.UUID;

/**
 * Impresora térmica externa por Bluetooth clásico (SPP / ESC/POS).
 * Se le mandan los mismos bytes ESC/POS que arma Operaciones (las impresoras genéricas los entienden tal cual).
 * Mantiene la conexión abierta; si se cae, reconecta en el siguiente ticket.
 */
class ImpresoraBT {
    private static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private static BluetoothSocket socket;
    private static OutputStream salida;
    private static String macActual = "";

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(CocinaService.PREFS, Context.MODE_PRIVATE); }

    /** «interna» (la del Sunmi), «bt» (externa) o «ninguna» (no imprime; la pantalla sigue igual). */
    static String modo(Context c) { return prefs(c).getString("imp_modo", "interna"); }
    static String mac(Context c) { return prefs(c).getString("bt_mac", ""); }
    static String nombre(Context c) { return prefs(c).getString("bt_nombre", ""); }
    static int papel(Context c) { return prefs(c).getInt("bt_papel", 58); }

    /** Columnas de la comanda según la impresora que se usa. */
    static int columnas(Context c) { return "bt".equals(modo(c)) && papel(c) == 80 ? 48 : 32; }
    /** Letras por línea con letra alta: el Sunmi también la ensancha; las externas no. */
    static int columnasAlto(Context c) { return "bt".equals(modo(c)) ? columnas(c) : 21; }

    /** Adivina el ancho del papel por el nombre (ej. «PT-210 58mm», «POS-80»). 0 = no se sabe. */
    static int papelPorNombre(String n) {
        if (n == null) return 0;
        String s = n.toUpperCase();
        if (s.matches(".*(^|[^0-9])80([^0-9]|MM|$).*")) return 80;
        if (s.matches(".*(^|[^0-9])58([^0-9]|MM|$).*")) return 58;
        return 0;
    }

    static synchronized void cerrar() {
        try { if (salida != null) salida.close(); } catch (Exception ignored) { }
        try { if (socket != null) socket.close(); } catch (Exception ignored) { }
        salida = null; socket = null; macActual = "";
    }

    private static synchronized OutputStream conectar(Context c) throws Exception {
        String m = mac(c);
        if (m.isEmpty()) throw new Exception("no hay impresora Bluetooth elegida");
        if (salida != null && m.equals(macActual) && socket != null && socket.isConnected()) return salida;
        cerrar();
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) throw new Exception("este equipo no tiene Bluetooth");
        if (!a.isEnabled()) throw new Exception("el Bluetooth está apagado");
        try { a.cancelDiscovery(); } catch (Exception ignored) { }
        BluetoothDevice d = a.getRemoteDevice(m);
        BluetoothSocket s;
        try {
            s = d.createRfcommSocketToServiceRecord(SPP);
            s.connect();
        } catch (Exception e) { // algunas impresoras baratas solo aceptan el canal 1 directo
            s = (BluetoothSocket) d.getClass().getMethod("createRfcommSocket", int.class).invoke(d, 1);
            s.connect();
        }
        socket = s; salida = s.getOutputStream(); macActual = m;
        Diag.impresora = "externa conectada: " + nombre(c);
        return salida;
    }

    /** Manda los bytes; si la conexión estaba caída, reintenta una vez. */
    static synchronized boolean imprimir(Context c, byte[] datos) {
        for (int intento = 0; intento < 2; intento++) {
            try {
                OutputStream o = conectar(c);
                for (int i = 0; i < datos.length; i += 512) { // por partes: las impresoras con poca memoria no se atoran
                    o.write(datos, i, Math.min(512, datos.length - i));
                    o.flush();
                    Thread.sleep(20);
                }
                Diag.ultimaImpresion = System.currentTimeMillis();
                Diag.ultimoError = "";
                return true;
            } catch (Exception e) {
                Diag.ultimoError = "impresora externa: " + e.getMessage();
                Diag.impresora = "externa sin conexión: " + nombre(c);
                cerrar();
            }
        }
        return false;
    }
}
