#!/usr/bin/env python3
"""Write an update manifest for the signed CrabPlay client and optional module APKs."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
from urllib.parse import quote, urlsplit
from zipfile import BadZipFile, ZipFile


DIST = Path(__file__).resolve().parents[1] / "dist"
ABIS = {"arm64-v8a", "armeabi-v7a", "x86", "x86_64"}
PACKAGE_ID = "org.crabplay"
SERVER_ID = "org.crabplay.serverkit"
PROBE_ID = "org.crabplay.ffprobe"
MODULES = {
    SERVER_ID: ("server", "libcrabserver_kit.so"),
    PROBE_ID: ("ffprobe", "libffprobe.so"),
}
MODULE_API = 1
SERVER_VERSION_ASSET = "assets/crabserver-version.txt"


def build_tools():
    sdk = os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT")
    root = Path(sdk) if sdk else Path.home() / "Library/Android/sdk"
    return root / "build-tools/36.0.0"


def version(apk, tools):
    output = subprocess.check_output(
        [tools / "aapt2", "dump", "badging", "--include-meta-data", apk],
        text=True,
    )
    package = re.search(
        r"^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'",
        output,
        re.MULTILINE,
    )
    if not package or (package[1] != PACKAGE_ID and package[1] not in MODULES):
        raise ValueError(f"Unknown package in {apk.name}")
    if not 1 <= int(package[2]) <= 2_147_483_647:
        raise ValueError(f"Unsupported version code in {apk.name}")
    if not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9.+_-]{0,63}", package[3]):
        raise ValueError(f"Unsupported version name in {apk.name}")
    if package[1] in MODULES:
        api = re.findall(
            r"^meta-data: name='org\.crabplay\.MODULE_API' value='([^']+)'",
            output,
            re.MULTILINE,
        )
        if api != [str(MODULE_API)]:
            raise ValueError(f"Missing or incompatible module API in {apk.name}")
    return package[1], int(package[2]), package[3]


def signers(apk, tools):
    output = subprocess.check_output(
        [tools / "apksigner", "verify", "--print-certs", apk],
        text=True,
    )
    matches = re.findall(r"^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-f]{64})$", output, re.MULTILINE)
    if not matches:
        raise ValueError(f"No APK signing certificates found for {apk.name}")
    return set(matches)


def server_version(archive):
    entries = [item for item in archive.infolist() if item.filename == SERVER_VERSION_ASSET]
    if not entries:
        return None

    # Three ten-digit components, two dots and an optional CRLF fit in 34 bytes.
    if len(entries) != 1 or entries[0].file_size > 34:
        raise ValueError(f"Invalid {SERVER_VERSION_ASSET} in {archive.filename}")
    value = archive.read(entries[0]).decode("ascii").rstrip("\r\n")
    parts = value.split(".")
    if len(parts) != 3 or any(
        not re.fullmatch(r"0|[1-9][0-9]{0,9}", part) or int(part) > 2_147_483_647
        for part in parts
    ):
        raise ValueError(f"Invalid CrabServer version in {archive.filename}")
    return value


def library_abis(archive, library):
    abis = set()
    for name in archive.namelist():
        if not name.startswith("lib/") or not name.endswith("/" + library):
            continue
        parts = name.split("/")
        if len(parts) != 3 or parts[1] not in ABIS or parts[1] in abis:
            raise ValueError(f"Unexpected or duplicate ABI for {library} in {archive.filename}")
        abis.add(parts[1])
    return abis


def apk_contents(apk, package, github):
    with ZipFile(apk) as archive:
        server = server_version(archive)
        libraries = {
            module: library_abis(archive, library) for module, (_, library) in MODULES.items()
        }

    if package in MODULES:
        targets = libraries[package]
        if len(targets) != 1 or any(libraries[other] for other in MODULES if other != package):
            raise ValueError(f"Expected a single {MODULES[package][1]} ABI in {apk.name}")
        if server is not None:
            raise ValueError(f"Unexpected {SERVER_VERSION_ASSET} in module {apk.name}")
        return targets.pop(), None

    # A lightweight client has no server library. Its optional marker lets 1.1.3
    # verify the migration APK and is unrelated to the separately installed module.
    targets = libraries[SERVER_ID]
    if not targets and not libraries[PROBE_ID]:
        return "universal", server
    if github and server is None:
        raise ValueError(f"Bundled GitHub releases require {SERVER_VERSION_ASSET} in {apk.name}")
    if targets == ABIS:
        return "universal", server
    if len(targets) != 1:
        raise ValueError(f"Unexpected CrabServer ABIs in {apk.name}")
    return targets.pop(), server


def sha256(apk):
    digest = hashlib.sha256()
    with apk.open("rb") as stream:
        while block := stream.read(1024 * 1024):
            digest.update(block)
    return digest.hexdigest()


def validate_base_url(base_url):
    url = urlsplit(base_url)
    if url.scheme != "https" or not url.hostname or url.username is not None or url.query or url.fragment:
        raise ValueError("Expected a public HTTPS directory URL without credentials, query or fragment")
    if any(char.isspace() or char == "\\" for char in base_url):
        raise ValueError("Invalid base URL")


def apk_url(filename, base_url):
    if base_url is not None:
        return f"{base_url.rstrip('/')}/{quote(filename)}"
    if ".." in filename or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,199}\.apk", filename):
        raise ValueError(f"Unsafe GitHub asset name: {filename}")
    return filename


def manifest(directory, base_url, tools):
    if base_url is not None:
        validate_base_url(base_url)

    packages = {}
    for apk in sorted(directory.glob("*.apk")):
        package, code, name = version(apk, tools)
        packages.setdefault(package, {})[apk] = (code, name)
    if not packages:
        raise ValueError(f"No APKs found in {directory}")

    # Codes are only comparable within the same Android package. All selected
    # packages, including standalone module releases, must share one signer set.
    release = {}
    expected_signers = None
    for package, versions in packages.items():
        code, name = max(versions.values())
        files = {}
        entry = {
            "packageId": package,
            "versionCode": code,
            "versionName": name,
            "apks": files,
        }
        for apk, (apk_code, apk_name) in versions.items():
            if apk_code != code:
                continue
            certs = signers(apk, tools)
            if expected_signers is None:
                expected_signers = certs
            if certs != expected_signers or name != apk_name:
                raise ValueError(f"Inconsistent version name and signers for {apk.name}")
            abi, server = apk_contents(apk, package, github=base_url is None)
            if not files and server is not None:
                entry["serverVersion"] = server
            if server != entry.get("serverVersion"):
                raise ValueError(f"Inconsistent embedded CrabServer version in {apk.name}")
            if abi in files:
                raise ValueError(f"Multiple APKs for {package} on {abi}")
            files[abi] = {
                "url": apk_url(apk.name, base_url),
                "sha256": sha256(apk),
            }

        if package == PACKAGE_ID:
            release.update(entry)
        else:
            entry["api"] = MODULE_API
            release[MODULES[package][0]] = entry
    return release


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument("--base-url", help="HTTPS directory where the APKs will be served")
    source.add_argument(
        "--github",
        action="store_true",
        help="Use relative GitHub release asset names",
    )
    parser.add_argument(
        "--dist",
        type=Path,
        default=DIST,
        help="Select the highest versionCode per package in this folder",
    )
    parser.add_argument("--build-tools", type=Path, default=build_tools())
    args = parser.parse_args()
    try:
        release = manifest(args.dist, args.base_url, args.build_tools)
    except (OSError, ValueError, BadZipFile, subprocess.CalledProcessError) as error:
        parser.error(str(error))
    print(json.dumps(release, indent=2))


if __name__ == "__main__":
    main()
