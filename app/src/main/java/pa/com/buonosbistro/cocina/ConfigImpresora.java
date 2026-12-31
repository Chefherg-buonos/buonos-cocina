package pa.com.buonosbistro.cocina;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ⚙️ Impresora del equipo: interna del Sunmi, externa por Bluetooth o ninguna (solo pantalla).
 * «Buscar impresora» encuentra las cercanas, la vincula desde aquí (prueba las claves 0000 y 1234),
 * adivina el papel por el nombre y, si no, imprime una prueba con reglas de 58 y 80 mm.
 */
class ConfigImpresora {
    static final int PERMISO = 77;
    private final Activity a;
    private final Handler ui = new Handler();
    private final Map<String, BluetoothDevice> vistas = new LinkedHashMap<>();
    private BroadcastReceiver receptor;
    private ProgressDialog espera;

    ConfigImpresora(Activity a) { this.a = a; }

    void abrir() {
        String modo = ImpresoraBT.modo(a);
        String externa = ImpresoraBT.mac(a).isEmpty() ? "Externa por Bluetooth (sin elegir)" : "Externa: " + ImpresoraBT.nombre(a) + " · " + ImpresoraBT.papel(a) + " mm";
        final String[] ops = { "Interna del Sunmi", externa, "Ninguna (solo pantalla, no imprime)" };
        final String[] cod = { "interna", "bt", "ninguna" };
        int sel = "bt".equals(modo) ? 1 : "ninguna".equals(modo) ? 2 : 0;
        new AlertDialog.Builder(a).setTitle("🖨️ Impresora de este equipo")
                .setSingleChoiceItems(ops, sel, (d, w) -> {
                    d.dismiss();
                    if (w == 1) { menuExterna(); return; }
                    guardarModo(cod[w]);
                    Toast.makeText(a, w == 0 ? "Imprime en la impresora del Sunmi" : "Impresión apagada: las comandas solo se ven en pantalla", Toast.LENGTH_LONG).show();
                })
                .setNegativeButton("Cerrar", null).show();
    }

    private void guardarModo(String m) {
        ImpresoraBT.prefs(a).edit().putString("imp_modo", m).apply();
        ImpresoraBT.cerrar();
        if ("interna".equals(m)) Impresora.conectar(a);
        Diag.impresora = "interna".equals(m) ? Diag.impresora : ("bt".equals(m) ? "externa: " + ImpresoraBT.nombre(a) : "apagada (solo pantalla)");
    }

    private void menuExterna() {
        List<String> ops = new ArrayList<>();
        final boolean hay = !ImpresoraBT.mac(a).isEmpty();
        if (hay) { ops.add("✅ Usar " + ImpresoraBT.nombre(a)); ops.add("🧾 Imprimir prueba"); ops.add("📏 Cambiar papel (" + ImpresoraBT.papel(a) + " mm)"); }
        ops.add("🔍 Buscar impresora");
        final String[] arr = ops.toArray(new String[0]);
        new AlertDialog.Builder(a).setTitle("Impresora Bluetooth externa").setItems(arr, (d, w) -> {
            String o = arr[w];
            if (o.startsWith("✅")) { guardarModo("bt"); Toast.makeText(a, "Imprime en " + ImpresoraBT.nombre(a), Toast.LENGTH_LONG).show(); }
            else if (o.startsWith("🧾")) prueba();
            else if (o.startsWith("📏")) elegirPapel(0);
            else buscar();
        }).setNegativeButton("Atrás", (d, w) -> abrir()).show();
    }

    /* ---------- Buscar y vincular ---------- */

    private boolean pedirPermisos() {
        List<String> faltan = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (a.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) faltan.add(Manifest.permission.BLUETOOTH_SCAN);
            if (a.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) faltan.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else if (a.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            faltan.add(Manifest.permission.ACCESS_FINE_LOCATION); // Android pide «ubicación» para buscar equipos Bluetooth
        }
        if (faltan.isEmpty()) return true;
        a.requestPermissions(faltan.toArray(new String[0]), PERMISO);
        return false;
    }

