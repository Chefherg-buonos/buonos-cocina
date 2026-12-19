package pa.com.buonosbistro.cocina;

/** Estado del equipo para mostrarlo en ⚙️ de Cocina (ayuda a saber por qué no imprime). */
class Diag {
    static volatile String impresora = "sin conectar";
    static volatile String ultimoError = "";
    static volatile long ultimaImpresion = 0;
    static volatile long ultimaConsulta = 0;
    static volatile int ultimoCodigo = 0;

    static String hace(long t) {
        if (t == 0) return "nunca";
        long s = (System.currentTimeMillis() - t) / 1000;
        return s < 60 ? "hace " + s + " s" : "hace " + (s / 60) + " min";
    }
}
