#!/usr/bin/env python3
"""Sign an unsigned CrabPlay or CrabServer release and prepare its GitHub updates.json."""

import argparse
import json
from pathlib import Path
import re
import subprocess
import tempfile
from zipfile import BadZipFile, ZipFile

if __package__:
    from . import update_manifest
else:
    import update_manifest


CERTIFICATE_SHA256 = "e479277f6094c43b0584ed73e955bed23d83df3a3417981aa4e3ec9976c43d59"
PRODUCTS = {
    update_manifest.PACKAGE_ID: "CrabPlay",
    update_manifest.SERVER_ID: "CrabServer",
    update_manifest.PROBE_ID: "ffprobe",
}


def input_apks(directory):
    if directory.is_symlink() or not directory.is_dir():
        raise ValueError("Expected an unsigned APK directory")
    for path in sorted(directory.rglob("*")):
        if path.is_symlink():
            raise ValueError(f"Unexpected symlink in the input directory: {path.name}")
        if path.is_dir():
            continue
        if not path.is_file() or path.suffix != ".apk":
            raise ValueError(f"Unexpected file in the input directory: {path.name}")
        yield path


def validate_client(apk, abi, marker):
    if abi != "universal" or marker is not None:
        raise ValueError("Expected a standalone universal CrabPlay client")
    # Compose may contribute native helpers. An ABI-specific client must not
    # replace the universal download, even if it has no server or probe.
    with ZipFile(apk) as archive:
        targets = {
            entry.split("/")[1]
            for entry in archive.namelist()
            if entry.startswith("lib/") and entry.endswith(".so")
        }
    if targets and not update_manifest.ABIS <= targets:
        raise ValueError("Client does not support all release ABIs")


def signing_plan(component, directory, version, tools):
    if not re.fullmatch(r"(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*)){2}", version):
        raise ValueError("--version must be X.Y.Z without a tag prefix")

    if component == "client":
        required = {(update_manifest.PACKAGE_ID, "universal")}
    else:
        required = {
            (package, abi)
            for package in update_manifest.MODULES
            for abi in update_manifest.ABIS
        }

    versions = {}
    plan = {}
    for apk in input_apks(directory):
        package, code, name = update_manifest.version(apk, tools)
        abi, marker = update_manifest.apk_contents(apk, package, github=True)
        if (package, abi) not in required:
            raise ValueError(f"Unexpected or duplicate {package} APK for {abi}")
        required.remove((package, abi))
        if package == update_manifest.PACKAGE_ID:
            validate_client(apk, abi, marker)
        if package != update_manifest.PROBE_ID and name != version:
            raise ValueError(f"Expected version {version} in {apk.name}, found {name}")
        if versions.setdefault(package, (code, name)) != (code, name):
            raise ValueError(f"Inconsistent versionCode or versionName for {package}")
        filename = f"{PRODUCTS[package]}-{name}-{abi}.apk"
        plan[apk] = update_manifest.apk_url(filename, base_url=None)

    if required:
        missing = ", ".join(f"{package} ({abi})" for package, abi in sorted(required))
        raise ValueError(f"Missing APKs: {missing}")

    # Validate the entire artifact before giving the signing tool any key arguments.
    for apk in plan:
        result = subprocess.run(
            [tools / "apksigner", "verify", apk],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        if result.returncode == 0:
            raise ValueError(f"Input APK is already signed: {apk.name}")
    return plan


def sign_release(component, directory, output, version, keystore, password_file):
    if output.exists() or output.is_symlink():
        raise ValueError(f"Output directory already exists: {output}")
    tools = update_manifest.build_tools()
    plan = signing_plan(component, directory, version, tools)
    output.parent.mkdir(parents=True, exist_ok=True)

    # Keep incomplete or incorrectly signed releases out of the publish directory.
    with tempfile.TemporaryDirectory(dir=output.parent) as work:
        stage = Path(work) / "release"
        stage.mkdir()
        for index, (apk, filename) in enumerate(plan.items()):
            aligned = Path(work) / f"aligned-{index}.apk"
            signed = stage / filename
            subprocess.run([tools / "zipalign", "-P", "16", "4", apk, aligned], check=True)
            subprocess.run(
                [
                    tools / "apksigner", "sign",
                    "--ks", keystore,
                    "--ks-type", "PKCS12",
                    "--ks-key-alias", "crabplay",
                    "--ks-pass", f"file:{password_file}",
                    "--v4-signing-enabled", "false",
                    "--out", signed,
                    aligned,
                ],
                check=True,
                stdin=subprocess.DEVNULL,
            )
            subprocess.run([tools / "zipalign", "-c", "-P", "16", "4", signed], check=True)
            if update_manifest.signers(signed, tools) != {CERTIFICATE_SHA256}:
                raise ValueError(f"Wrong release certificate for {filename}")

        release = update_manifest.manifest(stage, base_url=None, tools=tools)
        (stage / "updates.json").write_text(json.dumps(release, indent=2) + "\n", encoding="utf-8")
        stage.rename(output)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--component", required=True, choices=["client", "modules"])
    parser.add_argument("--input", type=Path, required=True, help="Artifact containing only unsigned APKs")
    parser.add_argument("--output", type=Path, required=True, help="New directory for signed release files")
    parser.add_argument("--version", required=True, help="Client or server version X.Y.Z")
    parser.add_argument("--keystore", type=Path, required=True, help="PKCS12 keystore with alias crabplay")
    parser.add_argument("--password-file", type=Path, required=True, help="Password file for apksigner")
    args = parser.parse_args()
    try:
        sign_release(
            args.component,
            args.input,
            args.output,
            args.version,
            args.keystore,
            args.password_file,
        )
    except (OSError, ValueError, BadZipFile, subprocess.CalledProcessError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
