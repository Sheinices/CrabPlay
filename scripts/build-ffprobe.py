#!/usr/bin/env python3
"""Rebuild or verify the Android ffprobe executables bundled with CrabPlay."""

import argparse
import hashlib
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import tempfile


MAIN = Path(__file__).resolve().parents[1] / "app/src/main"
VERSION = "9.1"
SOURCE = f"https://ffmpeg.org/releases/ffmpeg-{VERSION}.tar.xz"
SHA256 = "1a4d394ae63d190a526cd052eb4415c156b5c5e2df37efab41a7de0b8fde2433"
TARGETS = {
    "arm64-v8a": ("aarch64", "aarch64-linux-android", "AArch64"),
    "armeabi-v7a": ("arm", "armv7a-linux-androideabi", "ARM"),
    "x86": ("x86", "i686-linux-android", "Intel 80386"),
    "x86_64": ("x86_64", "x86_64-linux-android", "Advanced Micro Devices X86-64"),
}

# Keep the demuxers in sync with INPUT_FORMATS in CrabServer/src/http/probe.rs.
# Containers such as MP4 and WebM use aliases of the mov and matroska demuxers.
DEMUXERS = "matroska,mov,mpegts,mpegps,avi,asf,flv,ogg,wav,flac,ac3,eac3,dts,mp3,aac,aiff"
PARSERS = (
    "h264,hevc,av1,vp8,vp9,mpegvideo,mpeg4video,mjpeg,vc1,aac,aac_latm,ac3,dca,"
    "mlp,mpegaudio,opus,vorbis,flac"
)
DECODERS = (
    "h264,hevc,av1,vp8,vp9,mpeg1video,mpeg2video,mpeg4,mjpeg,vc1,wmv3,"
    "aac,aac_latm,ac3,eac3,dca,truehd,mp3,mp2,vorbis,flac,alac"
)


def fetch(work, source):
    archive = work / "ffmpeg.tar.xz"
    if source:
        shutil.copyfile(source, archive)
    else:
        subprocess.run(
            ["curl", "--fail", "--location", "--proto", "=https", "-o", archive, SOURCE],
            check=True,
        )
    if hashlib.sha256(archive.read_bytes()).hexdigest() != SHA256:
        raise RuntimeError("Unexpected SHA-256 for the FFmpeg source archive")
    return archive


def build(abi, work, archive, jobs):
    arch, triple, _ = TARGETS[abi]
    directory = work / abi
    directory.mkdir()
    subprocess.run(
        ["tar", "xf", archive, "--strip-components=1", "-C", directory],
        check=True,
    )
    env = os.environ.copy()
    for variable in ("CFLAGS", "CPPFLAGS", "CXXFLAGS", "LDFLAGS", "PKG_CONFIG_PATH"):
        env.pop(variable, None)
    # Keep absolute paths containing spaces out of FFmpeg's generated Makefiles.
    env["PATH"] = "../bin" + os.pathsep + env["PATH"]
    env["TMPDIR"] = "."
    configure = [
        "./configure",
        "--target-os=android",
        "--enable-cross-compile",
        f"--arch={arch}",
        f"--cc={triple}24-clang",
        f"--cxx={triple}24-clang++",
        "--ar=llvm-ar",
        "--nm=llvm-nm",
        "--ranlib=llvm-ranlib",
        "--strip=llvm-strip",
        "--disable-all",
        "--disable-autodetect",
        "--disable-debug",
        "--disable-doc",
        "--disable-asm",
        "--enable-static",
        "--disable-shared",
        "--enable-pic",
        "--enable-ffprobe",
        "--enable-avformat",
        "--enable-avcodec",
        "--enable-avutil",
        "--enable-network",
        "--enable-zlib",
        "--enable-protocol=http,tcp",
        f"--enable-demuxer={DEMUXERS}",
        f"--enable-parser={PARSERS}",
        f"--enable-decoder={DECODERS}",
        "--optflags=-Oz",
        "--extra-cflags=-ffunction-sections -fdata-sections -fPIE",
        "--extra-ldflags=-pie -Wl,--gc-sections,-z,max-page-size=16384",
    ]
    subprocess.run(configure, cwd=directory, env=env, check=True)
    subprocess.run(["make", f"-j{jobs}", "ffprobe"], cwd=directory, env=env, check=True)
    return directory / "ffprobe"


def verify(abi, path, tools):
    headers = subprocess.check_output(
        [tools / "llvm-readelf", "-hlWd", path], text=True, env={**os.environ, "LC_ALL": "C"}
    )
    machine = TARGETS[abi][2]
    linker = "linker" if abi in ("armeabi-v7a", "x86") else "linker64"
    if not re.search(rf"Machine:\s+{re.escape(machine)}$", headers, re.MULTILINE):
        raise RuntimeError(f"Expected {machine} in {path}")
    if f"/system/bin/{linker}]" not in headers or not re.search(r"\(FLAGS_1\).*PIE", headers):
        raise RuntimeError(f"Expected an Android PIE executable in {path}")
    loads = [line.split() for line in headers.splitlines() if line.strip().startswith("LOAD ")]
    if not loads or any(int(fields[-1], 0) < 16384 for fields in loads):
        raise RuntimeError(f"Expected 16 KiB ELF load alignment in {path}")
    libraries = set(re.findall(r"\(NEEDED\).*?\[(.*?)\]", headers))
    if libraries != {"libc.so", "libm.so", "libz.so"}:
        raise RuntimeError(f"Unexpected dependencies for {abi}: {libraries}")
    print(abi, hashlib.sha256(path.read_bytes()).hexdigest())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, default=os.environ.get("ANDROID_NDK_HOME"))
    parser.add_argument("--source", type=Path, help=f"Local ffmpeg-{VERSION}.tar.xz")
    parser.add_argument("--abi", choices=TARGETS, help="Build just one ABI")
    parser.add_argument("--jobs", type=int, default=min(8, os.cpu_count() or 1))
    parser.add_argument("--verify-only", action="store_true", help="Check packaged ELF files offline")
    args = parser.parse_args()
    if not args.ndk or args.jobs < 1:
        parser.error("Set ANDROID_NDK_HOME or --ndk, and use a positive job count")
    host = platform.system().lower() + "-x86_64"
    tools = args.ndk.resolve() / "toolchains/llvm/prebuilt" / host / "bin"
    if not (tools / "llvm-readelf").is_file():
        parser.error("Check the NDK path and use a macOS or Linux build host")

    targets = [args.abi] if args.abi else list(TARGETS)
    if args.verify_only:
        for abi in targets:
            verify(abi, MAIN / "jniLibs" / abi / "libffprobe.so", tools)
        return

    with tempfile.TemporaryDirectory() as temp:
        work = Path(temp)
        (work / "bin").symlink_to(tools, target_is_directory=True)
        archive = fetch(work, args.source)
        for abi in targets:
            binary = build(abi, work, archive, args.jobs)
            verify(abi, binary, tools)

        for abi in targets:
            destination = MAIN / "jniLibs" / abi / "libffprobe.so"
            destination.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(work / abi / "ffprobe", destination)
        license_dir = MAIN / "assets/licenses/FFmpeg"
        license_dir.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(work / targets[0] / "COPYING.LGPLv2.1", license_dir / "COPYING.LGPLv2.1")


if __name__ == "__main__":
    main()
