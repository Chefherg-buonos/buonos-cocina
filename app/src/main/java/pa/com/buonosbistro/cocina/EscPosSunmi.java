package pa.com.buonosbistro.cocina;

import android.graphics.Bitmap;



import com.sunmi.peripheral.printer.InnerResultCallback;
import com.sunmi.peripheral.printer.SunmiPrinterService;

/**
 * Traduce los tickets ESC/POS de Operaciones a las órdenes propias de la impresora Sunmi
 * (printText, setAlignment, setFontSize, printBitmap…). Algunos Sunmi V2 Pro rechazan
 * los bytes crudos (sendRAWData), pero aceptan siempre sus órdenes propias.
 */
class EscPosSunmi {

    /** Enlaces de cadetes: solo MAYÚSCULAS, números y : / . - (QR liviano, se imprime con módulos más grandes). */
    static boolean esRapido(String t) { return t != null && t.matches("(https://)?[0-9A-Z $%*+\\-./:]+"); }

    // PC850 (bytes 0x80-0xFF) -> Unicode, solo lo que usamos en los tickets
    private static char desde850(int b) {
        switch (b) {
            case 0x9E: return '×'; case 0xA0: return 'á'; case 0x82: return 'é'; case 0xA1: return 'í';
            case 0xA2: return 'ó'; case 0xA3: return 'ú'; case 0xA4: return 'ñ'; case 0xA5: return 'Ñ';
            case 0xA8: return '¿'; case 0xAD: return '¡'; case 0x81: return 'ü'; case 0x9A: return 'Ü';
            case 0xB5: return 'Á'; case 0x90: return 'É'; case 0xD6: return 'Í'; case 0xE0: return 'Ó';
            case 0xE9: return 'Ú'; case 0xF8: return '°';
            default: return '?';
        }
    }

    static void imprimir(SunmiPrinterService s, byte[] d, InnerResultCallback cb) throws Exception {
        StringBuilder txt = new StringBuilder();
        boolean cp1252 = false;
        float tam = 24f;
        String qrDatos = null;
        int qrTam = 6;
        s.printerInit(cb);
        int i = 0, n = d.length;
        while (i < n) {
            int b = d[i] & 0xFF;
            if (b == 0x1B && i + 1 < n) {                       // ESC
                int c = d[i + 1] & 0xFF;
                if (c == 0x40) { vaciar(s, txt, tam, cb); s.printerInit(cb); i += 2; continue; }
                int arg = i + 2 < n ? d[i + 2] & 0xFF : 0;
                if (c == 0x74) { cp1252 = arg == 16; i += 3; continue; }
                if (c == 0x61) { vaciar(s, txt, tam, cb); s.setAlignment(arg > 2 ? 0 : arg, cb); i += 3; continue; }
                if (c == 0x45) { vaciar(s, txt, tam, cb); try { s.sendRAWData(new byte[]{0x1B, 0x45, (byte) arg}, null); } catch (Exception ignored) { } i += 3; continue; }
                if (c == 0x64) { vaciar(s, txt, tam, cb); s.lineWrap(Math.max(1, arg), cb); i += 3; continue; }
                if (c == 0x70) { i += 5; continue; }            // gaveta: no aplica
                i += 3; continue;
            }
            if (b == 0x1D && i + 1 < n) {                       // GS
                int c = d[i + 1] & 0xFF;
                int arg = i + 2 < n ? d[i + 2] & 0xFF : 0;
                if (c == 0x21) {
                    vaciar(s, txt, tam, cb);
                    int alto = (arg & 0x0F) + 1, ancho = ((arg >> 4) & 0x0F) + 1;
                    tam = ancho >= 2 ? 48f : (alto >= 2 ? 34f : 24f);
                    i += 3; continue;
                }
                if (c == 0x56) { i += (arg >= 65 ? 4 : 3); continue; } // corte: el V2 Pro no tiene cuchilla
                if (c == 0x28 && arg == 0x6B && i + 7 < n) {     // GS ( k: código QR
                    int len = (d[i + 3] & 0xFF) | ((d[i + 4] & 0xFF) << 8);
                    int fn = d[i + 6] & 0xFF, ini = i + 7, fin = i + 5 + len;
                    if (fn == 0x43 && ini < n) qrTam = Math.max(3, Math.min(10, d[ini] & 0xFF));
                    if (fn == 0x50 && fin <= n) qrDatos = new String(d, ini + 1, Math.max(0, fin - ini - 1), "UTF-8");
                    if (fn == 0x51 && qrDatos != null) {
                        vaciar(s, txt, tam, cb);
                        if (qrDatos.startsWith("HTTPS://")) qrDatos = "https://" + qrDatos.substring(8); // algunos lectores no reconocen «HTTPS://»
                        // Todos los QR los dibuja la propia impresora (printQRCode): rápido y sin gastar memoria del Sunmi.
                        // El QR del cadete (enlace corto /R/…) no se imprime en el Sunmi: con la batería gastada lo apagaba.
                        if (!esRapido(qrDatos) && !qrDatos.matches("(?i)https?://[^/]+/R/.*")) {
                            s.printQRCode(qrDatos, Math.min(qrTam, 4), 1, cb); // tamaño moderado: menos negro, menos consumo
                            s.lineWrap(1, cb);
                        }
                    }
                    i = Math.min(fin, n); continue;
                }
                if (c == 0x76 && arg == 0x30 && i + 7 < n) {     // imagen raster (logo, QR)
                    vaciar(s, txt, tam, cb);
                    int w = (d[i + 4] & 0xFF) | ((d[i + 5] & 0xFF) << 8);
                    int h = (d[i + 6] & 0xFF) | ((d[i + 7] & 0xFF) << 8);
                    int ini = i + 8, fin = ini + w * h;
                    if (w > 0 && h > 0 && fin <= n) {
                        Bitmap bmp = Bitmap.createBitmap(w * 8, h, Bitmap.Config.ARGB_8888);
                        int[] px = new int[w * 8 * h];
                        for (int y = 0; y < h; y++)
                            for (int x = 0; x < w * 8; x++)
                                px[y * w * 8 + x] = ((d[ini + y * w + x / 8] >> (7 - (x % 8))) & 1) == 1 ? 0xFF000000 : 0xFFFFFFFF;
                        bmp.setPixels(px, 0, w * 8, 0, 0, w * 8, h);
                        s.printBitmap(bmp, cb);
                        s.lineWrap(1, cb);
                    }
                    i = Math.min(fin, n); continue;
                }
                i += 3; continue;
            }
            if (b == 0x0A) { txt.append('\n'); vaciar(s, txt, tam, cb); i++; continue; }
            if (b < 0x20) { i++; continue; }
            txt.append(b < 0x80 ? (char) b : (cp1252 ? (char) b : desde850(b)));
            i++;
        }
        vaciar(s, txt, tam, cb);
    }

    private static void vaciar(SunmiPrinterService s, StringBuilder txt, float tam, InnerResultCallback cb) throws Exception {
        if (txt.length() == 0) return;
        s.printTextWithFont(txt.toString(), null, tam, cb);
        txt.setLength(0);
    }
}
