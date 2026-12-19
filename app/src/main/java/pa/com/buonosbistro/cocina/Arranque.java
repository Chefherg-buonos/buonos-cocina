package pa.com.buonosbistro.cocina;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Al encender el Sunmi, la cocina vuelve a quedar activa sola. */
public class Arranque extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (CocinaService.configurado(c)) CocinaService.iniciar(c);
    }
}
