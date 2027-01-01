"""Builds GoallX.apk from index.html and logo.png (runs on GitHub Actions)."""
import json, os, shutil, subprocess, zipfile
from pathlib import Path
from PIL import Image

root = Path(__file__).resolve().parent
out = root / "build"
shutil.rmtree(out, ignore_errors=True)
for d in ("res", "assets", "gen", "classes", "dex"):
    (out / d).mkdir(parents=True)

code = int(os.environ.get("GITHUB_RUN_NUMBER", "1"))
name = f"1.0.{code}"
repo = os.environ.get("GITHUB_REPOSITORY", "owner/repo")


def save(image, folder, filename):
    (out / "res" / folder).mkdir(exist_ok=True)
    image.save(out / "res" / folder / filename)


# App icons: crop the logo artwork from its black background and centre it.
logo = Image.open(root / "logo.png").convert("RGB")
art = logo.crop(logo.convert("L").point(lambda v: 255 if v > 40 else 0).getbbox())


def icon(size, width_ratio):
    w = int(size * width_ratio)
    h = int(art.height * w / art.width)
    canvas = Image.new("RGB", (size, size), "black")
    canvas.paste(art.resize((w, h), Image.LANCZOS), ((size - w) // 2, (size - h) // 2))
    return canvas


for density, size in dict(mdpi=48, hdpi=72, xhdpi=96, xxhdpi=144, xxxhdpi=192).items():
    save(icon(size, 0.88), f"mipmap-{density}", "ic_launcher.png")
save(icon(432, 0.58), "mipmap-xxxhdpi", "ic_foreground.png")
(out / "res/mipmap-anydpi-v26").mkdir()
(out / "res/mipmap-anydpi-v26/ic_launcher.xml").write_text(
    '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">'
    '<background android:drawable="@android:color/black"/>'
    '<foreground android:drawable="@mipmap/ic_foreground"/></adaptive-icon>')

shutil.copy(root / "index.html", out / "assets/index.html")
(out / "gen/Config.java").write_text(
    "package com.goallx.app;\n"
    "final class Config {\n"
    f"    static final int VERSION_CODE = {code};\n"
    f'    static final String VERSION_NAME = "{name}";\n'
    f'    static final String BASE_URL = "https://github.com/{repo}/releases/latest/download/";\n'
    "}\n")

sdk = Path(os.environ["ANDROID_HOME"])
version = lambda p: [int(x) for x in p.name.split(".") if x.isdigit()]
tools = max((p for p in (sdk / "build-tools").iterdir() if "rc" not in p.name), key=version)
android = sdk / "platforms/android-34/android.jar"


def run(*args):
    subprocess.run([str(a) for a in args], check=True)


run(tools / "aapt2", "compile", "--dir", out / "res", "-o", out / "res.zip")
run(tools / "aapt2", "link", "-o", out / "base.apk", "-I", android,
    "--manifest", root / "AndroidManifest.xml", "-A", out / "assets",
    "--min-sdk-version", "24", "--target-sdk-version", "34",
    "--version-code", code, "--version-name", name, out / "res.zip")
run("javac", "-encoding", "utf-8", "-source", "8", "-target", "8", "-classpath", android,
    "-d", out / "classes", root / "MainActivity.java", out / "gen/Config.java")
run(tools / "d8", "--release", "--min-api", "24", "--lib", android,
    "--output", out / "dex", *(out / "classes").rglob("*.class"))
with zipfile.ZipFile(out / "base.apk", "a", zipfile.ZIP_DEFLATED) as apk:
    apk.write(out / "dex/classes.dex", "classes.dex")
run(tools / "zipalign", "-f", "-p", "4", out / "base.apk", out / "aligned.apk")
run(tools / "apksigner", "sign", "--ks", os.environ["KEYSTORE_FILE"],
    "--ks-pass", "env:KEYSTORE_PASSWORD", "--out", root / "GoallX.apk", out / "aligned.apk")
(root / "version.json").write_text(json.dumps({"versionCode": code, "versionName": name}))
print("Built GoallX.apk", name)
