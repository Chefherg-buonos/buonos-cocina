package pa.com.buonosbistro.cocina;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.util.EnumMap;
import java.util.Map;

import com.sunmi.peripheral.printer.InnerResultCallback;
import com.sunmi.peripheral.printer.SunmiPrinterService;

/**
 * Traduce los tickets ESC/POS de Operaciones a las órdenes propias de la impresora Sunmi
 * (printText, setAlignment, setFontSize, printBitmap…). Algunos Sunmi V2 Pro rechazan
 * los bytes crudos (sendRAWData), pero aceptan siempre sus órdenes propias.
 */
class EscPosSunmi {

    /** La «B» de Buonos (con la llama) para el centro de los QR. El de la DGI va sin ella. */
    private static volatile Bitmap marca;

    static void cargarMarca(Context c) {
        if (marca != null || c == null) return;
        try { marca = BitmapFactory.decodeResource(c.getResources(), R.drawable.b_qr); } catch (Throwable ignored) { }
    }

    /** Enlaces de cadetes: solo MAYÚSCULAS, números y : / . - (modo alfanumérico del QR). */
    static boolean esRapido(String t) { return t != null && t.matches("(https://)?[0-9A-Z $%*+\\-./:]+"); }

    /** QR sin la B: corrección M, margen de 4 módulos y lo más grande que quepa en el papel (58 mm). */
    static Bitmap qrSimple(String texto) {
        try {
            Map<EncodeHintType, Object> h = new EnumMap<>(EncodeHintType.class);
            h.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            h.put(EncodeHintType.MARGIN, 4);
            h.put(EncodeHintType.QR_COMPACT, Boolean.TRUE); // «https://» en texto y el resto alfanumérico: QR más pequeño
            BitMatrix m0 = new QRCodeWriter().encode(texto, BarcodeFormat.QR_CODE, 0, 0, h); // 1 punto por módulo
            int n = m0.getWidth();
            int s = Math.max(3, Math.min(8, 300 / n)), lado = n * s; // máx. ~300 puntos: más negro de golpe hace que el Sunmi se apague (pico de corriente)
            Bitmap b = Bitmap.createBitmap(lado, lado, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            cv.drawColor(Color.WHITE);
            Paint negro = new Paint(); negro.setColor(Color.BLACK);
            for (int y = 0; y < n; y++)
                for (int x = 0; x < n; x++)
                    if (m0.get(x, y)) cv.drawRect(x * s, y * s, (x + 1) * s, (y + 1) * s, negro);
            return b;
        } catch (Throwable e) {
            return null;
        }
    }

    /** QR como imagen con la B en el centro (corrección H: se lee aunque la B tape el centro). null si no se pudo. */
    static Bitmap qrConMarca(String texto, int modulo) {
        try {
            Map<EncodeHintType, Object> h = new EnumMap<>(EncodeHintType.class);
            h.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.H);
            h.put(EncodeHintType.MARGIN, 1);
            h.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            BitMatrix m0 = new QRCodeWriter().encode(texto, BarcodeFormat.QR_CODE, 0, 0, h); // 1 punto por módulo
            int n = m0.getWidth();
            int s = Math.max(3, Math.min(modulo, 360 / n));                               // cabe en el papel de 58 mm
            int lado = n * s;
            Bitmap b = Bitmap.createBitmap(lado, lado, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            cv.drawColor(Color.WHITE);
            Paint negro = new Paint(); negro.setColor(Color.BLACK);
            for (int y = 0; y < n; y++)
                for (int x = 0; x < n; x++)
                    if (m0.get(x, y)) cv.drawRect(x * s, y * s, (x + 1) * s, (y + 1) * s, negro);
            int caja = Math.round((n - 2) * 0.25f) * s, x0 = (lado - caja) / 2;
            Paint blanco = new Paint(Paint.ANTI_ALIAS_FLAG); blanco.setColor(Color.WHITE);
            cv.drawRoundRect(new RectF(x0 - s, x0 - s, x0 + caja + s, x0 + caja + s), caja * 0.18f, caja * 0.18f, blanco);
            Bitmap mk = marca;
            if (mk != null) {
                float bh = caja * 0.94f, bw = bh * mk.getWidth() / mk.getHeight();
                cv.drawBitmap(mk, null, new RectF((lado - bw) / 2f, (lado - bh) / 2f, (lado + bw) / 2f, (lado + bh) / 2f), new Paint(Paint.FILTER_BITMAP_FLAG));
            } else {
                Paint t = new Paint(Paint.ANTI_ALIAS_FLAG); t.setColor(Color.BLACK); t.setFakeBoldText(true);
                t.setTextAlign(Paint.Align.CENTER); t.setTextSize(caja * 0.85f);
                cv.drawText("B", lado / 2f, lado / 2f + caja * 0.3f, t);
            }
            return b;
        } catch (Throwable e) {
            return null;
        }
    }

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
                        // QR de la DGI: formato oficial, sin B. Cadetes (enlace corto en MAYÚSCULAS): QR simple, grande y rápido de leer.
                        // Los demás (Comunidad…) con la B de Buonos.
                        Bitmap qb = qrDatos.toLowerCase().contains("dgi") ? null : esRapido(qrDatos) ? qrSimple(qrDatos) : qrConMarca(qrDatos, qrTam);
                        if (qb != null) s.printBitmap(qb, cb); else s.printQRCode(qrDatos, qrTam, 1, cb);
                        s.lineWrap(1, cb);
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
