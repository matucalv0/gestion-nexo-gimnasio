"""Publicar únicamente la salida validada del diagnóstico; stderr de psql se descarta."""

import argparse
import csv
import io
import ipaddress
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile


def publicar_csv(destino, texto):
    destino = Path(destino)
    temporal = None
    try:
        with tempfile.NamedTemporaryFile(
            mode="w", encoding="utf-8", newline="", dir=destino.parent,
            prefix=".nexo-n3-", suffix=".tmp", delete=False,
        ) as informe:
            temporal = Path(informe.name)
            informe.write(texto)
        # El enlace crea el destino solo si no existe, sin ventana de comprobación.
        # Ante sistemas sin soporte se propaga el error: nunca usar replace.
        os.link(temporal, destino)
    finally:
        if temporal is not None:
            temporal.unlink(missing_ok=True)


def ejecutar(servicio, destino, comando_psql=("psql",)):
    try:
        if not re.fullmatch(r"[A-Za-z0-9_-]{1,64}", servicio):
            raise ValueError
        entorno = os.environ.copy()
        entorno["NEXO_N3_ALIAS"] = servicio
        entorno["NEXO_N3_IP"] = str(ipaddress.ip_address(entorno["NEXO_N3_IP"]))
        puerto = int(entorno["NEXO_N3_PUERTO"])
        if not (0 < puerto <= 65535 and entorno["NEXO_N3_DB"] and entorno["NEXO_N3_ROL"]
                and entorno["NEXO_N3_ESQUEMA"] == "public"):
            raise ValueError
        entorno["NEXO_N3_PUERTO"] = str(puerto)
    except (KeyError, ValueError):
        print("N3.1: faltan parámetros autorizados o su formato es inválido.", file=sys.stderr)
        return 1

    entorno["PGCLIENTENCODING"] = "UTF8"
    entorno["PGCONNECT_TIMEOUT"] = "5"
    try:
        resultado = subprocess.run(
            [*comando_psql, "--file", str(Path(__file__).with_name("diagnostico.sql")),
             "-X", "-q", "--csv", "-t", "-w", "-v", "ON_ERROR_STOP=1", "-v", "VERBOSITY=terse",
             "--dbname", f"service={servicio}"],
            env=entorno, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
            timeout=180, check=False,
        )
    except (OSError, subprocess.TimeoutExpired):
        print("N3.1: no se pudo ejecutar psql o se agotó el tiempo; no se publicó un CSV.", file=sys.stderr)
        return 1
    if resultado.returncode != 0:
        causa = "falló la conexión" if resultado.returncode == 2 else "falló psql o una consulta SQL"
        print(f"N3.1: {causa}; no se publicó un CSV.", file=sys.stderr)
        return 1

    try:
        texto = resultado.stdout.decode("utf-8")
        filas = list(csv.reader(io.StringIO(texto), strict=True))
        if (len(filas) < 2 or any(len(fila) != 4 for fila in filas)
                or filas[0][:2] != ["destino", servicio] or filas[0][3] != "public"
                or filas[-1][:2] != ["control", "fin_rollback"] or filas[-1][3] != ""):
            raise ValueError
        verificacion, fin = filas[0][2], filas[-1][2]
        if verificacion == "no_verificado" and fin == "omitido" and len(filas) == 2:
            print(f"N3.1: destino {servicio}, esquema public: no verificado.", file=sys.stderr)
            return 4
        if verificacion != "verificado" or fin not in ("completo", "omitido"):
            raise ValueError
        publicar_csv(destino, texto)
    except (ValueError, csv.Error, OSError):
        print("N3.1: resultado incompleto o archivo de salida no disponible; no se acepta el diagnóstico.", file=sys.stderr)
        return 1
    if fin == "omitido":
        print("N3.1: diagnóstico de datos omitido; el CSV solo contiene el resultado técnico.", file=sys.stderr)
        return 4
    return 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--servicio", required=True)
    parser.add_argument("--salida", required=True, type=Path)
    args = parser.parse_args()
    sys.exit(ejecutar(args.servicio, args.salida))
