"""下載 JDK 同各版本 server / install every JDK and server into the cache folder."""
import json, os, shutil, subprocess, sys, tarfile, urllib.error, urllib.request, zipfile
from pathlib import Path
from targets import FABRIC_INSTALLER, java_for, legacy

ROOT = Path(__file__).resolve().parent.parent
CACHE = Path(os.environ.get("LOAN_CACHE", ROOT / ".cache"))
TINY_VERSION = "0.15.0"


def fetch(url, dest):
    dest = Path(dest)
    if not dest.exists():
        dest.parent.mkdir(parents=True, exist_ok=True)
        tmp = dest.with_name(f"{dest.name}.{os.getpid()}.{id(dest)}.part")
        for attempt in range(4):
            try:
                with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "build-script/1.0"}), timeout=120) as r, open(tmp, "wb") as f:
                    shutil.copyfileobj(r, f)
                break
            except urllib.error.HTTPError as e:
                if e.code < 500:
                    raise
                if attempt == 3:
                    raise
            except OSError:
                if attempt == 3:
                    raise
        tmp.replace(dest)
    return dest


def jdk(major):
    """Path to bin/ of a JDK, downloading Temurin when needed."""
    home = CACHE / "jdk" / str(major)
    if not (home / "bin/javac").exists():
        which = "version/jdk8u312-b07" if major == "8u312" else f"latest/{major}/ga"
        tgz = fetch(f"https://api.adoptium.net/v3/binary/{which}/linux/x64/jdk/hotspot/normal/eclipse",
                    CACHE / f"dl/jdk{major}.tgz")
        tmp = CACHE / f"jdk/tmp{major}"
        shutil.rmtree(tmp, ignore_errors=True)
        with tarfile.open(tgz) as t:
            t.extractall(tmp)
        next(tmp.iterdir()).replace(home)
        tmp.rmdir()
    return home / "bin"


def version_json(mc):
    man = json.loads(fetch("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json", CACHE / "dl/manifest.json").read_text())
    url = next(v["url"] for v in man["versions"] if v["id"] == mc)
    return json.loads(fetch(url, CACHE / f"dl/{mc}.json").read_text())


def tiny_remapper():
    return fetch(f"https://maven.fabricmc.net/net/fabricmc/tiny-remapper/{TINY_VERSION}/tiny-remapper-{TINY_VERSION}-fat.jar",
                 CACHE / "dl/tiny-remapper.jar")


def old_libraries(d):
    """The 1.7.10 - 1.12.1 installers use dead or insecure mirrors, so put their libraries in place first."""
    prof = json.loads(zipfile.ZipFile(d / "installer.jar").read("install_profile.json"))
    for lib in prof.get("versionInfo", {}).get("libraries", []):
        g, a, v = lib["name"].split(":")[:3]
        if a in ("forge", "minecraftforge") or lib.get("serverreq") is not True:
            continue
        path = f"{g.replace('.', '/')}/{a}/{v}/{a}-{v}.jar"
        for repo in ("https://repo1.maven.org/maven2/", "https://libraries.minecraft.net/", "https://maven.minecraftforge.net/"):
            try:
                fetch(repo + path, d / "libraries" / path)
                break
            except urllib.error.HTTPError:
                pass


def server_dir(target):
    return CACHE / "servers" / f"{target[0]}-{target[1]}"


def install(target):
    loader, mc, ver = target
    d = server_dir(target)
    if (d / ".installed").exists():
        return d
    d.mkdir(parents=True, exist_ok=True)
    # Same files, but the launcher.mojang.com address in old version files is being retired.
    fetch(version_json(mc)["downloads"]["server"]["url"].replace("launcher.mojang.com", "piston-data.mojang.com"), CACHE / f"dl/server-{mc}.jar")
    if loader == "fabric":
        fetch(f"https://meta.fabricmc.net/v2/versions/loader/{mc}/{ver}/{FABRIC_INSTALLER}/server/jar", d / "fabric-server.jar")
        shutil.copy(CACHE / f"dl/server-{mc}.jar", d / "server.jar")
    else:
        base = ("https://maven.minecraftforge.net/net/minecraftforge/forge/{0}/forge-{0}-installer.jar".format(f"{mc}-{ver}")
                if loader == "forge" else
                "https://maven.neoforged.net/releases/net/neoforged/neoforge/{0}/neoforge-{0}-installer.jar".format(ver))
        inst = fetch(base, d / "installer.jar")
        j = java_for(mc)
        if legacy(mc):   # these installers point at a dead download address
            shutil.copy(CACHE / f"dl/server-{mc}.jar", d / f"minecraft_server.{mc}.jar")
            old_libraries(d)
        for attempt in range(3):
            r = subprocess.run([jdk(17 if j == 16 else j) / "java", "-jar", inst, "--installServer", "."], cwd=d,
                               stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
            if r.returncode == 0:
                break
        else:
            raise RuntimeError(f"{target} installer failed:\n" + r.stdout[-1500:])
    (d / ".installed").touch()
    return d


if __name__ == "__main__":
    from concurrent.futures import ThreadPoolExecutor
    from targets import all_targets
    for v in (8, "8u312", 16, 17, 21, 25):
        jdk(v)
    tiny_remapper()

    def go(t):
        try:
            install(t); return None
        except Exception as e:
            return f"{t}: {e}"
    want = sys.argv[1:]
    ts = [t for t in all_targets() if not want or f"{t[0]}-{t[1]}" in want or t[0] in want]
    with ThreadPoolExecutor(5) as ex:
        bad = [r for r in ex.map(go, ts) if r]
    print(len(ts) - len(bad), "installed"); print("\n".join(bad))
    sys.exit(bool(bad))
