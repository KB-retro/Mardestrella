#!/usr/bin/env python3
"""Fast raw-ZIP BYO APK patcher for Mardestrella (Sea of Stars Android ARM64).

Copies existing compressed entries directly without decompressing gigabytes of
Addressables/audio, patches AndroidManifest.xml, injects classes<N+1>.dex,
lib/arm64-v8a/libmardestrella.so (uncompressed), and assets/mardestrella/*,
then runs 16KB-page zipalign and apksigner.
"""
import argparse
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import zlib

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.dirname(SCRIPT_DIR)
sys.path.insert(0, SCRIPT_DIR)
from patch_manifest import patch_manifest_bytes

SIG_LFH = 0x04034B50
SIG_DD = 0x08074B50
SIG_CDH = 0x02014B50
SIG_EOCD = 0x06054B50
SIG_Z64_EOCD = 0x06064B50
SIG_Z64_LOC = 0x07064B50


def find_sdk_tool(name: str) -> str:
    found = shutil.which(name)
    if found:
        return found
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or "/opt/android-sdk"
    bt = os.path.join(sdk, "build-tools")
    if os.path.isdir(bt):
        for ver in sorted(os.listdir(bt), reverse=True):
            cand = os.path.join(bt, ver, name)
            if os.path.isfile(cand):
                return cand
    raise FileNotFoundError(f"Could not locate Android SDK tool: {name}")


def find_eocd(f):
    f.seek(0, os.SEEK_END)
    file_size = f.tell()
    tail_size = min(file_size, 65557)
    f.seek(file_size - tail_size)
    tail = f.read(tail_size)
    pos = tail.rfind(struct.pack("<I", SIG_EOCD))
    if pos < 0:
        raise RuntimeError("EOCD not found in input APK")
    eocd_pos = file_size - tail_size + pos
    _, _, _, _, total_entries, cd_size, cd_offset, _ = struct.unpack_from("<IHHHHIIH", tail, pos)
    if cd_offset == 0xFFFFFFFF or total_entries == 0xFFFF:
        # ZIP64 locator sits 20 bytes before EOCD
        f.seek(eocd_pos - 20)
        loc = f.read(20)
        sig, _, z64_off, _ = struct.unpack("<IIQI", loc)
        if sig != SIG_Z64_LOC:
            raise RuntimeError("ZIP64 locator missing")
        f.seek(z64_off)
        hdr = f.read(56)
        _, _, _, _, _, _, _, total_entries, cd_size, cd_offset = struct.unpack("<IQHHIIQQQQ", hdr)
    return cd_offset, cd_size, total_entries


def read_cd_entries(f, cd_offset, total_entries):
    f.seek(cd_offset)
    entries = []
    for _ in range(total_entries):
        fixed = f.read(46)
        sig, ver_made, ver_need, flags, method, mtime, mdate, crc, csize, usize, fn_len, ex_len, cm_len, disk, iattr, eattr, lfh_off = struct.unpack(
            "<IHHHHHHIIIHHHHHII", fixed
        )
        if sig != SIG_CDH:
            raise RuntimeError(f"Bad CDH signature: {sig:#x}")
        fname_raw = f.read(fn_len)
        extra = f.read(ex_len)
        comment = f.read(cm_len)
        # Parse ZIP64 extra if present
        p = 0
        while p + 4 <= len(extra):
            eid, esz = struct.unpack_from("<HH", extra, p)
            p += 4
            if eid == 0x0001:
                ep = p
                if usize == 0xFFFFFFFF and ep + 8 <= p + esz:
                    (usize,) = struct.unpack_from("<Q", extra, ep); ep += 8
                if csize == 0xFFFFFFFF and ep + 8 <= p + esz:
                    (csize,) = struct.unpack_from("<Q", extra, ep); ep += 8
                if lfh_off == 0xFFFFFFFF and ep + 8 <= p + esz:
                    (lfh_off,) = struct.unpack_from("<Q", extra, ep); ep += 8
            p += esz
        entries.append({
            "name": fname_raw.decode("utf-8", errors="replace"),
            "name_raw": fname_raw,
            "ver_made": ver_made,
            "ver_need": ver_need,
            "flags": flags,
            "method": method,
            "mtime": mtime,
            "mdate": mdate,
            "crc": crc,
            "csize": csize,
            "usize": usize,
            "iattr": iattr,
            "eattr": eattr,
            "lfh_off": lfh_off,
            "extra": extra,
            "comment": comment,
        })
    return entries


