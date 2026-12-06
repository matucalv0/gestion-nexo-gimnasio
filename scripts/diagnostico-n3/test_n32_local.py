import importlib.util
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch


spec = importlib.util.spec_from_file_location("n32_local", Path(__file__).with_name("n32-local.py"))
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class EjecutorLocalTest(unittest.TestCase):
    def test_salida_existente_no_se_modifica_ni_se_contacta_docker(self):
        with tempfile.TemporaryDirectory() as directory:
            csv = Path(directory) / "nexo-n3.1.csv"
            csv.write_text("informe previo", encoding="utf-8")
            with patch.object(module.sys, "argv", ["n32-local.py", "nexo-restauracion",
                                                  "nexo_restaurado", directory]), \
                 patch.object(module, "docker") as docker:
                with self.assertRaisesRegex(ValueError, "CSV ya existente"):
                    module.main()
                docker.assert_not_called()
            self.assertEqual("informe previo", csv.read_text(encoding="utf-8"))

    def test_destino_ajeno_se_rechaza_antes_de_docker(self):
        with patch.object(module.sys, "argv", ["n32-local.py", "otro", "otra", "."]), \
             patch.object(module, "docker") as docker:
            with self.assertRaisesRegex(ValueError, "Destino no autorizado"):
                module.main()
            docker.assert_not_called()

    def test_verificador_scram_no_incluye_clave(self):
        verifier = module.scram_secret("clave-sintetica")
        self.assertTrue(verifier.startswith("SCRAM-SHA-256$4096:"))
        self.assertNotIn("clave-sintetica", verifier)
        self.assertNotEqual(verifier, module.scram_secret("clave-sintetica"))


if __name__ == "__main__":
    unittest.main()
