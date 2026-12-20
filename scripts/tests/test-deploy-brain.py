"""Exercise the actual service-account delivery body without root or Minecraft."""
import hashlib
from pathlib import Path
import shlex
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "deploy-brain.sh"

class DeliveryTest(unittest.TestCase):
    def test_first_delivery_and_pending_request(self):
        text = SCRIPT.read_text()
        start = text.index("runuser -u \"$user\" -- bash -c ")
        end = text.index(" || {", text.index("' _ \"$work/plugins/Vitia/brains\"", start))
        args = shlex.split(text[start:end])
        body = args[6]
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            parent = root / "Vitia"
            parent.mkdir()
            target = parent / "brains"
            source = root / "source.jar"
            source.write_bytes(b"test artifact")
            digest = hashlib.sha256(source.read_bytes()).hexdigest()
            name = "vitia-brain-1.0.0.jar"
            command = ["bash", "-c", body, "_", str(target), str(source), name, "1.0.0", digest]
            self.assertFalse(target.exists())
            subprocess.run(command, check=True)
            self.assertEqual(source.read_bytes(), (target / name).read_bytes())
            self.assertEqual("1.0.0\n", (target / "request.txt").read_text())
            self.assertEqual(75, subprocess.run(command).returncode)
            (target / "request.txt").unlink()
            subprocess.run(command, check=True)
            self.assertEqual("1.0.0\n", (target / "request.txt").read_text())

    def test_release_selection_respects_installed_core(self):
        import json
        text = SCRIPT.read_text()
        start = text.index("import json,re,sys")
        end = text.index("\nPY\n", start)
        selector = text[start:end]
        releases = [
            {"tag_name": "brain-v" + version, "assets": [
                {"name": "vitia-brain-" + version + ".jar"},
                {"name": "vitia-brain-" + version + ".jar.sha256"},
            ]} for version in ("1.0.0", "1.1.0", "1.2.2", "1.3.0")
        ]
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "releases.json"
            path.write_text(json.dumps(releases))
            def choose(core, delivered="0.0.0"):
                return subprocess.check_output(
                    ["python3", "-c", selector, str(path), delivered, core], text=True
                ).strip()
            self.assertEqual("1.0.0", choose("1.2.198"))
            self.assertEqual("1.2.2", choose("1.2.206"))
            self.assertEqual("", choose("1.2.206", "1.2.2"))
            self.assertEqual("1.3.0", choose("1.2.207", "1.2.2"))

    def test_symlink_parent_is_rejected(self):
        text = SCRIPT.read_text()
        start = text.index("runuser -u \"$user\" -- bash -c ")
        end = text.index(" || {", text.index("' _ \"$work/plugins/Vitia/brains\"", start))
        body = shlex.split(text[start:end])[6]
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            real = root / "real"
            real.mkdir()
            parent = root / "Vitia"
            parent.symlink_to(real, target_is_directory=True)
            result = subprocess.run(["bash", "-c", body, "_", str(parent / "brains"), "unused", "unused", "1.0.0", "unused"], capture_output=True)
            self.assertNotEqual(0, result.returncode)
            self.assertFalse((real / "brains").exists())

if __name__ == "__main__":
    unittest.main()