MOD_ASSET_PREFIXES = (
    "assets/avconfig.json",
    "assets/apkvision",
    "assets/modmenu",
    "assets/lgl",
    "assets/platinmods",
    "assets/5play",
    "assets/an1",
    "assets/happymod",
    "assets/liteapks",
    "assets/moddroid",
    "assets/apkmody",
    "assets/modyolo",
    "assets/androeed",
    "assets/pdalife.",
)
MOD_LIB_PREFIXES = (
    "lib/arm64-v8a/liblgl",
    "lib/arm64-v8a/libmodmenu",
    "lib/arm64-v8a/libplatinmods",
    "lib/arm64-v8a/libapkvision",
    "lib/arm64-v8a/libcheat",
    "lib/arm64-v8a/liban1",
    "lib/arm64-v8a/lib5play",
    "lib/arm64-v8a/libhappymod",
    "lib/arm64-v8a/libmoddroid",
    "lib/arm64-v8a/libapkmody",
    "lib/arm64-v8a/libpdalife",
)
MARDESTRELLA_MARKER = b"Les/kbretro/mardestrella/LanzadorActivity;"


def is_old_sig(name: str) -> bool:
    u = name.upper()
    if not u.startswith("META-INF/"):
        return False
    base = u[len("META-INF/"):]
    if "/" in base:
        return False
    return base == "MANIFEST.MF" or base.endswith(".SF") or base.endswith(".RSA") or base.endswith(".DSA") or base.endswith(".EC")


def is_third_party_mod_file(name: str) -> bool:
    low = name.lower()
    if any(low.startswith(p) for p in MOD_ASSET_PREFIXES):
        return True
    if low.endswith(".so") and any(low.startswith(p) for p in MOD_LIB_PREFIXES):
        return True
    return False


def copy_entry_raw(fin, fout, e):
    """Copy a ZIP entry byte-for-byte (without re-compression)."""
    fin.seek(e["lfh_off"])
    lfh = fin.read(30)
    sig, ver, flags, method, mtime, mdate, crc, csize, usize, fn_len, ex_len = struct.unpack("<IHHHHHIIIHH", lfh)
    if sig != SIG_LFH:
        raise RuntimeError(f"Bad LFH for {e['name']}: {sig:#x}")
    fn = fin.read(fn_len)
    ex = fin.read(ex_len)

    new_off = fout.tell()
    # Write clean LFH with authoritative CRC/sizes and clear data-descriptor bit (bit 3)
    out_flags = e["flags"] & ~0x0008
    out_ver = max(e["ver_need"], 20)
    need_z64 = e["csize"] >= 0xFFFFFFFF or e["usize"] >= 0xFFFFFFFF or new_off >= 0xFFFFFFFF
    if need_z64:
        out_ver = max(out_ver, 45)
        lfh_extra = struct.pack("<HHQQ", 0x0001, 16, e["usize"], e["csize"])
        lfh_csize = 0xFFFFFFFF
        lfh_usize = 0xFFFFFFFF
    else:
        lfh_extra = b""
        lfh_csize = e["csize"]
        lfh_usize = e["usize"]

    fout.write(struct.pack("<IHHHHHIIIHH", SIG_LFH, out_ver, out_flags, e["method"],
                           e["mtime"], e["mdate"], e["crc"], lfh_csize, lfh_usize, len(fn), len(lfh_extra)))
    fout.write(fn)
    fout.write(lfh_extra)

    rem = e["csize"]
    buf_sz = 4 * 1024 * 1024
    while rem > 0:
        chunk = fin.read(min(buf_sz, rem))
        if not chunk:
            raise RuntimeError(f"Unexpected EOF copying {e['name']}")
        fout.write(chunk)
        rem -= len(chunk)

    return {
        "name_raw": fn,
        "ver_made": max(e["ver_made"], out_ver),
        "ver_need": out_ver,
        "flags": out_flags,
        "method": e["method"],
        "mtime": e["mtime"],
        "mdate": e["mdate"],
        "crc": e["crc"],
        "csize": e["csize"],
        "usize": e["usize"],
        "iattr": e["iattr"],
        "eattr": e["eattr"],
        "lfh_off": new_off,
    }


