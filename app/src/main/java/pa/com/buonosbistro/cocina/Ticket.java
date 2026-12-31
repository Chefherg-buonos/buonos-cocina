package pa.com.buonosbistro.cocina;

import java.io.ByteArrayOutputStream;
import java.text.Normalizer;

import org.json.JSONArray;
import org.json.JSONObject;

/** Comanda en ESC/POS (58 mm, 32 columnas, página de códigos PC850), igual a la que imprime Operaciones. */
class Ticket {
    private final ByteArrayOutputStream b = new ByteArrayOutputStream();
    private final int ancho = Impresora.app() != null ? ImpresoraBT.columnas(Impresora.app()) : 32;
    /** Letras por línea con letra alta en el Sunmi (la agranda también a lo ancho). */
    static int ALTO() { return Impresora.app() != null ? ImpresoraBT.columnasAlto(Impresora.app()) : 21; }

    Ticket() { raw(0x1B, 0x40); raw(0x1B, 0x74, 2); }

    Ticket raw(int... x) { for (int v : x) b.write(v); return this; }

    private void bytes(String t) {
        if (t == null) return;
        t = t.replaceAll("[·•–—]", "-").replaceAll("[“”]", "\"").replaceAll("[‘’]", "'");
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (ch < 128) { b.write(ch); continue; }
            int c = cp850(ch);
            if (c > 0) { b.write(c); continue; }
            String s = Normalizer.normalize(String.valueOf(ch), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
            b.write(s.length() > 0 && s.charAt(0) < 128 ? s.charAt(0) : '?');
        }
    }

    private static int cp850(char ch) {
        switch (ch) {
            case '×': return 0x9E; case 'á': return 0xA0; case 'é': return 0x82; case 'í': return 0xA1;
            case 'ó': return 0xA2; case 'ú': return 0xA3; case 'ñ': return 0xA4; case 'Ñ': return 0xA5;
            case '¿': return 0xA8; case '¡': return 0xAD; case 'ü': return 0x81; case 'Ü': return 0x9A;
            case 'Á': return 0xB5; case 'É': return 0x90; case 'Í': return 0xD6; case 'Ó': return 0xE0;
            case 'Ú': return 0xE9; case '°': return 0xF8;
            default: return 0;
        }
    }

    Ticket ln(String t) { bytes(t); b.write(10); return this; }
    Ticket ln() { b.write(10); return this; }
    Ticket centro() { return raw(0x1B, 0x61, 1); }
    Ticket izq() { return raw(0x1B, 0x61, 0); }
    Ticket neg(boolean on) { return raw(0x1B, 0x45, on ? 1 : 0); }
    Ticket grande() { return raw(0x1D, 0x21, 0x11); }
    Ticket alto() { return raw(0x1D, 0x21, 0x01); }
    Ticket normal() { return raw(0x1D, 0x21, 0x00); }

    Ticket linea(char c) { StringBuilder s = new StringBuilder(); for (int i = 0; i < ancho; i++) s.append(c); return ln(s.toString()); }

    Ticket dos(String a, String z) {
        int n = ancho - z.length();
        if (a.length() > n - 1) { ln(a); a = ""; }
        StringBuilder s = new StringBuilder(a);
        while (s.length() < n) s.append(' ');
        return ln(s.append(z).toString());
    }

    Ticket envuelto(String t, String sangria) { return envuelto(t, sangria, ancho); }

    /** Envuelve por palabras a un ancho dado (con letra grande caben menos letras por línea). */
    Ticket envuelto(String t, String sangria, int max) {
        String l = sangria;
        for (String w : t.split(" ")) {
            if ((l + w).length() > max && l.trim().length() > 0) { ln(l); l = sangria; }
            l += w + " ";
        }
        if (l.trim().length() > 0) ln(l.replaceAll("\\s+$", ""));
        return this;
    }

    private void sangrar(String txt, String pre) {
        StringBuilder sp = new StringBuilder(); for (int i = 0; i < pre.length() + 2; i++) sp.append(' ');
        envuelto(pre + txt, sp.toString());
    }

