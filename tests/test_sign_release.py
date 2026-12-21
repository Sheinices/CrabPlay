import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

from scripts import sign_release, update_manifest


class SignReleaseTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        root = Path(temporary.name)
        self.source = root / "unsigned"
        self.source.mkdir()
        self.output = root / "published" / "release"
        # These paths deliberately do not exist. Tests never access a real signing key.
        self.keystore = root / "fixture.p12"
        self.password = root / "fixture.pass"
        self.sign_calls = []
        self.checked = []
        self.certificate = sign_release.CERTIFICATE_SHA256
        self.already_signed = False
        for method, handler in [("run", self.run_tool), ("check_output", self.tool_output)]:
            mock = patch.object(subprocess, method, side_effect=handler)
            mock.start()
            self.addCleanup(mock.stop)

    def run_tool(self, command, **kwargs):
        tool = command[0].name
        if tool == "zipalign":
            self.assertTrue(kwargs["check"])
            if command[1] == "-c":
                self.assertEqual(command[2:-1], ["-P", "16", "4"])
                self.checked.append(command[-1].name)
            else:
                self.assertEqual(command[1:-2], ["-P", "16", "4"])
                shutil.copyfile(command[-2], command[-1])
        elif tool == "apksigner" and command[1] == "verify":
            return subprocess.CompletedProcess(command, 0 if self.already_signed else 1)
        elif tool == "apksigner" and command[1] == "sign":
            self.assertTrue(kwargs["check"])
            self.assertEqual(kwargs["stdin"], subprocess.DEVNULL)
            self.sign_calls.append(command)
            destination = command[command.index("--out") + 1]
            shutil.copyfile(command[-1], destination)
            with ZipFile(destination, "a") as archive:
                archive.writestr("fixture/signature", self.certificate)
        else:
            self.fail(f"Unexpected command: {command}")

    def tool_output(self, command, text):
        with ZipFile(command[-1]) as archive:
            if command[0].name == "aapt2":
                return archive.read("fixture/badging").decode("utf-8")
            if command[0].name == "apksigner":
                self.assertEqual(command[1:-1], ["verify", "--print-certs"])
                digest = archive.read("fixture/signature").decode("ascii")
                return f"Signer #1 certificate SHA-256 digest: {digest}"
        self.fail(f"Unexpected command: {command}")

    def apk(self, filename, package="org.crabplay", name="1.1.4", code=6, abi=None):
        apk = self.source / filename
        apk.parent.mkdir(parents=True, exist_ok=True)
        badging = f"package: name='{package}' versionCode='{code}' versionName='{name}'"
        with ZipFile(apk, "w") as archive:
            if package in update_manifest.MODULES:
                badging += "\nmeta-data: name='org.crabplay.MODULE_API' value='1'"
                library = update_manifest.MODULES[package][1]
                archive.writestr(f"lib/{abi}/{library}", b"module")
            archive.writestr("fixture/badging", badging)
        return apk

    def modules(self):
        for abi in update_manifest.ABIS:
            self.apk(f"server/{abi}.apk", "org.crabplay.serverkit", "0.2.1", 1, abi)
            self.apk(f"probe/{abi}.apk", "org.crabplay.ffprobe", "9.1", 1, abi)

    def sign(self, component="client", version="1.1.4"):
        sign_release.sign_release(component, self.source, self.output, version, self.keystore, self.password)

    def assert_rejected(self, reason, component="client", version="1.1.4"):
        with self.assertRaisesRegex(ValueError, reason):
            self.sign(component, version)
        self.assertEqual(self.sign_calls, [])
        self.assertFalse(self.output.exists())

    def test_client_cli_signs_aligned_universal_and_hashes_signed_version(self):
        apk = self.apk("app-release-unsigned.apk")
        with ZipFile(apk, "a") as archive:
            for abi in update_manifest.ABIS:
                archive.writestr(f"lib/{abi}/libandroidx.graphics.path.so", b"helper")
        args = [
            "sign_release.py",
            "--component", "client",
            "--input", str(self.source),
            "--output", str(self.output),
            "--version", "1.1.4",
            "--keystore", str(self.keystore),
            "--password-file", str(self.password),
        ]
        with patch("sys.argv", args):
            sign_release.main()
        self.assertEqual(len(self.sign_calls), 1)
        call = self.sign_calls[0]
        for flag, value in [
            ("--ks", self.keystore),
            ("--ks-type", "PKCS12"),
            ("--ks-key-alias", "crabplay"),
            ("--ks-pass", f"file:{self.password}"),
            ("--v4-signing-enabled", "false"),
        ]:
            self.assertEqual(call[call.index(flag) + 1], value)
        name = "CrabPlay-1.1.4-universal.apk"
        self.assertEqual(self.checked, [name])
        self.assertEqual({file.name for file in self.output.iterdir()}, {name, "updates.json"})
        manifest = json.loads((self.output / "updates.json").read_text())
        self.assertEqual(manifest["packageId"], "org.crabplay")
        self.assertNotIn("serverVersion", manifest)
        digest = hashlib.sha256((self.output / name).read_bytes()).hexdigest()
        self.assertEqual(manifest["apks"]["universal"], {"url": name, "sha256": digest})
        self.assertNotEqual(digest, hashlib.sha256(apk.read_bytes()).hexdigest())

    def test_modules_have_independent_versions_and_no_client(self):
        self.modules()
        self.sign("modules", "0.2.1")
        manifest = json.loads((self.output / "updates.json").read_text())
        self.assertEqual(set(manifest), {"server", "ffprobe"})
        self.assertEqual(len(self.sign_calls), 8)
        expected = set()
        for kind, prefix in [("server", "CrabServer-0.2.1"), ("ffprobe", "ffprobe-9.1")]:
            self.assertEqual(set(manifest[kind]["apks"]), update_manifest.ABIS)
            for abi in update_manifest.ABIS:
                name = f"{prefix}-{abi}.apk"
                expected.add(name)
                self.assertEqual(manifest[kind]["apks"][abi]["url"], name)
        self.assertEqual(set(self.checked), expected)
        self.assertEqual({file.name for file in self.output.iterdir()}, expected | {"updates.json"})

    def test_rejects_empty_extra_and_foreign_input_before_signing(self):
        self.assert_rejected("Missing APKs")
        self.apk("client.apk")
        self.apk("extra.apk")
        self.assert_rejected("duplicate")
        self.apk("extra.apk", "org.foreign")
        self.assert_rejected("Unknown package")
        self.apk("extra.apk", "org.crabplay.serverkit", "0.2.1", 1, "x86_64")
        self.assert_rejected("Unexpected")

    def test_rejects_client_with_bundled_server_or_limited_abi(self):
        apk = self.apk("client.apk")
        with ZipFile(apk, "a") as archive:
            archive.writestr("assets/crabserver-version.txt", "0.2.1")
            for abi in update_manifest.ABIS:
                archive.writestr(f"lib/{abi}/libcrabserver_kit.so", b"bundled")
        self.assert_rejected("standalone universal")
        with ZipFile(self.apk("client.apk"), "a") as archive:
            archive.writestr("lib/arm64-v8a/libhelper.so", b"arm only")
        self.assert_rejected("all release ABIs")

    def test_rejects_modules_with_missing_or_duplicate_abis(self):
        self.modules()
        (self.source / "server/x86_64.apk").unlink()
        self.assert_rejected("Missing APKs", "modules", "0.2.1")
        self.apk("extra.apk", "org.crabplay.serverkit", "0.2.1", 1, "arm64-v8a")
        self.assert_rejected("duplicate", "modules", "0.2.1")

    def test_rejects_wrong_tag_and_disagreement_between_module_builds(self):
        self.modules()
        self.assert_rejected("Expected version", "modules", "0.2.2")
        self.apk("server/x86_64.apk", "org.crabplay.serverkit", "0.2.1", 2, "x86_64")
        self.assert_rejected("Inconsistent version", "modules", "0.2.1")
        self.modules()
        self.apk("probe/x86_64.apk", "org.crabplay.ffprobe", "9.2", 1, "x86_64")
        self.assert_rejected("Inconsistent version", "modules", "0.2.1")

    def test_client_must_match_numeric_tag(self):
        self.apk("client.apk")
        self.assert_rejected("Expected version", version="1.1.5")
        self.assert_rejected("X.Y.Z", version="v1.1.4")

    def test_rejects_symlinks_non_apk_files_and_signed_inputs(self):
        client = self.apk("client.apk")
        extra = self.source / "linked.apk"
        extra.symlink_to(client)
        self.assert_rejected("symlink")
        extra.unlink()
        text = self.source / "extra.txt"
        text.write_text("test")
        self.assert_rejected("Unexpected file")
        text.unlink()
        self.already_signed = True
        self.assert_rejected("already signed")

    def test_wrong_signer_leaves_no_release(self):
        self.apk("client.apk")
        self.certificate = "1" * 64
        with self.assertRaisesRegex(ValueError, "Wrong release certificate"):
            self.sign()
        self.assertFalse(self.output.exists())
        self.assertEqual(list(self.output.parent.iterdir()), [])

    def test_never_overwrites_an_existing_release(self):
        self.apk("client.apk")
        self.output.mkdir(parents=True)
        with self.assertRaisesRegex(ValueError, "already exists"):
            self.sign()
        self.assertEqual(self.sign_calls, [])
        self.assertEqual(list(self.output.iterdir()), [])