def write_new_entry(fout, name: str, data: bytes, compress: bool = True):
    name_raw = name.encode("utf-8")
    crc = zlib.crc32(data) & 0xFFFFFFFF
    usize = len(data)
    if compress:
        comp = zlib.compressobj(6, zlib.DEFLATED, -zlib.MAX_WBITS)
        payload = comp.compress(data) + comp.flush()
        method = 8
    else:
        payload = data
        method = 0
    csize = len(payload)
    new_off = fout.tell()
    mtime, mdate = 0, 0x5421  # deterministic timestamp
    out_ver = 45 if new_off >= 0xFFFFFFFF else 20
    fout.write(struct.pack("<IHHHHHIIIHH", SIG_LFH, out_ver, 0, method, mtime, mdate, crc, csize, usize, len(name_raw), 0))
    fout.write(name_raw)
    fout.write(payload)
    return {
        "name_raw": name_raw,
        "ver_made": out_ver,
        "ver_need": out_ver,
        "flags": 0,
        "method": method,
        "mtime": mtime,
        "mdate": mdate,
        "crc": crc,
        "csize": csize,
        "usize": usize,
        "iattr": 0,
        "eattr": 0,
        "lfh_off": new_off,
    }


def finalize_zip(fout, cd_entries):
    cd_off = fout.tell()
    for e in cd_entries:
        extra = bytearray()
        csize, usize, lfh_off = e["csize"], e["usize"], e["lfh_off"]
        z64_vals = []
        if usize >= 0xFFFFFFFF:
            z64_vals.append(usize); usize = 0xFFFFFFFF
        if csize >= 0xFFFFFFFF:
            z64_vals.append(csize); csize = 0xFFFFFFFF
        if lfh_off >= 0xFFFFFFFF:
            z64_vals.append(lfh_off); lfh_off = 0xFFFFFFFF
        if z64_vals:
            extra += struct.pack("<HH", 0x0001, 8 * len(z64_vals))
            extra += struct.pack(f"<{len(z64_vals)}Q", *z64_vals)
        fout.write(struct.pack(
            "<IHHHHHHIIIHHHHHII",
            SIG_CDH, e["ver_made"], e["ver_need"], e["flags"], e["method"],
            e["mtime"], e["mdate"], e["crc"], csize, usize,
            len(e["name_raw"]), len(extra), 0, 0, e["iattr"], e["eattr"], lfh_off
        ))
        fout.write(e["name_raw"])
        fout.write(extra)
    cd_size = fout.tell() - cd_off
    total = len(cd_entries)

    if cd_off >= 0xFFFFFFFF or cd_size >= 0xFFFFFFFF or total >= 0xFFFF:
        z64_eocd_off = fout.tell()
        fout.write(struct.pack("<IQHHIIQQQQ", SIG_Z64_EOCD, 44, 45, 45, 0, 0, total, total, cd_size, cd_off))
        fout.write(struct.pack("<IIQI", SIG_Z64_LOC, 0, z64_eocd_off, 1))
        fout.write(struct.pack("<IHHHHIIH", SIG_EOCD, 0, 0, 0xFFFF, 0xFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0))
    else:
        fout.write(struct.pack("<IHHHHIIH", SIG_EOCD, 0, 0, total, total, cd_size, cd_off, 0))


def read_entry_bytes(fin, e):
    fin.seek(e["lfh_off"])
    lfh = fin.read(30)
    _, _, _, method, _, _, _, _, _, fn_len, ex_len = struct.unpack("<IHHHHHIIIHH", lfh)
    fin.seek(fn_len + ex_len, os.SEEK_CUR)
    raw = fin.read(e["csize"])
    if method == 0:
        return raw
    if method == 8:
        return zlib.decompress(raw, -zlib.MAX_WBITS)
    raise RuntimeError(f"Unsupported compression method {method} for {e['name']}")


def ensure_debug_keystore(path: str):
    if os.path.isfile(path):
        return
    subprocess.run([
        "keytool", "-genkeypair", "-v",
        "-keystore", path,
        "-storepass", "android",
        "-keypass", "android",
        "-alias", "mardestrella",
        "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
        "-dname", "CN=Mardestrella,O=KB-retro,C=ES",
    ], check=True)


