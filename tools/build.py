#!/usr/bin/env python3
"""一次過建置所有版本 / build a jar for every target.

    python3 tools/build.py                 全部 / everything
    python3 tools/build.py forge           一個 loader / one loader
    python3 tools/build.py fabric-1.20.1   一個版本 / one version

Each jar is compiled against the real server of that exact Minecraft + loader version (Mojang names),
then renamed to whatever names that loader uses at run time.
"""
import csv, io, json, os, re, shutil, struct, subprocess, sys, zipfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import setup_env as env
from targets import MCP_NAMES, all_targets, java_for, legacy, num

ROOT = env.ROOT
VERSION = "1.0.0"
OUT = ROOT / "dist"
WORK = env.CACHE / "work"
PRIMS = dict(void="V", boolean="Z", byte="B", char="C", short="S", int="I", long="J", float="F", double="D")
# Mojang published no mappings before 1.14.4; intermediary / SRG names are stable, so the 1.14.4 build is reused.
REUSE = {"1.14": "1.14.4", "1.14.1": "1.14.4", "1.14.2": "1.14.4", "1.14.3": "1.14.4"}


def runtime_names(loader, mc):
    n = num(mc)
    if loader == "fabric" and n < 260000:
        return "intermediary"
    if loader == "forge" and n < 12005:
        return "srg"
    return "mojang"


# ---- mappings ----

def parse_mojang(text):
    """{named class: (obf class, [(kind, named, obf, descriptor in named classes)])}"""
    classes, cur = {}, None

    def desc(t):
        dims = t.count("[]")
        t = t.replace("[]", "")
        return "[" * dims + (PRIMS.get(t) or "L" + t.replace(".", "/") + ";")
    for line in text.splitlines():
        if line.startswith("#"):
            continue
        if not line.startswith(" "):
            named, obf = line.rstrip(":").split(" -> ")
            cur = []
            classes[named.replace(".", "/")] = (obf.replace(".", "/"), cur)
            continue
        left, obf = line.strip().split(" -> ")
        typ, name = re.sub(r"^\d+:\d+:", "", left).split(" ", 1)
        if "(" in name:
            name, args = name[:-1].split("(")
            if not name.startswith("<"):
                cur.append(("m", name, obf, "(" + "".join(desc(a) for a in args.split(",") if a) + ")" + desc(typ)))
        else:
            cur.append(("f", name, obf, desc(typ)))
    return classes


def parse_tiny(text):
    out, cur = {}, None
    for line in text.splitlines()[1:]:
        p = line.split("\t")
        if p[0] == "c":
            cur = {}
            out[p[1]] = (p[2] or p[1], cur)
        elif line.startswith("\tm\t") or line.startswith("\tf\t"):
            cur[(p[1], p[3], p[2])] = p[4]
    return out


def parse_tsrg(text):
    out, cur = {}, None
    for line in text.splitlines():
        if line.startswith("tsrg2") or line.startswith("\t\t"):
            continue
        p = line.split()
        if not line.startswith("\t"):
            cur = {}
            out[p[0]] = (p[1], cur)
        elif len(p) > 2 and p[1].startswith("("):
            cur[("m", p[0], p[1])] = p[2]
        else:
            cur[("f", p[0], None)] = p[1]
    return out


def fields_of(data):
    """(class name, [(field name, descriptor)]) read straight from a class file."""
    count, pos, pool, i = struct.unpack(">H", data[8:10])[0], 10, {}, 1
    size = {3: 4, 4: 4, 5: 8, 6: 8, 7: 2, 8: 2, 9: 4, 10: 4, 11: 4, 12: 4, 15: 3, 16: 2, 17: 4, 18: 4, 19: 2, 20: 2}
    u2 = lambda at: struct.unpack(">H", data[at:at + 2])[0]
    while i < count:
        tag = data[pos]
        if tag == 1:
            n = u2(pos + 1)
            pool[i] = data[pos + 3:pos + 3 + n].decode("utf-8", "replace")
            pos += 3 + n
        else:
            if tag == 7:
                pool[i] = u2(pos + 1)
            pos += 1 + size[tag]
            i += tag in (5, 6)
        i += 1
    name = pool[pool[u2(pos + 2)]]
    pos += 8 + 2 * u2(pos + 6)
    out, n = [], u2(pos)
    pos += 2
    for _ in range(n):
        out.append((pool[u2(pos + 2)], pool[u2(pos + 4)]))
        attrs, pos = u2(pos + 6), pos + 8
        for _ in range(attrs):
            pos += 6 + struct.unpack(">I", data[pos + 2:pos + 6])[0]
    return name, out


