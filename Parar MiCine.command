#!/bin/bash
# Apaga el MiCine que arrancó «MiCine.command» (el de esta carpeta).
cd "$(dirname "$0")" || exit 1
if pkill -f "$PWD/servidor.py"; then
  echo "MiCine apagado."
else
  echo "MiCine no estaba en marcha."
fi
