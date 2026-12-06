"""Pruebas locales de publicación CSV; no ejecutan psql ni abren conexiones."""

import contextlib
import importlib.util
import io
import os
from pathlib import Path
import tempfile
import unittest
from unittest import mock


spec = importlib.util.spec_from_file_location("diagnostico_n3", Path(__file__).with_name("ejecutar.py"))
diagnostico = importlib.util.module_from_spec(spec)
spec.loader.exec_module(diagnostico)

CSV = "destino,prueba,verificado,public\ncontrol,fin_rollback,completo,\n"
ENTORNO = {
    "NEXO_N3_IP": "127.0.0.1",
    "NEXO_N3_PUERTO": "5432",
    "NEXO_N3_DB": "sintetica",
    "NEXO_N3_ROL": "lector",
    "NEXO_N3_ESQUEMA": "public",
}


class PublicacionCSVTest(unittest.TestCase):
    def setUp(self):
        self.directorio = tempfile.TemporaryDirectory()
        self.addCleanup(self.directorio.cleanup)
        self.carpeta = Path(self.directorio.name)
        self.destino = self.carpeta / "informe.csv"
        self.entorno = mock.patch.dict(os.environ, ENTORNO)
        self.entorno.start()
        self.addCleanup(self.entorno.stop)
        self.psql = mock.patch.object(diagnostico.subprocess, "run",
                                      return_value=mock.Mock(returncode=0, stdout=CSV.encode()))
        self.psql.start()
        self.addCleanup(self.psql.stop)

    def ejecutar(self):
        errores = io.StringIO()
        with contextlib.redirect_stderr(errores):
            resultado = diagnostico.ejecutar("prueba", self.destino)
        self.assertNotIn(str(self.carpeta), errores.getvalue())
        self.assertNotIn("secreto", errores.getvalue())
        return resultado

    def verificar_archivos(self, esperado):
        self.assertEqual(sorted(p.name for p in self.carpeta.iterdir()), esperado)

    def test_publicacion_exitosa(self):
        self.assertEqual(self.ejecutar(), 0)
        self.assertEqual(self.destino.read_bytes(), CSV.encode())
        self.verificar_archivos(["informe.csv"])

    def test_escritura_parcial_fallida(self):
        self.fallar_temporal("escritura")

    def test_cierre_fallido(self):
        self.fallar_temporal("cierre")

    def fallar_temporal(self, fase):
        crear_real = tempfile.NamedTemporaryFile

        class FalloArchivo:
            def __init__(self, archivo):
                self.archivo = archivo
                self.name = archivo.name

            def __enter__(self):
                return self

            def write(self, texto):
                if fase == "escritura":
                    self.archivo.write(texto[:10])
                    raise OSError("secreto: escritura parcial")
                return self.archivo.write(texto)

            def __exit__(self, tipo, valor, traza):
                self.archivo.close()
                if fase == "cierre":
                    raise OSError("secreto: error de cierre")

        with mock.patch.object(diagnostico.tempfile, "NamedTemporaryFile",
                               side_effect=lambda **opciones: FalloArchivo(crear_real(**opciones))):
            self.assertEqual(self.ejecutar(), 1)
        self.assertFalse(self.destino.exists())
        self.verificar_archivos([])

    def test_destino_existente_no_se_modifica(self):
        self.destino.write_bytes(b"existente")
        self.assertEqual(self.ejecutar(), 1)
        self.assertEqual(self.destino.read_bytes(), b"existente")
        self.verificar_archivos(["informe.csv"])

    def test_destino_creado_concurrentemente_no_se_modifica(self):
        enlace_real = os.link

        def crear_competidor(origen, destino):
            Path(destino).write_bytes(b"competidor")
            return enlace_real(origen, destino)

        with mock.patch.object(diagnostico.os, "link", side_effect=crear_competidor):
            self.assertEqual(self.ejecutar(), 1)
        self.assertEqual(self.destino.read_bytes(), b"competidor")
        self.verificar_archivos(["informe.csv"])

    def test_sistema_sin_enlaces_aborta_sin_publicar(self):
        with mock.patch.object(diagnostico.os, "link", side_effect=OSError("secreto: no soportado")):
            self.assertEqual(self.ejecutar(), 1)
        self.assertFalse(self.destino.exists())
        self.verificar_archivos([])


if __name__ == "__main__":
    unittest.main()