def parse_srg(text):
    out = {}
    member = lambda s: s.rsplit("/", 1)
    for line in text.splitlines():
        p = line.split()
        if p[0] == "CL:":
            out[p[1]] = (p[2], {})
        elif p[0] == "FD:":
            (c, n), srg = member(p[1]), member(p[2])[1]
            out[c][1][("f", n, None)] = srg
        elif p[0] == "MD:":
            (c, n), srg = member(p[1]), member(p[3])[1]
            out[c][1][("m", n, p[2])] = srg
    return out


def mcp_names(which):
    z = env.fetch(f"https://maven.minecraftforge.net/de/oceanlabs/mcp/mcp_stable/{which}/mcp_stable-{which}.zip", env.CACHE / f"dl/mcp_stable-{which}.zip")
    names = {}
    with zipfile.ZipFile(z) as f:
        for part in ("methods.csv", "fields.csv"):
            for row in csv.reader(io.StringIO(f.read(part).decode("utf-8"))):
                names[row[0]] = row[1]
    return names


def write_old_mappings(target, dest):
    """Versions Mojang never published names for. SRG ids never change between versions, so better names can be borrowed:
    1.7.10 - 1.12.2 use the MCP names of 1.12 on top of their own, 1.13.2 uses the Mojang names of 1.14.4."""
    loader, mc, ver = target
    if legacy(mc):
        z = env.fetch(f"https://maven.minecraftforge.net/de/oceanlabs/mcp/mcp/{mc}/mcp-{mc}-srg.zip", env.CACHE / f"dl/mcp-{mc}.zip")
        run = parse_srg(zipfile.ZipFile(z).read("joined.srg").decode())
        class_names, names = {}, {**mcp_names(MCP_NAMES[mc]), **mcp_names(MCP_NAMES["1.12"])}
    else:
        run = parse_tsrg(mcp_config(target))
        class_names, names = {}, {}
        donor = next(t for t in all_targets() if t[0] == "forge" and t[1] == "1.14.4")
        env.install(donor)
        tmp = dest.with_name("donor.tiny")
        write_mappings(donor, tmp)
        for line in tmp.read_text().splitlines()[1:]:
            p = line.split("\t")
            if p[0] == "c":
                class_names[p[3]] = p[2]
            elif p[5].startswith(("func_", "field_")):
                names[p[5]] = p[4]
        class_names.update({     # the classes this mod uses that MCP renamed between 1.13 and 1.14
            "net/minecraft/entity/player/EntityPlayerMP": "net/minecraft/server/level/ServerPlayer",
            "net/minecraft/entity/player/EntityPlayer": "net/minecraft/world/entity/player/Player",
            "net/minecraft/util/text/TextComponentString": "net/minecraft/network/chat/TextComponent",
            "net/minecraft/util/registry/IRegistry": "net/minecraft/core/Registry",
            "net/minecraft/init/Items": "net/minecraft/world/item/Items",
        })
        names.pop("func_174898_m", None)   # its 1.14 name clashes with another method in 1.13.2
    rows = ["tiny\t2\t0\tobf\tnamed\truntime"]
    descs = {}
    with zipfile.ZipFile(env.CACHE / f"dl/server-{mc}.jar") as z:
        for n in z.namelist():
            if n.endswith(".class") and n[:-6] in run:
                c, fields = fields_of(z.read(n))
                descs[c] = dict(fields)
    for obf, (srg, members) in run.items():
        rows.append(f"c\t{obf}\t{class_names.get(srg, srg)}\t{srg}")
        for (kind, o, d), r in members.items():
            d = d or descs.get(obf, {}).get(o)
            if d:
                rows.append(f"\t{kind}\t{d}\t{o}\t{names.get(r, r)}\t{r}")
    dest.write_text("\n".join(rows) + "\n")


