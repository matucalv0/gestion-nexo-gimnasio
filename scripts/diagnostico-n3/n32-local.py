"""Ejecución local aislada de N3.1; no usar para conexiones productivas."""

import base64
import hashlib
import hmac
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import uuid

from ejecutar import ejecutar

DOCKER = ["docker", "--host", "npipe:////./pipe/docker_engine"]
PG14_IMAGE = "sha256:834a046089d76edd1d2e81c4741f3ad5d1853646ededc86c2708936aad31c1ed"
PG16_IMAGE = "sha256:f9a7b9ebf6f56201f949db745e47bc423c0f0f8294bafe991cc10bf74b029657"


def docker(*args, data=None):
    result = subprocess.run([*DOCKER, *args], input=data, stdout=subprocess.PIPE,
                            stderr=subprocess.DEVNULL, check=False)
    if result.returncode:
        raise RuntimeError("Falló una operación local de Docker o PostgreSQL")
    return result.stdout.decode("utf-8").strip()


def scram_secret(password):
    salt = secrets.token_bytes(16)
    salted = hashlib.pbkdf2_hmac("sha256", password.encode(), salt, 4096)
    client_key = hmac.digest(salted, b"Client Key", "sha256")
    stored_key = hashlib.sha256(client_key).digest()
    server_key = hmac.digest(salted, b"Server Key", "sha256")
    b64 = lambda value: base64.b64encode(value).decode("ascii")
    return f"SCRAM-SHA-256$4096:{b64(salt)}${b64(stored_key)}:{b64(server_key)}"