    /** Código QR en ESC/POS (GS ( k). El Sunmi lo imprime con su función propia de QR. */
    Ticket qr(String data, int tam) {
        byte[] d;
        try { d = data.getBytes("UTF-8"); } catch (Exception e) { d = data.getBytes(); }
        int n = d.length + 3;
        raw(0x1D, 0x28, 0x6B, 4, 0, 0x31, 0x41, 0x32, 0x00);           // modelo 2
        raw(0x1D, 0x28, 0x6B, 3, 0, 0x31, 0x43, tam);                  // tamaño del módulo
        raw(0x1D, 0x28, 0x6B, 3, 0, 0x31, 0x45, 0x31);                 // corrección M
        raw(0x1D, 0x28, 0x6B, n & 0xFF, (n >> 8) & 0xFF, 0x31, 0x50, 0x30);
        b.write(d, 0, d.length);
        raw(0x1D, 0x28, 0x6B, 3, 0, 0x31, 0x51, 0x30);                 // imprimir
        return this;
    }

    byte[] fin() { raw(0x1B, 0x64, 4); raw(0x1D, 0x56, 0x42, 0); return b.toByteArray(); }

    /** Arma una comanda desde el JSON de /bo/v1/cocina/pendiente. */
    static byte[] comanda(JSONObject k) {
        Ticket t = new Ticket();
        String ret = k.optString("retiro_url", "");
        boolean sinQr = Impresora.app() != null && !"bt".equals(ImpresoraBT.modo(Impresora.app())); // en el Sunmi no: lo apagaba (batería)
        if (!sinQr && ret.length() > 0 && !"null".equals(ret)) { // QR para el cadete, arriba; luego espacio y línea punteada
            t.centro().neg(true).ln("PARA EL CADETE").neg(false);
            t.qr(ret, 6).ln();
            t.ln("Escanee para retirar el pedido").ln();
            t.ln("- - - - - - - - - - - - - - - - ").ln();
        }
        JSONArray items = k.optJSONArray("items");
        if (items == null) items = new JSONArray();
        boolean cambio = false;
        for (int i = 0; i < items.length(); i++) if (items.optJSONObject(i).optInt("cambio") == 1) cambio = true;
        String titulo = k.optString("titulo"), sub = "";
        if (titulo.startsWith("LLEVAR: ")) { sub = titulo.substring(8); titulo = "PARA LLEVAR"; }
        String enc = k.optString("encabezado", "");
        t.centro().neg(true).grande().ln(cambio ? "** CAMBIO **" : k.optBoolean("adicional") ? "ADICIONAL" : enc.length() > 0 ? enc : "COMANDA");
        String prog = k.optString("programado", "");
        if (prog.length() > 0 && !"null".equals(prog)) t.normal().neg(true).ln(prog.toUpperCase()).grande(); // PARA LLEVAR - 8:30 PM
        t.ln(titulo.length() > 16 ? titulo.substring(0, 16) : titulo).normal();
        if (sub.length() > 0) t.ln(sub);
        t.neg(false).izq().linea('-');
        String cuenta = String.valueOf(k.optInt("cuenta"));
        while (cuenta.length() < 4) cuenta = "0" + cuenta;
        String ref = k.optString("ref", "");
        t.dos(ref.length() > 0 ? ref : "Cuenta #" + cuenta, k.optString("hora"));
        String pref = k.optString("ped_ref", "");
        if (pref.length() > 0 && !"null".equals(pref)) {
            // PedidosYa / Uber: la zona sola y el número de pedido en grande (se busca rápido en la app de la plataforma).
            t.ln("Zona: " + k.optString("zona_base", k.optString("zona")));
            t.centro().neg(true).grande().ln("PEDIDO #" + pref).normal().neg(false).izq();
        } else if (k.optString("zona").length() > 0) t.ln("Zona: " + k.optString("zona"));
        if (k.optBoolean("retira")) t.centro().neg(true).grande().ln("RETIRO").ln("PERSONAL").normal().neg(false).izq();
        if (k.optString("mesero").length() > 0) t.ln("Mesero: " + k.optString("mesero"));
        JSONArray datos = k.optJSONArray("datos"); // pedidos web: cliente, entrega, teléfono, pago…
        if (datos != null && datos.length() > 0) {
            t.linea('-');
            for (int i = 0; i < datos.length(); i++) { String d = datos.optString(i); if (d.length() > 0) t.envuelto(d, "  "); }
        }
        t.linea('=');
        double total = 0;
        boolean hayPrim = false, hayResto = false;
        for (int i = 0; i < items.length(); i++) { if (items.optJSONObject(i).optBoolean("primero")) hayPrim = true; else hayResto = true; }
        hayPrim = hayPrim && hayResto; // solo se separa si hay de los dos
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            double cant = it.optDouble("cant", 1);
            total += cant;
            if (hayPrim && i == 0 && it.optBoolean("primero")) t.centro().neg(true).grande().ln("SALE PRIMERO").normal().neg(false).izq();
            if (hayPrim && i > 0 && !it.optBoolean("primero") && items.optJSONObject(i - 1).optBoolean("primero")) t.centro().neg(true).grande().ln("DESPUES").normal().neg(false).izq();
            String c = cant == Math.floor(cant) ? String.valueOf((long) cant) : String.valueOf(cant);
            if (it.optInt("cambio") == 1) t.neg(true).ln(">> CAMBIO: YA ESTABA EN COCINA").neg(false);
            // Con letra alta el Sunmi agranda también el ancho: caben ~21 letras por línea (se corta por palabras, no a la mitad).
            t.neg(true).alto(); t.envuelto(c + " x " + it.optString("nombre"), "  ", ALTO()); t.normal().neg(false);
            // Adicionales, tamaños y extras: en negrita y grande para que no se pasen por alto.
            JSONArray ops = it.optJSONArray("opciones");
            if (ops != null) {
                t.neg(true).alto();
                for (int j = 0; j < ops.length(); j++) {
                    String o = ops.optString(j);
                    int p = o.indexOf(':');
                    String v = p > 0 ? o.substring(p + 1).trim() : o;
                    if (p > 0 && v.contains(",")) { for (String x : v.split("\\s*,\\s*")) t.envuelto("+ " + x, "   ", ALTO()); }
                    else t.envuelto("+ " + v, "   ", ALTO());
                }
                t.normal().neg(false);
            }
            String nota = it.optString("nota", "");
            if (nota.length() > 0 && !"null".equals(nota)) { t.neg(true).alto(); t.envuelto(">> " + nota.toUpperCase(), "   ", ALTO()); t.normal().neg(false); }
            t.linea(i == items.length() - 1 ? '=' : '-');
        }
        String ng = k.optString("nota_general", "");
        if (ng.length() > 0 && !"null".equals(ng)) { t.izq().neg(true); t.envuelto("NOTA: " + ng.toUpperCase(), "  "); t.neg(false); t.linea('='); }
        long n = Math.round(total);
        t.centro().neg(true).ln(n + (n == 1 ? " articulo" : " articulos")).neg(false);
        String pie = k.optString("pie", "");
        if (pie.length() > 0) { t.neg(true).grande().ln(pie).normal().neg(false); }
        return t.fin();
    }

    /** Prueba de la impresora externa: dos reglas para ver si el papel es de 58 o de 80 mm. */
    static byte[] reglas(String nombre) {
        Ticket t = new Ticket();
        t.raw(0x1B, 0x40);
        t.centro().neg(true).ln("PRUEBA DE IMPRESORA").neg(false).ln(nombre == null ? "" : nombre).ln();
        t.raw(0x1B, 0x61, 0);
        t.ln("Regla de 58 mm (32 letras):");
        t.ln("1234567890123456789012345678901|");
        t.ln();
        t.ln("Regla de 80 mm (48 letras):");
        t.ln("12345678901234567890123456789012345678901234567|");
        t.ln();
        t.ln("Si la de 80 salio en UNA sola");
        t.ln("linea, el papel es de 80 mm.");
        t.ln("Si se partio en dos, es de 58 mm.");
        return t.fin();
    }

    static byte[] prueba() {
        Ticket t = new Ticket();
        t.centro().neg(true).grande().ln("BUONOS COCINA").normal().neg(false);
        t.ln("Impresora lista");
        t.ln("Segundo plano activo");
        return t.fin();
    }
}