def main():
    ap = argparse.ArgumentParser(description="Patch Sea of Stars APK with Mardestrella")
    ap.add_argument("input_apk")
    ap.add_argument("output_apk")
    ap.add_argument("--so", default=os.path.join(REPO_ROOT, "build", "libmardestrella.so"))
    ap.add_argument("--dex", default=os.path.join(REPO_ROOT, "build", "classes5.dex"))
    ap.add_argument("--assets-dir", default=os.path.join(REPO_ROOT, "launcher", "assets", "mardestrella"))
    ap.add_argument("--keystore", default="")
    ap.add_argument("--ks-pass", default="android")
    ap.add_argument("--ks-alias", default="mardestrella")
    args = ap.parse_args()

    for p in (args.input_apk, args.so, args.dex, args.assets_dir):
        if not os.path.exists(p):
            raise FileNotFoundError(p)

    zipalign = find_sdk_tool("zipalign")
    apksigner = find_sdk_tool("apksigner")

    with tempfile.TemporaryDirectory(prefix="mardestrella_") as tmp:
        raw_apk = os.path.join(tmp, "patched_raw.apk")
        aligned_apk = os.path.join(tmp, "patched_aligned.apk")

        with open(args.input_apk, "rb") as fin, open(raw_apk, "wb") as fout:
            cd_off, cd_sz, n_entries = find_eocd(fin)
            entries = read_cd_entries(fin, cd_off, n_entries)

            # Determine next classes<N>.dex slot (replace existing Mardestrella DEX if re-patching)
            max_dex = 1
            max_dex_entry = None
            manifest_entry = None
            for e in entries:
                m = re.match(r"^classes(\d*)\.dex$", e["name"])
                if m:
                    num = int(m.group(1)) if m.group(1) else 1
                    if num >= max_dex:
                        max_dex = num
                        max_dex_entry = e
                if e["name"] == "AndroidManifest.xml":
                    manifest_entry = e
            if manifest_entry is None:
                raise RuntimeError("AndroidManifest.xml not found in APK")
            next_dex_name = f"classes{max_dex + 1}.dex"
            if max_dex_entry is not None and max_dex_entry["usize"] < 8_000_000:
                try:
                    if MARDESTRELLA_MARKER in read_entry_bytes(fin, max_dex_entry):
                        next_dex_name = max_dex_entry["name"]
                except Exception:
                    pass
            print(f"[1/4] Patching manifest, cleaning mods, and copying {n_entries} entries (using {next_dex_name})...")

            out_cd = []
            removed_mods = 0
            for e in entries:
                name = e["name"]
                if is_old_sig(name):
                    continue
                if name == "AndroidManifest.xml":
                    continue
                if name == "lib/arm64-v8a/libmardestrella.so" or name.startswith("assets/mardestrella/"):
                    continue
                if name == next_dex_name:
                    continue
                if is_third_party_mod_file(name):
                    removed_mods += 1
                    continue
                out_cd.append(copy_entry_raw(fin, fout, e))
            if removed_mods:
                print(f"      Removed {removed_mods} third-party mod file(s).")

            # Inject patched AndroidManifest.xml
            patched_manifest = patch_manifest_bytes(read_entry_bytes(fin, manifest_entry))
            out_cd.append(write_new_entry(fout, "AndroidManifest.xml", patched_manifest, compress=True))

            # Inject launcher DEX
            with open(args.dex, "rb") as f:
                out_cd.append(write_new_entry(fout, next_dex_name, f.read(), compress=True))

            # Inject native library (uncompressed for 16KB page mapping)
            with open(args.so, "rb") as f:
                out_cd.append(write_new_entry(fout, "lib/arm64-v8a/libmardestrella.so", f.read(), compress=False))

            # Inject assets/mardestrella/* (store mp4/jpg/png uncompressed for fast AssetFd/decode)
            for fn in sorted(os.listdir(args.assets_dir)):
                fp = os.path.join(args.assets_dir, fn)
                if not os.path.isfile(fp):
                    continue
                with open(fp, "rb") as f:
                    data = f.read()
                store = fn.lower().endswith((".mp4", ".jpg", ".jpeg", ".png"))
                out_cd.append(write_new_entry(fout, f"assets/mardestrella/{fn}", data, compress=not store))

            finalize_zip(fout, out_cd)

        print(f"[2/4] Aligning APK (16KB page alignment)...")
        subprocess.run([zipalign, "-P", "16", "-f", "4", raw_apk, aligned_apk], check=True)

        ks = args.keystore
        if not ks:
            ks = os.path.join(tmp, "debug.keystore")
            ensure_debug_keystore(ks)

        print(f"[3/4] Signing APK -> {args.output_apk}...")
        subprocess.run([
            apksigner, "sign",
            "--ks", ks,
            "--ks-pass", f"pass:{args.ks_pass}",
            "--ks-key-alias", args.ks_alias,
            "--key-pass", f"pass:{args.ks_pass}",
            "--out", args.output_apk,
            aligned_apk,
        ], check=True)

    print(f"[4/4] Done! Size: {os.path.getsize(args.output_apk) / (1024*1024):.1f} MB")


if __name__ == "__main__":
    main()
