# Buonos Cocina

App Android para el **Sunmi V2 Pro** de la cocina de Buonos Bistró.

- Abre la pantalla **👨‍🍳 Cocina** de Buonos Operaciones (`operaciones.buonosbistro.com.pa`).
- Imprime las comandas **solo**, en la impresora interna del Sunmi (sin RawBT, sin tocar).
- Pantalla siempre encendida y sonido de alerta sin tocar la pantalla.
- **Segundo plano:** un servicio permanente («Buonos Cocina activa») revisa cada 4 s, suena e imprime
  aunque la pantalla esté apagada o haya otra app abierta. Arranca solo al encender el equipo.
  La clave del equipo la toma sola al entrar con el usuario de cocina (se cambia en Operaciones → Ajustes).

## Descargar
Cada cambio en `main` construye el instalador. Descárgalo desde **Releases → buonos-cocina.apk**
abriendo en el Sunmi: `https://github.com/Chefherg-buonos/buonos-cocina/releases/latest/download/buonos-cocina.apk`

## Instalar en el Sunmi
1. Abre el enlace de arriba en el Sunmi y descarga el `.apk`.
2. Si Android lo pide, permite «instalar apps de origen desconocido» para el navegador.
3. Abre **Buonos Cocina** e ingresa con el usuario de cocina.
