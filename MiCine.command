#!/bin/bash
# MiCine para Mac: doble clic.
# Arranca MiCine en segundo plano (si no lo estaba ya) y abre «Ver películas» en su propia ventana.
# Puedes cerrar esta ventana del Terminal y la de las películas: MiCine sigue funcionando para la tele,
# el móvil y desde fuera de casa. Para apagarlo, doble clic en «Parar MiCine.command».
cd "$(dirname "$0")" || exit 1
PY="$(command -v python3)"
if [ -z "$PY" ]; then
  osascript -e 'display alert "MiCine necesita Python 3" message "Instálalo desde python.org (botón Download) y vuelve a abrir MiCine."' >/dev/null 2>&1
  exit 1
fi
mkdir -p datos
# Si ya está en marcha, el propio servidor.py solo abre la ventana y termina.
nohup "$PY" "$PWD/servidor.py" --reproductor >> datos/servidor-mac.log 2>&1 &
disown
echo "MiCine está en marcha. Ya puedes cerrar esta ventana."
