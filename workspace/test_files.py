import os
import pathlib
import tempfile
import unittest

import files

POSIX = hasattr(os, "O_NOFOLLOW") and os.open in os.supports_dir_fd


class PathContractTest(unittest.TestCase):
    def test_supported_roots_and_relative_ascii_paths(self):
        self.assertEqual(files.path_parts("materials/logs/app.log"), ["materials", "logs", "app.log"])
        self.assertEqual(files.path_parts("artifacts", writable=True, directory=True), ["artifacts"])

    def test_traversal_absolute_paths_other_tasks_and_injection_are_rejected(self):
        for value in ("/etc/passwd", "artifacts/../materials/key", "artifacts//x", "artifacts/./x",
                      "materials\\log", "other-task/x", "C:/Windows/x", "artifacts/x\0", "artifacts/x\n",
                      "artifacts/%2e%2e/x", "artifacts/" + "x" * 129, "artifacts"):
            with self.subTest(value=value), self.assertRaises(files.WorkspaceFault):
                files.path_parts(value)

    def test_materials_cannot_be_written(self):
        with self.assertRaises(files.WorkspaceFault):
            files.path_parts("materials/config", writable=True)

    def test_unknown_operation_or_extra_fields_cannot_reconfigure_the_helper(self):
        for request in ({"operation": "HOST_SHELL"}, {"operation": "LIST", "path": "artifacts", "root": "/"}, []):
            with self.assertRaises(files.WorkspaceFault):
                files.dispatch(request)

    def test_unsupported_hosts_fail_closed(self):
        if POSIX:
            self.skipTest("Supported host; the POSIX filesystem tests exercise this branch")
        with self.assertRaisesRegex(files.WorkspaceFault, "WORKSPACE_PLATFORM_UNSUPPORTED"):
            files.directory_fd(["artifacts"], {"artifacts": "."})


@unittest.skipUnless(POSIX, "Linux/POSIX dirfd integration not available on this host; not a simulated pass")
class FileBoundaryTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.root = pathlib.Path(self.temporary.name)
        self.roots = {name: str(self.root / name) for name in ("materials", "artifacts")}
        for path in self.roots.values():
            pathlib.Path(path).mkdir()

    def tearDown(self):
        self.temporary.cleanup()

    def test_read_write_and_size_bound(self):
        files.write_file("artifacts/nested/result.txt", "x" * 5000, self.roots)
        result = files.read_file("artifacts/nested/result.txt", self.roots)
        self.assertTrue(result["truncated"])
        self.assertEqual(result["size"], 5000)
        self.assertEqual(files.list_files("artifacts", self.roots)["files"][0]["path"], "artifacts/nested/result.txt")

    def test_symlink_leaf_and_directory_never_escape(self):
        outside = self.root / "outside.txt"
        outside.write_text("unchanged")
        (self.root / "artifacts" / "link").symlink_to(outside)
        (self.root / "artifacts" / "directory").symlink_to(self.root, target_is_directory=True)
        for path in ("artifacts/link", "artifacts/directory/outside.txt"):
            with self.subTest(path=path):
                with self.assertRaises(OSError):
                    files.read_file(path, self.roots)
                with self.assertRaises(OSError):
                    files.write_file(path, "replace", self.roots)
        self.assertEqual(outside.read_text(), "unchanged")
        self.assertTrue(files.list_files("artifacts", self.roots)["truncatedOrDenied"])

    def test_special_file_is_not_opened_as_content(self):
        target = self.root / "artifacts" / "pipe"
        os.mkfifo(target)
        with self.assertRaises(files.WorkspaceFault):
            files.read_file("artifacts/pipe", self.roots)


if __name__ == "__main__":
    unittest.main()