    void buscar() {
        BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
        if (ad == null) { Toast.makeText(a, "Este equipo no tiene Bluetooth", Toast.LENGTH_LONG).show(); return; }
        if (!pedirPermisos()) return; // vuelve aquí cuando se acepten (MainActivity.onRequestPermissionsResult)
        if (!ad.isEnabled()) {
            try { ad.enable(); } catch (Exception ignored) { }
            ui.postDelayed(this::buscar, 2500);
            Toast.makeText(a, "Encendiendo el Bluetooth…", Toast.LENGTH_SHORT).show();
            return;
        }
        vistas.clear();
        try { for (BluetoothDevice d : ad.getBondedDevices()) vistas.put(d.getAddress(), d); } catch (Exception ignored) { }
        receptor = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (BluetoothDevice.ACTION_FOUND.equals(i.getAction())) {
                    BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                    if (d != null) vistas.put(d.getAddress(), d);
                } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(i.getAction())) {
                    terminarBusqueda();
                }
            }
        };
        IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        a.registerReceiver(receptor, f);
        espera = ProgressDialog.show(a, "Buscando impresoras…", "Enciende la impresora y déjala cerca del Sunmi.", true, true, d -> terminarBusqueda());
        try { ad.cancelDiscovery(); ad.startDiscovery(); } catch (Exception e) { terminarBusqueda(); }
        ui.postDelayed(this::terminarBusqueda, 12000);
    }

    private void terminarBusqueda() {
        if (receptor == null) return;
        try { a.unregisterReceiver(receptor); } catch (Exception ignored) { }
        receptor = null;
        try { BluetoothAdapter.getDefaultAdapter().cancelDiscovery(); } catch (Exception ignored) { }
        if (espera != null) { try { espera.dismiss(); } catch (Exception ignored) { } espera = null; }
        final List<BluetoothDevice> lista = new ArrayList<>();
        List<String> nombres = new ArrayList<>();
        // Primero las que parecen impresoras (por su tipo o su nombre), luego el resto.
        for (int pas = 0; pas < 2; pas++) for (BluetoothDevice d : vistas.values()) {
            boolean imp = pareceImpresora(d);
            if ((pas == 0) != imp) continue;
            lista.add(d);
            String n = nombreDe(d);
            nombres.add((imp ? "🖨️ " : "") + n + (d.getBondState() == BluetoothDevice.BOND_BONDED ? " · vinculada" : ""));
        }
        if (lista.isEmpty()) {
            new AlertDialog.Builder(a).setMessage("No encontré impresoras. Revisa que esté encendida, con batería y cerca, y vuelve a buscar.")
                    .setPositiveButton("Buscar otra vez", (d, w) -> buscar()).setNegativeButton("Cerrar", null).show();
            return;
        }
        new AlertDialog.Builder(a).setTitle("Elige tu impresora").setItems(nombres.toArray(new String[0]), (d, w) -> elegir(lista.get(w)))
                .setNegativeButton("Cancelar", null).show();
    }

    private static String nombreDe(BluetoothDevice d) {
        String n = null;
        try { n = d.getName(); } catch (Exception ignored) { }
        return n == null || n.isEmpty() ? d.getAddress() : n;
    }

    private static boolean pareceImpresora(BluetoothDevice d) {
        try { BluetoothClass c = d.getBluetoothClass(); if (c != null && c.getMajorDeviceClass() == BluetoothClass.Device.Major.IMAGING) return true; } catch (Exception ignored) { }
        String n = nombreDe(d).toUpperCase();
        return n.contains("PRINT") || n.contains("POS") || n.contains("PT-") || n.contains("MTP") || n.contains("RPP") || n.contains("XP-") || n.contains("GOOJPRT") || n.contains("THERMAL") || n.contains("58") || n.contains("80");
    }

    private void elegir(final BluetoothDevice d) {
        if (d.getBondState() == BluetoothDevice.BOND_BONDED) { guardar(d); return; }
        // Vincular desde aquí: se responde solo con 0000 (o 1234) si la impresora pide clave.
        final BroadcastReceiver r = new BroadcastReceiver() {
            int intentos = 0;
            @Override public void onReceive(Context c, Intent i) {
                BluetoothDevice x = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (x == null || !x.getAddress().equals(d.getAddress())) return;
                if (BluetoothDevice.ACTION_PAIRING_REQUEST.equals(i.getAction())) {
                    try { x.setPin((intentos++ == 0 ? "0000" : "1234").getBytes()); } catch (Exception ignored) { }
                } else if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(i.getAction())) {
                    int st = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1);
                    if (st == BluetoothDevice.BOND_BONDED) { try { a.unregisterReceiver(this); } catch (Exception ignored) { } guardar(x); }
                    else if (st == BluetoothDevice.BOND_NONE && intentos > 0) {
                        try { a.unregisterReceiver(this); } catch (Exception ignored) { }
                        Toast.makeText(a, "No se pudo vincular. Vincúlala en Ajustes → Bluetooth (clave en su manual) y vuelve a buscar.", Toast.LENGTH_LONG).show();
                    }
                }
            }
        };
        IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_PAIRING_REQUEST);
        f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        f.setPriority(IntentFilter.SYSTEM_HIGH_PRIORITY - 1);
        a.registerReceiver(r, f);
        Toast.makeText(a, "Vinculando " + nombreDe(d) + "…", Toast.LENGTH_SHORT).show();
        try { d.createBond(); } catch (Exception e) { Toast.makeText(a, "No se pudo vincular: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
    }

    private void guardar(BluetoothDevice d) {
        String n = nombreDe(d);
        int papel = ImpresoraBT.papelPorNombre(n);
        ImpresoraBT.prefs(a).edit().putString("bt_mac", d.getAddress()).putString("bt_nombre", n).apply();
        guardarModo("bt");
        if (papel > 0) {
            ImpresoraBT.prefs(a).edit().putInt("bt_papel", papel).apply();
            Toast.makeText(a, "✅ " + n + " lista · papel de " + papel + " mm", Toast.LENGTH_LONG).show();
            prueba();
        } else {
            imprimirEnFondo(Ticket.reglas(n), () -> elegirPapel(1));
        }
    }

    /** 1 = viene de la prueba con reglas. */
    private void elegirPapel(int desdePrueba) {
        final int[] v = { 58, 80 };
        new AlertDialog.Builder(a).setTitle(desdePrueba == 1 ? "¿Qué regla salió completa en una línea?" : "Ancho del papel")
                .setItems(new String[] { "58 mm (la de 80 se partió en dos)", "80 mm (la de 80 salió en una línea)" }, (d, w) -> {
                    ImpresoraBT.prefs(a).edit().putInt("bt_papel", v[w]).apply();
                    Toast.makeText(a, "Papel de " + v[w] + " mm guardado", Toast.LENGTH_SHORT).show();
                }).show();
    }

    private void prueba() { imprimirEnFondo(Ticket.prueba(), null); }

    private void imprimirEnFondo(final byte[] datos, final Runnable despues) {
        final ProgressDialog p = ProgressDialog.show(a, null, "Imprimiendo…", true, false);
        new Thread(() -> {
            final boolean ok = ImpresoraBT.imprimir(a, datos);
            ui.post(() -> {
                try { p.dismiss(); } catch (Exception ignored) { }
                if (!ok) Toast.makeText(a, "No imprimió: " + Diag.ultimoError, Toast.LENGTH_LONG).show();
                if (despues != null) despues.run();
            });
        }).start();
    }
}
