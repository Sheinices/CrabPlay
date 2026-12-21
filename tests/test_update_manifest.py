import contextlib
import hashlib
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

from scripts import update_manifest


class UpdateManifestTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.directory = Path(temporary.name)
        self.versions = {}
        self.certificates = {}
        self.module_apis = {}

        # Only the Android SDK tools are replaced. Read the actual ZIP entries and hashes.
        tools = patch.object(
            update_manifest.subprocess,
            "check_output",
            side_effect=self.android_tool,
        )
        tools.start()
        self.addCleanup(tools.stop)

    def android_tool(self, command, text):
        tool = command[0].name
        apk = command[-1]
        if tool == "aapt2":
            package, code, name = self.versions[apk]
            output = f"package: name='{package}' versionCode='{code}' versionName='{name}'"
            if apk in self.module_apis and "--include-meta-data" in command:
                output += f"\nmeta-data: name='org.crabplay.MODULE_API' value='{self.module_apis[apk]}'"
            return output
        if tool == "apksigner":
            return f"Signer #1 certificate SHA-256 digest: {self.certificates[apk]}"
        self.fail(f"Unknown SDK tool: {tool}")

    def apk(
        self,
        filename,
        abi="universal",
        server="0.2.1",
        code=5,
        name="1.1.3",
        package="org.crabplay",
        library="libcrabserver_kit.so",
    ):
        apk = self.directory / filename
        self.versions[apk] = (package, code, name)
        self.certificates[apk] = "a" * 64
        targets = update_manifest.ABIS if abi == "universal" else [abi]
        with ZipFile(apk, "w") as archive:
            if library:
                for target in targets:
                    archive.writestr(f"lib/{target}/{library}", b"test")
            if server is not None:
                archive.writestr("assets/crabserver-version.txt", server)
        return apk

    def client(self, marker=None):
        return self.apk("CrabPlay.apk", library=None, server=marker, name="1.1.4", code=6)

    def module(self, filename, kind="server", abi="arm64-v8a", code=1):
        if kind == "server":
            package, name, library = "org.crabplay.serverkit", "0.2.1", "libcrabserver_kit.so"
        else:
            package, name, library = "org.crabplay.ffprobe", "9.1", "libffprobe.so"
        apk = self.apk(filename, abi=abi, server=None, code=code, name=name, package=package, library=library)
        self.module_apis[apk] = 1
        return apk

    def generate(self, *args):
        command = ["update_manifest.py", "--dist", str(self.directory), *args]
        output = io.StringIO()
        with patch("sys.argv", command), contextlib.redirect_stdout(output):
            update_manifest.main()
        return json.loads(output.getvalue())

    def test_github_uses_relative_names_and_signed_server_version(self):
        self.apk("legacy.apk", server=None, code=4, name="1.1.2")
        universal = self.apk("CrabPlay-1.1.3-universal.apk", server="0.2.1\n")
        arm = self.apk("CrabPlay-1.1.3-arm64-v8a.apk", abi="arm64-v8a")

        release = self.generate("--github")

        self.assertEqual(release["packageId"], "org.crabplay")
        self.assertEqual(release["versionCode"], 5)
        self.assertEqual(release["versionName"], "1.1.3")
        self.assertEqual(release["serverVersion"], "0.2.1")
        self.assertEqual(set(release["apks"]), {"universal", "arm64-v8a"})
        for abi, apk in [("universal", universal), ("arm64-v8a", arm)]:
            entry = release["apks"][abi]
            self.assertEqual(entry["url"], apk.name)
            self.assertEqual(entry["sha256"], hashlib.sha256(apk.read_bytes()).hexdigest())

    def test_legacy_apk_only_accepted_with_base_url(self):
        self.apk("old build.apk", server=None)
        release = self.generate("--base-url", "https://example.org/files/")
        self.assertNotIn("serverVersion", release)
        self.assertEqual(
            release["apks"]["universal"]["url"],
            "https://example.org/files/old%20build.apk",
        )
        with self.assertRaisesRegex(ValueError, "require assets/crabserver-version"):
            update_manifest.manifest(self.directory, None, self.directory)

    def test_base_url_includes_version_when_present(self):
        self.apk("new.apk", server="0.3.0")
        release = self.generate("--base-url", "https://example.org")
        self.assertEqual(release["serverVersion"], "0.3.0")
        self.assertEqual(release["apks"]["universal"]["url"], "https://example.org/new.apk")

    def test_valid_source_is_required(self):
        self.apk("test.apk")
        cases = [
            [],
            ["--github", "--base-url", "https://example.org"],
            ["--base-url", "http://example.org"],
        ]
        for args in cases:
            with self.subTest(args=args), contextlib.redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit) as result:
                    self.generate(*args)
                self.assertEqual(result.exception.code, 2)

    def test_github_rejects_unsafe_names(self):
        unsafe = ["a/b.apk", "a..b.apk", "%2f.apk", "a b.apk", "я.apk", "a#b.apk", "a" * 201 + ".apk"]
        for name in unsafe:
            with self.subTest(name=name), self.assertRaises(ValueError):
                update_manifest.apk_url(name, None)

    def test_rejects_invalid_server_version(self):
        for version in ["", "0.2", "0.2.01", "-1.0.0", "0.2.1\n1.2.3", "0.0.2147483648", "a" * 35]:
            self.apk("test.apk", server=version)
            with self.subTest(version=version), self.assertRaises(ValueError):
                update_manifest.manifest(self.directory, None, self.directory)

    def test_all_latest_apks_must_agree_on_server_version(self):
        self.apk("arm.apk", abi="armeabi-v7a")
        for server in [None, "0.3.0"]:
            self.apk("universal.apk", server=server)
            for source in [None, "https://example.org"]:
                with self.subTest(server=server, source=source), self.assertRaises(ValueError):
                    update_manifest.manifest(self.directory, source, self.directory)

    def test_github_retains_app_version_and_signature_checks(self):
        self.apk("arm.apk", abi="arm64-v8a")
        self.apk("universal.apk", name="1.2.0")
        with self.assertRaisesRegex(ValueError, "version name and signers"):
            update_manifest.manifest(self.directory, None, self.directory)
        other = self.apk("universal.apk")
        self.certificates[other] = "b" * 64
        with self.assertRaisesRegex(ValueError, "version name and signers"):
            update_manifest.manifest(self.directory, None, self.directory)

    def test_selects_latest_code_for_each_package_independently(self):
        self.apk("old-client.apk")
        self.module("old-server.apk", code=1)
        app = self.client()
        arm = self.module("server-arm64.apk", code=2)
        tv = self.module("server-armv7.apk", abi="armeabi-v7a", code=2)
        x86 = self.module("server-x86.apk", abi="x86", code=2)
        probe = self.module("ffprobe.apk", kind="ffprobe", abi="x86_64")

        release = self.generate("--github")

        self.assertEqual(release["packageId"], "org.crabplay")
        self.assertEqual(release["versionCode"], 6)
        self.assertEqual(release["versionName"], "1.1.4")
        self.assertNotIn("api", release)
        self.assertNotIn("serverVersion", release)
        self.assertEqual(release["server"]["packageId"], "org.crabplay.serverkit")
        self.assertEqual(release["server"]["versionCode"], 2)
        self.assertEqual(release["server"]["versionName"], "0.2.1")
        self.assertEqual(release["ffprobe"]["packageId"], "org.crabplay.ffprobe")
        self.assertEqual(release["ffprobe"]["versionCode"], 1)
        self.assertEqual(release["ffprobe"]["versionName"], "9.1")
        for module in ("server", "ffprobe"):
            self.assertEqual(release[module]["api"], 1)
            self.assertNotIn("serverVersion", release[module])
        for entry, abi, path in [
            (release, "universal", app),
            (release["server"], "arm64-v8a", arm),
            (release["server"], "armeabi-v7a", tv),
            (release["server"], "x86", x86),
            (release["ffprobe"], "x86_64", probe),
        ]:
            package_file = entry["apks"][abi]
            self.assertEqual(package_file["url"], path.name)
            self.assertEqual(package_file["sha256"], hashlib.sha256(path.read_bytes()).hexdigest())

    def test_optional_marker_for_upgrading_legacy_clients(self):
        self.client(marker="0.2.1\n")
        self.assertEqual(self.generate("--github")["serverVersion"], "0.2.1")
        self.client()
        self.assertNotIn("serverVersion", self.generate("--github"))

    def test_standalone_module_releases(self):
        for kind in ("ffprobe", "server"):
            with self.subTest(kind=kind):
                apk = self.module("module.apk", kind=kind)
                self.assertEqual(set(self.generate("--github")), {kind})
                result = self.generate("--base-url", "https://example.org/files/")
                self.assertEqual(set(result), {kind})
                self.assertEqual(
                    result[kind]["apks"]["arm64-v8a"]["url"],
                    "https://example.org/files/module.apk",
                )
                apk.unlink()

    def test_incompatible_modules_and_unknown_packages_are_rejected(self):
        module = self.module("server.apk")
        for api in (None, 2):
            with self.subTest(api=api), self.assertRaisesRegex(ValueError, "module API"):
                if api is None:
                    self.module_apis.pop(module)
                else:
                    self.module_apis[module] = api
                update_manifest.manifest(self.directory, None, self.directory)
        self.versions[module] = ("org.other", 1, "0.2.1")
        with self.assertRaisesRegex(ValueError, "Unknown package"):
            update_manifest.manifest(self.directory, None, self.directory)

    def test_invalid_module_libraries_are_rejected(self):
        for abi in ("universal", "mips"):
            with self.subTest(abi=abi), self.assertRaises(ValueError):
                self.module("bad.apk", abi=abi)
                update_manifest.manifest(self.directory, None, self.directory)
        apk = self.module("bad.apk", kind="ffprobe")
        self.versions[apk] = ("org.crabplay.serverkit", 1, "0.2.1")
        with self.assertRaisesRegex(ValueError, "libcrabserver_kit.so"):
            update_manifest.manifest(self.directory, None, self.directory)

    def test_duplicate_module_architecture_is_rejected(self):
        self.module("first.apk")
        self.module("second.apk")
        with self.assertRaisesRegex(ValueError, "Multiple APKs"):
            update_manifest.manifest(self.directory, None, self.directory)

    def test_all_packages_must_share_the_same_signers(self):
        self.module("server.apk")
        probe = self.module("probe.apk", kind="ffprobe")
        self.certificates[probe] = "b" * 64
        with self.assertRaisesRegex(ValueError, "signers"):
            update_manifest.manifest(self.directory, None, self.directory)
        self.certificates[probe] = "a" * 64
        self.certificates[self.client()] = "c" * 64
        with self.assertRaisesRegex(ValueError, "signers"):
            update_manifest.manifest(self.directory, None, self.directory)