def main():
    if len(sys.argv) != 4:
        raise ValueError("Uso: n32-local.py contenedor base directorio-protegido")
    container, database, output_dir = sys.argv[1:]
    if (container, database) not in {
        ("nexo-restauracion", "nexo_restaurado"),
        ("nexo-n32-sintetico", "nexo_sintetico"),
    }:
        raise ValueError("Destino no autorizado")
    out = Path(output_dir).resolve() / "nexo-n3.1.csv"
    if not out.parent.is_dir() or out.exists():
        raise ValueError("Directorio inexistente o CSV ya existente")
    info = json.loads(docker("inspect", container))[0]
    server_id = info["Id"]
    hc = info["HostConfig"]
    if (not info["State"]["Running"] or hc["NetworkMode"] != "none"
            or hc.get("PortBindings") or hc.get("PublishAllPorts")
            or info["NetworkSettings"].get("Ports")):
        raise ValueError("No se verificó el aislamiento del servidor")
    image_id = docker("image", "inspect", "postgres:14.24", "--format", "{{.Id}}")
    client_image = docker("image", "inspect", "postgres:16.15", "--format", "{{.Id}}")
    if info["Image"] != image_id or image_id != PG14_IMAGE or client_image != PG16_IMAGE:
        raise ValueError("La imagen del servidor no coincide con postgres:14.24")

    def admin(sql):
        return docker("exec", "-i", "-u", "postgres", server_id,
                      "psql", "-X", "-qAt", "-w", "-v", "ON_ERROR_STOP=1",
                      "-U", "postgres", "-d", database, data=sql.encode("utf-8"))

    identity = admin("""SELECT current_database(), current_user,
        current_setting('server_version_num'), current_setting('port'),
        current_setting('ssl'), EXISTS (
          SELECT 1 FROM pg_roles r WHERE rolname='nexo_diagnostico_ro'
          AND rolcanlogin AND NOT (rolsuper OR rolcreatedb OR rolcreaterole
              OR rolreplication OR rolbypassrls OR rolinherit)
          AND NOT EXISTS (SELECT 1 FROM pg_auth_members m WHERE m.member = r.oid)
        ) AND NOT has_schema_privilege('nexo_diagnostico_ro', 'public', 'CREATE');""")
    if identity != f"{database}|postgres|140024|5432|off|t":
        raise ValueError("Identidad, versión, TLS, puerto o rol no coinciden")

    name = "nexo-n32-cliente-" + uuid.uuid4().hex
    password = secrets.token_hex(32)
    created = False
    try:
        docker("run", "-d", "--rm", "--pull=never", "--name", name,
               "--network", "container:" + server_id, "--tmpfs", "/tmp:rw,noexec,nosuid,size=16m",
               "--entrypoint", "sleep", client_image, "300")
        created = True
        docker("cp", str(Path(__file__).resolve().parent), name + ":/n3")
        if docker("exec", name, "psql", "--version") != "psql (PostgreSQL) 16.15 (Debian 16.15-1.pgdg13+2)":
            raise ValueError("Cliente psql no coincide")
        # Fallar antes de alterar permisos si TCP no está disponible.
        docker("exec", name, "pg_isready", "-h", "127.0.0.1", "-p", "5432", "-t", "5")
        # Solo rota la clave del rol ya existente; no cambia concesiones ni otros roles.
        # PostgreSQL recibe el verificador SCRAM, nunca la contraseña en SQL.
        admin(f"ALTER ROLE nexo_diagnostico_ro PASSWORD '{scram_secret(password)}';")
        service = ("[nexo_diagnostico_ro]\nhost=127.0.0.1\nport=5432\n"
                   f"dbname={database}\nuser=nexo_diagnostico_ro\nconnect_timeout=5\n"
                   "sslmode=disable\n")
        pgpass = f"127.0.0.1:5432:{database}:nexo_diagnostico_ro:{password}\n"
        docker("exec", "-i", name, "sh", "-c",
               "umask 077; cat > /tmp/n3-service; cat > /dev/null", data=service.encode())
        docker("exec", "-i", name, "sh", "-c",
               "umask 077; cat > /tmp/n3-pass", data=pgpass.encode())
        wrong = f"127.0.0.1:5432:{database}:nexo_diagnostico_ro:incorrecto\n"
        docker("exec", "-i", name, "sh", "-c",
               "umask 077; cat > /tmp/n3-wrong", data=wrong.encode())
        probe = subprocess.run([*DOCKER, "exec", "-i", "-e", "PGSERVICEFILE=/tmp/n3-service",
                                "-e", "PGPASSFILE=/tmp/n3-wrong", name, "psql",
                                "-X", "-w", "-qAt", "-d", "service=nexo_diagnostico_ro",
                                "-c", "SELECT 1"], stdout=subprocess.DEVNULL,
                               stderr=subprocess.DEVNULL, check=False)
        if probe.returncode == 0:
            raise ValueError("El servidor aceptó una contraseña incorrecta")
        os.environ.update(NEXO_N3_DB=database, NEXO_N3_ROL="nexo_diagnostico_ro",
                          NEXO_N3_IP="127.0.0.1", NEXO_N3_PUERTO="5432",
                          NEXO_N3_ESQUEMA="public")
        cmd = [*DOCKER, "exec", "-i", "-e", "PGSERVICEFILE=/tmp/n3-service",
               "-e", "PGPASSFILE=/tmp/n3-pass"]
        for key in ("NEXO_N3_DB", "NEXO_N3_ROL", "NEXO_N3_IP", "NEXO_N3_PUERTO",
                    "NEXO_N3_ESQUEMA", "NEXO_N3_ALIAS"):
            cmd.extend(["-e", key])
        cmd.extend([name, "sh", "-c",
                    'shift 2; exec psql --file /n3/diagnostico.sql "$@"', "sh"])
        code = ejecutar("nexo_diagnostico_ro", out, cmd)
        print(f"N3.1: código {code}.")
        return code
    finally:
        if created:
            try:
                docker("stop", name)
            except RuntimeError:
                print("N3.1: no se pudo detener el cliente temporal.", file=sys.stderr)


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, RuntimeError, KeyError, json.JSONDecodeError) as error:
        print(f"N3.1: {error}.", file=sys.stderr)
        sys.exit(1)
