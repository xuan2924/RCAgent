import base64
import os
import tempfile
import unittest
from pathlib import Path
from seed import seed
from files import WorkspaceFault


class SeedContractTest(unittest.TestCase):
    def test_rejects_untrusted_paths_and_unknown_fields_before_io(self):
        for record in ({"path": "materials/../escape", "base64": ""},
                       {"path": "artifacts/link", "base64": "", "command": "never"}):
            with self.assertRaises(WorkspaceFault):
                seed([record])

    def test_caps_file_count_before_io(self):
        with self.assertRaises(WorkspaceFault):
            seed([{}] * 65)

    @unittest.skipUnless(os.name == "posix", "Linux dirfd contract is not verified on Windows")
    def test_seeds_only_new_regular_files_within_owned_roots(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "materials").mkdir()
            (root / "artifacts").mkdir()
            roots = {"materials": str(root / "materials"), "artifacts": str(root / "artifacts")}
            seed([{"path": "materials/config.txt", "base64": base64.b64encode(b"data not code").decode()}], roots)
            self.assertEqual((root / "materials/config.txt").read_bytes(), b"data not code")
            with self.assertRaises(FileExistsError):
                seed([{"path": "materials/config.txt", "base64": ""}], roots)


if __name__ == "__main__":
    unittest.main()