def mcp_config(target):
    mc = target[1]
    srg = next((env.server_dir(target) / "libraries/net/minecraft/server").glob("*/*-srg.jar"))
    mcp = srg.parent.name
    z = env.fetch(f"https://maven.minecraftforge.net/de/oceanlabs/mcp/mcp_config/{mcp}/mcp_config-{mcp}.zip", env.CACHE / f"dl/mcp_config-{mc}.zip")
    return zipfile.ZipFile(z).read("config/joined.tsrg").decode()


def write_mappings(target, dest):
    loader, mc, _ = target
    if num(mc) < 11404:
        return write_old_mappings(target, dest)
    url = env.version_json(mc)["downloads"]["server_mappings"]["url"]
    moj = parse_mojang(env.fetch(url, env.CACHE / f"dl/{mc}-mojang.txt").read_text())
    if loader == "fabric":
        jar = env.fetch(f"https://maven.fabricmc.net/net/fabricmc/intermediary/{mc}/intermediary-{mc}-v2.jar",
                        env.CACHE / f"dl/intermediary-{mc}.jar")
        run = parse_tiny(zipfile.ZipFile(jar).read("mappings/mappings.tiny").decode())
    else:
        run = parse_tsrg(mcp_config(target))
    to_obf = {named: obf for named, (obf, _) in moj.items()}
    obf_desc = lambda d: re.sub(r"L([^;]+);", lambda m: "L" + to_obf.get(m[1], m[1]) + ";", d)
    rows = ["tiny\t2\t0\tobf\tnamed\truntime"]
    for named, (obf, members) in moj.items():
        rt, rt_members = run.get(obf, (obf, {}))
        # Since 1.17 Forge uses Mojang class names together with SRG member names.
        rows.append(f"c\t{obf}\t{named}\t{named if loader == 'forge' and num(mc) >= 11700 else rt}")
        for kind, name, o, d in members:
            d = obf_desc(d)
            r = rt_members.get((kind, o, d)) or (rt_members.get((kind, o, None)) if kind == "f" else None)
            if r:
                rows.append(f"\t{kind}\t{d}\t{o}\t{name}\t{r}")
    dest.write_text("\n".join(rows) + "\n")


