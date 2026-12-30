"""Restore only the release-pinned, external build inputs. Requires Python 3.9+."""
import argparse
import hashlib
from pathlib import Path
import re
import shutil
import tempfile
from urllib.request import urlopen
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent
MAVEN = "https://repo.maven.apache.org/maven2/"
AARS = {
    "vlc.aar": "org/videolan/android/libvlc-all/3.7.8/libvlc-all-3.7.8.aar",
    "ort.aar": "com/microsoft/onnxruntime/onnxruntime-android/1.23.2/onnxruntime-android-1.23.2.aar",
}
APK = "https://github.com/Hibernation0814/TingYi-Player-Android/releases/download/v1.6/TingYi-1.6-114-universal.apk"
APK_SHA256 = "7398e03858d5a5a93a1850e70a81838aa83077c21b597a1234a55d368440bc69"
JNI = "app/src/main/jniLibs/"
BLOCK = 1024 * 1024


def digest(path):
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(BLOCK), b""):
            value.update(block)
    return value.hexdigest()


def verify(path, expected):
    if digest(path) != expected:
        raise ValueError(f"SHA-256 mismatch for {path.name}. Check the file and release version.")


def pins():
    result = {}
    for line in (ROOT / "components-sha256.txt").read_text("utf-8").splitlines():
        value, path = line.split()
        allowed = (path in ("app/libs/" + n for n in AARS) or
                   re.fullmatch(JNI + r"(?:arm64-v8a|x86_64)/libty[a-z_]+\.so", path))
        if not allowed or path in result or not re.fullmatch(r"[a-f0-9]{64}", value):
            raise ValueError("Invalid component manifest")
        result[path] = value
    if len(result) != 9:
        raise ValueError("Incomplete component manifest")
    return result


def fetch(url, target, expected):
    print("Downloading", url, flush=True)
    with urlopen(url, timeout=90) as stream, target.open("wb") as f:
        if not stream.geturl().startswith("https://"):
            raise ValueError("Unexpected non-HTTPS redirect")
        shutil.copyfileobj(stream, f, BLOCK)
    verify(target, expected)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, help="Use the local v1.6 (114) universal APK for JNI libraries")
    parser.add_argument("--libs", type=Path, help="Use local vlc.aar and ort.aar instead of downloading")
    parser.add_argument("--deps-only", action="store_true", help="Restore only the AARs, for custom native builds")
    args = parser.parse_args()
    if args.deps_only and args.apk:
        parser.error("Use --apk or --deps-only, not both")
    needed = {}
    for rel, expected in pins().items():
        if args.deps_only and rel.startswith(JNI):
            continue
        dst = ROOT / rel
        if dst.exists():
            if digest(dst) != expected:
                raise SystemExit(f"Existing file differs: {rel}. Move it aside or use --deps-only for local JNI builds.")
            print("Verified", rel)
        else:
            needed[rel] = expected
    with tempfile.TemporaryDirectory(prefix=".prepare-", dir=ROOT) as d:
        temp = Path(d)
        for rel, expected in needed.items():
            if not rel.startswith("app/libs/"):
                continue
            name = Path(rel).name
            if args.libs:
                shutil.copyfile(args.libs / name, temp / name)
                verify(temp / name, expected)
            else:
                fetch(MAVEN + AARS[name], temp / name, expected)
        libs = [p for p in needed if p.startswith(JNI)]
        if libs:
            apk = args.apk or temp / "release.apk"
            if not args.apk:
                fetch(APK, apk, APK_SHA256)
            else:
                verify(apk, APK_SHA256)
            with ZipFile(apk) as z:
                for rel in libs:
                    tmp = temp / rel
                    tmp.parent.mkdir(parents=True, exist_ok=True)
                    with z.open("lib/" + rel[len(JNI):]) as stream, tmp.open("wb") as f:
                        shutil.copyfileobj(stream, f, BLOCK)
                    verify(tmp, needed[rel])
        for rel, expected in needed.items():
            dst = ROOT / rel
            dst.parent.mkdir(parents=True, exist_ok=True)
            tmp = temp / (rel if rel.startswith(JNI) else dst.name)
            verify(tmp, expected)
            tmp.replace(dst)
            print("Restored", rel)
    print("Build dependencies ready.")


if __name__ == "__main__":
    main()
