package pa.com.buonosbistro.cocina;

import android.content.Context;
import android.os.RemoteException;

import com.sunmi.peripheral.printer.InnerPrinterCallback;
import com.sunmi.peripheral.printer.InnerPrinterManager;
import com.sunmi.peripheral.printer.InnerResultCallback;
import com.sunmi.peripheral.printer.SunmiPrinterService;

/** Impresora interna del Sunmi, compartida por la pantalla y el segundo plano. */
class Impresora {
    private static volatile SunmiPrinterService servicio;
    private static volatile boolean conectando = false;

    private static final InnerPrinterCallback alConectar = new InnerPrinterCallback() {
        @Override protected void onConnected(SunmiPrinterService s) { servicio = s; conectando = false; Diag.impresora = "conectada"; }
        @Override protected void onDisconnected() { servicio = null; conectando = false; Diag.impresora = "desconectada"; }
    };

    static void conectar(Context c) {
        if (servicio != null || conectando) return;
        conectando = true;
        try {
            boolean ok = InnerPrinterManager.getInstance().bindService(c.getApplicationContext(), alConectar);
            if (!ok) { conectando = false; Diag.impresora = "no encontré el servicio de impresión de Sunmi"; }
        } catch (Exception e) {
            conectando = false;
            Diag.impresora = "error al conectar: " + e.getMessage();
        }
    }

    static boolean lista() { return servicio != null; }

    private static final InnerResultCallback resultado = new InnerResultCallback() {
        @Override public void onRunResult(boolean ok) throws RemoteException { if (!ok) Diag.ultimoError = "la impresora no aceptó una orden"; }
        @Override public void onReturnString(String r) throws RemoteException { }
        @Override public void onRaiseException(int code, String msg) throws RemoteException { Diag.ultimoError = "impresora: " + msg + " (" + code + ")"; }
        @Override public void onPrintResult(int code, String msg) throws RemoteException { if (code != 0) Diag.ultimoError = "impresora: " + msg + " (" + code + ")"; }
    };

    /** Manda bytes ESC/POS. Devuelve false si no hay impresora o falló. */
    static boolean imprimir(Context c, byte[] datos) {
        SunmiPrinterService s = servicio;
        if (s == null) { conectar(c); Diag.ultimoError = "impresora no conectada todavía"; return false; }
        EscPosSunmi.cargarMarca(c);
        try {
            EscPosSunmi.imprimir(s, datos, resultado); // órdenes propias de Sunmi (los bytes crudos los rechaza)
            Diag.ultimaImpresion = System.currentTimeMillis();
            Diag.ultimoError = "";
            return true;
        } catch (Exception e) {
            Diag.ultimoError = "al imprimir: " + e.getMessage();
            servicio = null;
            conectar(c);
            return false;
        }
    }
}