def remap(src, dst, mappings, a, b, classpath=()):
    r = subprocess.run([env.jdk(25) / "java", "-Xmx1500m", "-jar", env.tiny_remapper(), src, dst, mappings, a, b, *classpath,
                        "--ignoreconflicts", "--mixin", "--threads=2"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    if r.returncode or not Path(dst).exists():
        raise RuntimeError("remap failed:\n" + r.stdout[-1500:])


# ---- compile classpath ----

def merge(jars, dest):
    """First jar wins, so patched classes go first."""
    seen = set()
    with zipfile.ZipFile(dest, "w", zipfile.ZIP_STORED) as out:
        for jar in jars:
            with zipfile.ZipFile(jar) as z:
                for n in z.namelist():
                    if n.endswith(".class") and not n.startswith("META-INF") and n not in seen:
                        seen.add(n)
                        out.writestr(n, z.read(n))


def classpath(target):
    """(minecraft jar in Mojang names, other jars, mappings or None)"""
    loader, mc, ver = target
    d = env.install(target)
    w = WORK / f"{loader}-{mc}"
    game, mappings = w / "game.jar", w / "mappings.tiny"
    names = runtime_names(loader, mc)
    w.mkdir(parents=True, exist_ok=True)
    if loader == "fabric":
        libs = [env.fetch(f"https://maven.fabricmc.net/net/fabricmc/fabric-loader/{ver}/fabric-loader-{ver}.jar", env.CACHE / f"dl/fabric-loader-{ver}.jar")]
        meta = json.loads(env.fetch(f"https://meta.fabricmc.net/v2/versions/loader/{mc}/{ver}", env.CACHE / f"dl/loader-{mc}-{ver}.json").read_text())
        mixin = next(l["name"] for l in meta["launcherMeta"]["libraries"]["common"] if "sponge-mixin" in l["name"])
        g, a, v = mixin.split(":")
        libs.append(env.fetch(f"https://maven.fabricmc.net/{g.replace('.', '/')}/{a}/{v}/{a}-{v}.jar", env.CACHE / f"dl/{a}-{v}.jar"))
        base = [env.CACHE / f"dl/server-{mc}.jar"]
        with zipfile.ZipFile(base[0]) as z:
            inner = [n for n in z.namelist() if n.startswith(("META-INF/versions/", "META-INF/libraries/")) and n.endswith(".jar")]
            for n in inner:
                p = w / "libs" / Path(n).name
                p.parent.mkdir(exist_ok=True)
                if not p.exists():
                    p.write_bytes(z.read(n))
                (base if "versions/" in n else libs).append(p)
        if inner:
            base.pop(0)
    elif legacy(mc):
        # Forge's own jar is still in obfuscated names here, so it is renamed together with the game.
        full = f"{mc}-{ver}"
        base = [env.CACHE / f"dl/server-{mc}.jar",
                env.fetch(f"https://maven.minecraftforge.net/net/minecraftforge/forge/{full}/forge-{full}-universal.jar", env.CACHE / f"dl/forge-{full}-universal.jar")]
        libs = []
    else:
        jars = list((d / "libraries").rglob("*.jar"))
        base = ([j for j in jars if re.search(r"minecraft-server-patched|(neo)?forge-[^/]*-server\.jar$", j.name)]
                + [j for j in jars if re.search(r"(neo)?forge-[^/]*-universal\.jar$", j.name)]
                + [j for j in jars if "net/minecraft/server/" in j.as_posix() and re.search(r"-(srg|official|unpacked)\.jar$", j.name)
                   and not (names == "srg" and "srg" not in j.name)])
        if not base:
            raise RuntimeError("no game jar found")
        libs = [j for j in jars if j not in base and ("net/minecraft/server/" not in j.as_posix() or "-extra" in j.name)]
        # Installer tools drag in old copies of libraries: newest first.
        libs.sort(key=lambda p: [(int(x) if x.isdigit() else -1) for x in re.split(r"\D+", p.parent.name)], reverse=True)
    if names != "mojang" and not mappings.exists():
        write_mappings(target, mappings)
    if not game.exists():
        tmp = w / "merged.jar"
        merge(base, tmp)
        if names == "mojang":
            tmp.replace(game)
        else:
            remap(tmp, w / "game.tmp.jar", mappings, "obf" if loader == "fabric" or legacy(mc) else "runtime", "named")
            (w / "game.tmp.jar").replace(game)
            tmp.unlink()
    return game, libs, mappings if names != "mojang" else None


# ---- sources ----

def preprocess(text, loader, mc):
    scope = dict(MC=num(mc), FABRIC=loader == "fabric", FORGE=loader == "forge", NEOFORGE=loader == "neoforge")
    out, stack = [], []   # stack of [active now, any branch taken]
    for line in text.splitlines():
        m = re.match(r"\s*//#(if|elif|else|endif)\b(.*)", line)
        if m:
            kind, expr = m[1], m[2].strip()
            if kind == "if":
                v = bool(eval(expr, scope)); stack.append([v, v])
            elif kind == "endif":
                stack.pop()
            else:
                v = not stack[-1][1] and (kind == "else" or bool(eval(expr, scope)))
                stack[-1] = [v, stack[-1][1] or v]
            out.append("")
        else:
            out.append(line if all(s[0] for s in stack) else "")
    assert not stack
    return "\n".join(out).replace("@VERSION@", VERSION) + "\n"


def resources(loader, mc):
    """{path in jar: text}"""
    j = java_for(mc)
    info = dict(version=VERSION, desc="Borrow emergency items against your max health; repay with XP. 用生命上限借緊急物資,用 XP 贖回。")
    if loader == "fabric":
        return {
            "fabric.mod.json": json.dumps({
                "schemaVersion": 1, "id": "emergency_loan", "version": VERSION, "name": "Emergency Loan",
                "description": info["desc"], "license": "MIT", "environment": "*", "mixins": ["emergency_loan.mixins.json"],
                "depends": {"fabricloader": ">=0.7.4", "minecraft": mc if num(mc) > 11404 else ">=1.14 <=1.14.4"},
            }, ensure_ascii=False, indent=2),
            "emergency_loan.mixins.json": json.dumps({
                "required": True, "package": "emergencyloan.mixin", "compatibilityLevel": f"JAVA_{j}",
                "mixins": ["CommandsMixin", "ServerPlayerMixin"], "injectors": {"defaultRequire": 1}}, indent=2),
        }
    if legacy(mc):
        return {"mcmod.info": json.dumps([{"modid": "emergency_loan", "name": "Emergency Loan", "version": VERSION, "mcversion": mc,
                                          "description": info["desc"]}], ensure_ascii=False, indent=2),
                "pack.mcmeta": json.dumps({"pack": {"description": "Emergency Loan", "pack_format": 1 if num(mc) < 10900 else 2 if num(mc) < 11100 else 3}})}
    n = num(mc)
    neo = loader == "neoforge"
    top = 'modLoader="javafml"\nloaderVersion="[1,)"\nlicense="MIT"\n'
    mod = f'[[mods]]\nmodId="emergency_loan"\nversion="{VERSION}"\ndisplayName="Emergency Loan"\n'
    if n >= 12002 and not (neo and n >= 12005):
        mod += 'displayTest="IGNORE_ALL_VERSION"\n'
    mod += f"description='''{info['desc']}'''\n"
    need = 'type="required"' if neo else "mandatory=true"
    rng = "[1.14.2,1.14.4]" if mc == "1.14.4" else f"[{mc}]"
    deps = f'[[dependencies.emergency_loan]]\nmodId="minecraft"\n{need}\nversionRange="{rng}"\nordering="NONE"\nside="BOTH"\n'
    with zipfile.ZipFile(env.CACHE / f"dl/server-{mc}.jar") as z:
        pv = json.loads(z.read("version.json"))["pack_version"] if "version.json" in z.namelist() else 4
    if isinstance(pv, int):
        pack = {"pack_format": pv}
    elif "resource" in pv:
        pack = {"pack_format": pv["resource"]}
    else:
        f = [pv["resource_major"], pv["resource_minor"]]
        pack = {"min_format": f, "max_format": f}
    return {
        "META-INF/neoforge.mods.toml" if neo and n >= 12005 else "META-INF/mods.toml": top + mod + deps,
        "pack.mcmeta": json.dumps({"pack": {"description": "Emergency Loan", **pack}}),
    }


def jar_name(loader, mc):
    return f"emergency-loan-{VERSION}+{loader}-{mc}.jar"


def compile_java(bases, w, loader, mc, cp):
    """Preprocess and compile every source under the given folders; returns the classes folder."""
    src, classes = w / (bases[0].name + "-src"), w / (bases[0].name + "-classes")
    for d in (src, classes):
        shutil.rmtree(d, ignore_errors=True)
        d.mkdir()
    files = []
    for base, f in [(b, f) for b in bases for f in sorted(b.rglob("*.java"))]:
        text = preprocess(f.read_text("utf-8"), loader, mc)
        if text.strip():
            p = src / f.relative_to(base)
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(text, "utf-8")
            files.append(p)
    # Always the newest javac: JDK 8's cannot read some of the old obfuscated classes.
    r = subprocess.run([env.jdk(25) / "javac", "--release", str(java_for(mc)), "-proc:none", "-nowarn", "-encoding", "UTF-8",
                        "-g:source,lines", "-cp", os.pathsep.join(map(str, cp)), "-d", classes, *files],
                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    if r.returncode:
        raise RuntimeError("\n".join(l for l in r.stdout.splitlines() if "warning" not in l and not l.startswith("Picked up"))[:2500])
    return classes


def build_harness(target):
    """Test-only mod for 26.x (no renaming needed there); see test/harness."""
    loader, mc, _ = target
    game, libs, _ = classpath(target)
    w = WORK / f"{loader}-{mc}"
    classes = compile_java([ROOT / "test/harness"], w, loader, mc, [game, *libs])
    with zipfile.ZipFile(w / "harness.jar", "w") as z:
        for f in classes.rglob("*.class"):
            z.write(f, f.relative_to(classes).as_posix())
        if loader == "fabric":
            z.writestr("fabric.mod.json", json.dumps({"schemaVersion": 1, "id": "loan_harness", "version": "1", "mixins": ["loan_harness.mixins.json"]}))
            z.writestr("loan_harness.mixins.json", json.dumps({"required": True, "package": "loanharness.mixin", "compatibilityLevel": "JAVA_25", "mixins": ["HarnessMixin"]}))
        else:
            z.writestr("META-INF/neoforge.mods.toml" if loader == "neoforge" else "META-INF/mods.toml",
                       'modLoader="javafml"\nloaderVersion="[1,)"\nlicense="MIT"\n[[mods]]\nmodId="loan_harness"\nversion="1"\n')


def build(target):
    loader, mc, _ = target
    OUT.mkdir(exist_ok=True)
    out = OUT / jar_name(loader, mc)
    if mc in REUSE:
        src = OUT / jar_name(loader, REUSE[mc])
        shutil.copy(src, out)
        return out
    game, libs, mappings = classpath(target)
    w = WORK / f"{loader}-{mc}"
    classes = compile_java([ROOT / "src" / ("legacy" if legacy(mc) else "modern"), ROOT / "src/common"], w, loader, mc, [game, *libs])
    raw = w / "raw.jar"
    with zipfile.ZipFile(raw, "w", zipfile.ZIP_DEFLATED) as z:
        for f in sorted(classes.rglob("*.class")):
            z.write(f, f.relative_to(classes).as_posix())
    if mappings:
        done = w / "remapped.jar"
        done.unlink(missing_ok=True)
        remap(raw, done, mappings, "named", "runtime", [game, *libs])
    else:
        done = raw
    # Fixed timestamps and order: the same sources always give the same jar.
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z, zipfile.ZipFile(done) as src:
        entries = {n: src.read(n) for n in src.namelist() if n.endswith(".class")}
        entries.update({k: v.encode() for k, v in resources(loader, mc).items()})
        entries["LICENSE_emergency_loan"] = (ROOT / "LICENSE").read_bytes()
        entries["META-INF/MANIFEST.MF"] = f"Manifest-Version: 1.0\r\nImplementation-Version: {VERSION}\r\n\r\n".encode()
        for n in sorted(entries, key=lambda n: (n != "META-INF/MANIFEST.MF", n)):
            z.writestr(zipfile.ZipInfo(n, (2020, 1, 1, 0, 0, 0)), entries[n], zipfile.ZIP_DEFLATED)
    return out


def select(args):
    return [t for t in all_targets() if not args or t[0] in args or f"{t[0]}-{t[1]}" in args]


if __name__ == "__main__":
    args = sys.argv[1:]
    harness = "--harness" in args
    ts = [t for t in select([a for a in args if a != "--harness"]) if not harness or num(t[1]) >= 260000]
    env.tiny_remapper()
    env.jdk(25)

    def go(t):
        try:
            (build_harness if harness else build)(t); return t, None
        except Exception as e:
            return t, f"{type(e).__name__}: {e}"
    bad = 0
    for reuse in (False, True):     # reused jars need their source jar first
        with ThreadPoolExecutor(int(os.environ.get("LOAN_JOBS", "4"))) as ex:
            for t, err in ex.map(go, [t for t in ts if (t[1] in REUSE) == reuse]):
                bad += bool(err)
                print("FAIL" if err else "ok  ", t[0], t[1], *([err] if err else []), flush=True)
    print(f"{len(ts) - bad}/{len(ts)} built into {OUT}")
    sys.exit(bool(bad))
