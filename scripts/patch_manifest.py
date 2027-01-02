#!/usr/bin/env python3
"""Patch binary AndroidManifest.xml (AXML) to register Mardestrella activities.

Moves the MAIN/LAUNCHER/LEANBACK_LAUNCHER intent-filter from UnityPlayerActivity
to es.kbretro.mardestrella.LanzadorActivity and registers JuegoActivity (cloned
with Unity metadata), OpcionesActivity, and BackupActivity.
"""
import copy
import struct
import sys

RES_XML_TYPE = 0x0003
RES_STRING_POOL_TYPE = 0x0001
RES_XML_RESOURCE_MAP_TYPE = 0x0180
RES_XML_START_NAMESPACE = 0x0100
RES_XML_END_NAMESPACE = 0x0101
RES_XML_START_ELEMENT = 0x0102
RES_XML_END_ELEMENT = 0x0103
RES_XML_CDATA = 0x0104

UTF8_FLAG = 0x00000100
SORTED_FLAG = 0x00000001
ATTR_PROCESS_RES_ID = 0x01010011
TYPE_STRING = 0x03
TYPE_INT_DEC = 0x10
TYPE_INT_HEX = 0x11
TYPE_INT_BOOLEAN = 0x12

PKG = "es.kbretro.mardestrella"
ACT_LANZADOR = f"{PKG}.LanzadorActivity"
ACT_JUEGO = f"{PKG}.JuegoActivity"
ACT_OPCIONES = f"{PKG}.OpcionesActivity"
ACT_BACKUP = f"{PKG}.BackupActivity"


def _dec_len8(buf, pos):
    v = buf[pos]
    pos += 1
    if v & 0x80:
        v = ((v & 0x7F) << 8) | buf[pos]
        pos += 1
    return v, pos


def _enc_len8(n):
    if n < 0x80:
        return bytes([n])
    return bytes([0x80 | (n >> 8), n & 0xFF])


def _dec_len16(buf, pos):
    (v,) = struct.unpack_from("<H", buf, pos)
    pos += 2
    if v & 0x8000:
        (lo,) = struct.unpack_from("<H", buf, pos)
        pos += 2
        v = ((v & 0x7FFF) << 16) | lo
    return v, pos


def _enc_len16(n):
    if n < 0x8000:
        return struct.pack("<H", n)
    return struct.pack("<HH", 0x8000 | (n >> 16), n & 0xFFFF)


class StringPool:
    def __init__(self, chunk: bytes):
        self.ctype, self.hsize, self.csize, scount, stcount, self.flags, sstart, ststart = struct.unpack_from(
            "<HHIIIIII", chunk, 0
        )
        assert self.ctype == RES_STRING_POOL_TYPE
        self.is_utf8 = (self.flags & UTF8_FLAG) != 0
        offsets = list(struct.unpack_from(f"<{scount}I", chunk, self.hsize)) if scount else []
        self.style_offsets = list(struct.unpack_from(f"<{stcount}I", chunk, self.hsize + scount * 4)) if stcount else []
        self.styles_raw = chunk[ststart:self.csize] if (stcount and ststart) else b""

        self.strings = []
        for off in offsets:
            p = sstart + off
            if self.is_utf8:
                _, p = _dec_len8(chunk, p)
                blen, p = _dec_len8(chunk, p)
                self.strings.append(chunk[p : p + blen].decode("utf-8", errors="surrogatepass"))
            else:
                clen, p = _dec_len16(chunk, p)
                self.strings.append(chunk[p : p + clen * 2].decode("utf-16le", errors="surrogatepass"))

    def get(self, idx: int) -> str:
        if 0 <= idx < len(self.strings):
            return self.strings[idx]
        return ""

    def ensure(self, s: str) -> int:
        try:
            return self.strings.index(s)
        except ValueError:
            self.strings.append(s)
            self.flags &= ~SORTED_FLAG
            return len(self.strings) - 1

    def encode(self) -> bytes:
        offsets = []
        blob = bytearray()
        for s in self.strings:
            offsets.append(len(blob))
            if self.is_utf8:
                raw = s.encode("utf-8", errors="surrogatepass")
                u16_len = len(s.encode("utf-16le", errors="surrogatepass")) // 2
                blob += _enc_len8(u16_len) + _enc_len8(len(raw)) + raw + b"\x00"
            else:
                raw = s.encode("utf-16le", errors="surrogatepass")
                blob += _enc_len16(len(raw) // 2) + raw + b"\x00\x00"
        # Pad string data to 4-byte boundary
        while len(blob) % 4 != 0:
            blob += b"\x00"

        hsize = 28
        scount = len(self.strings)
        stcount = len(self.style_offsets)
        sstart = hsize + (scount + stcount) * 4
        ststart = (sstart + len(blob)) if stcount else 0
        csize = sstart + len(blob) + len(self.styles_raw)

        out = bytearray()
        out += struct.pack("<HHIIIIII", RES_STRING_POOL_TYPE, hsize, csize, scount, stcount, self.flags, sstart, ststart)
        if scount:
            out += struct.pack(f"<{scount}I", *offsets)
        if stcount:
            out += struct.pack(f"<{stcount}I", *self.style_offsets)
        out += blob
        out += self.styles_raw
        return bytes(out)


class Attr:
    def __init__(self, ns, name, raw_val, tv_size, res0, dtype, data):
        self.ns = ns
        self.name = name
        self.raw_val = raw_val
        self.tv_size = tv_size
        self.res0 = res0
        self.dtype = dtype
        self.data = data

    def clone(self):
        return Attr(self.ns, self.name, self.raw_val, self.tv_size, self.res0, self.dtype, self.data)

    def encode(self):
        return struct.pack("<IIIHBBI", self.ns, self.name, self.raw_val, self.tv_size, self.res0, self.dtype, self.data)


class Node:
    def __init__(self, line, comment, ns, name, attrs, children, id_idx=0, cls_idx=0, sty_idx=0, end_line=0):
        self.line = line
        self.comment = comment
        self.ns = ns
        self.name = name
        self.attrs = attrs
        self.children = children
        self.id_idx = id_idx
        self.cls_idx = cls_idx
        self.sty_idx = sty_idx
        self.end_line = end_line

    def clone(self):
        return Node(
            self.line, self.comment, self.ns, self.name,
            [a.clone() for a in self.attrs],
            [c.clone() if isinstance(c, Node) else c for c in self.children],
            self.id_idx, self.cls_idx, self.sty_idx, self.end_line,
        )

    def encode(self):
        csize = 36 + len(self.attrs) * 20
        out = bytearray()
        out += struct.pack("<HHIIII", RES_XML_START_ELEMENT, 16, csize, self.line, self.comment, self.ns)
        out += struct.pack("<IHHHHHH", self.name, 20, 20, len(self.attrs), self.id_idx, self.cls_idx, self.sty_idx)
        for a in self.attrs:
            out += a.encode()
        for ch in self.children:
            out += ch.encode() if isinstance(ch, Node) else ch
        out += struct.pack("<HHIIII", RES_XML_END_ELEMENT, 16, 24, self.end_line or self.line, 0xFFFFFFFF, self.ns)
        out += struct.pack("<I", self.name)
        return bytes(out)


def parse_tree(data: bytes, start: int):
    pos = start
    prefix_chunks = []
    suffix_chunks = []
    stack = []
    root = None

    while pos < len(data):
        ctype, hsize, csize = struct.unpack_from("<HHI", data, pos)
        raw = data[pos : pos + csize]
        pos += csize
        if ctype == RES_XML_START_ELEMENT:
            line, comment, ns, name = struct.unpack_from("<IIII", raw, 8)
            astart, asize, acount, id_i, cls_i, sty_i = struct.unpack_from("<HHHHHH", raw, 24)
            attrs = []
            ap = 16 + astart
            for _ in range(acount):
                ans, aname, araw, tvsz, res0, dtype, aval = struct.unpack_from("<IIIHBBI", raw, ap)
                attrs.append(Attr(ans, aname, araw, tvsz, res0, dtype, aval))
                ap += asize
            node = Node(line, comment, ns, name, attrs, [], id_i, cls_i, sty_i, line)
            if stack:
                stack[-1].children.append(node)
            else:
                root = node
            stack.append(node)
        elif ctype == RES_XML_END_ELEMENT:
            line = struct.unpack_from("<I", raw, 8)[0]
            node = stack.pop()
            node.end_line = line
        elif ctype == RES_XML_START_NAMESPACE:
            prefix_chunks.append(raw)
        elif ctype == RES_XML_END_NAMESPACE:
            suffix_chunks.append(raw)
        else:
            if stack:
                stack[-1].children.append(raw)
            else:
                suffix_chunks.append(raw)
    return prefix_chunks, root, suffix_chunks


MOD_PREFIXES = (
    "apkvision.",
    "com.apkvision.",
    "androidx.loader.app.services.",
    "np.dcc.",
    "com.lgl.",
    "uk.lgl.",
    "com.modmenu.",
    "com.platinmods.",
    "com.an1.",
    "com.fiveplay.",
    "com.happymod.",
    "com.liteapks.",
    "com.moddroid.",
    "com.apkmody.",
    "com.modyolo.",
    "com.androidrepublic.",
    "com.blackmod.",
    "com.polarmods.",
    "com.gamemod.",
    "com.gamedva.",
    "com.apkaward.",
    "com.techbigs.",
    "com.androeed.",
    "com.pdalife.",
    "com.revdl.",
    "com.mobdisc.",
)


def is_third_party_mod_name(name: str) -> bool:
    return bool(name) and name.lower().startswith(MOD_PREFIXES)


def is_dex2c_application(name: str) -> bool:
    if not name:
        return False
    low = name.lower()
    return (
        low == "com.pdalife.pdaapplication"
        or low.startswith("np.dcc.")
        or low.endswith(".pdaapplication")
        or low.endswith(".protectapplication")
        or low.endswith(".dccapplication")
    )


def is_mardestrella_activity(name: str) -> bool:
    return bool(name) and name.startswith(f"{PKG}.")


def patch_manifest_bytes(data: bytes) -> bytes:
    ftype, fhsize, fsize = struct.unpack_from("<HHI", data, 0)
    assert ftype == RES_XML_TYPE and fhsize == 8, f"Not valid binary AXML (type={ftype:#x})"

    # First chunk: StringPool
    _, _, sp_size = struct.unpack_from("<HHI", data, 8)
    sp = StringPool(data[8 : 8 + sp_size])
    pos = 8 + sp_size

    # Optional resource ID map
    res_ids = []
    if pos < len(data):
        ctype, _, csize = struct.unpack_from("<HHI", data, pos)
        if ctype == RES_XML_RESOURCE_MAP_TYPE:
            count = (csize - 8) // 4
            if count > 0:
                res_ids = list(struct.unpack_from(f"<{count}I", data, pos + 8))
            pos += csize

    prefix, root, suffix = parse_tree(data, pos)
    assert root is not None

    def ensure_attr_res_id(attr_name: str, res_id: int) -> int:
        for i, rid in enumerate(res_ids):
            if rid == res_id:
                return i
        idx_new = len(sp.strings)
        sp.strings.append(attr_name)
        sp.flags &= ~SORTED_FLAG
        while len(res_ids) < idx_new:
            res_ids.append(0)
        res_ids.append(res_id)
        return idx_new

    def attr_val(node, target_name):
        for a in node.attrs:
            if sp.get(a.name) == target_name:
                return a
        return None

    def set_attr_str(node, target_name, str_idx):
        a = attr_val(node, target_name)
        if a is not None:
            a.raw_val = str_idx
            a.dtype = TYPE_STRING
            a.data = str_idx

    def set_or_add_str_attr(node, attr_name: str, res_id: int, val_str_idx: int):
        for a in node.attrs:
            rid = res_ids[a.name] if a.name < len(res_ids) else 0
            if rid == res_id or sp.get(a.name) == attr_name:
                a.raw_val = val_str_idx
                a.dtype = TYPE_STRING
                a.data = val_str_idx
                return
        name_attr = attr_val(node, "name")
        android_ns = name_attr.ns if name_attr is not None else 0xFFFFFFFF
        idx_attr = ensure_attr_res_id(attr_name, res_id)
        new_attr = Attr(android_ns, idx_attr, val_str_idx, 8, 0, TYPE_STRING, val_str_idx)
        ins = len(node.attrs)
        for i, a in enumerate(node.attrs):
            rid = res_ids[a.name] if a.name < len(res_ids) else 0
            if rid == 0 or rid > res_id:
                ins = i
                break
        node.attrs.insert(ins, new_attr)
        if node.id_idx > 0 and ins < node.id_idx:
            node.id_idx += 1
        if node.cls_idx > 0 and ins < node.cls_idx:
            node.cls_idx += 1
        if node.sty_idx > 0 and ins < node.sty_idx:
            node.sty_idx += 1

    def set_attr_bool(node, target_name, val: bool):
        a = attr_val(node, target_name)
        if a is not None:
            a.raw_val = 0xFFFFFFFF
            a.dtype = TYPE_INT_BOOLEAN
            a.data = 0xFFFFFFFF if val else 0

    def is_launcher_filter(child) -> bool:
        if not isinstance(child, Node) or sp.get(child.name) != "intent-filter":
            return False
        for sub in child.children:
            if isinstance(sub, Node) and sp.get(sub.name) in ("action", "category"):
                na = attr_val(sub, "name")
                if na and sp.get(na.data) in (
                    "android.intent.action.MAIN",
                    "android.intent.category.LAUNCHER",
                    "android.intent.category.LEANBACK_LAUNCHER",
                ):
                    return True
        return False

    # 1. Remove SYSTEM_ALERT_WINDOW (floating mod-menu permission)
    root.children = [
        ch for ch in root.children
        if not (
            isinstance(ch, Node)
            and sp.get(ch.name) == "uses-permission"
            and attr_val(ch, "name") is not None
            and sp.get(attr_val(ch, "name").data) == "android.permission.SYSTEM_ALERT_WINDOW"
        )
    ]

    # Ensure process attribute resource ID and new strings exist in string pool
    ensure_attr_res_id("process", ATTR_PROCESS_RES_ID)
    idx_lanzador = sp.ensure(ACT_LANZADOR)
    idx_juego = sp.ensure(ACT_JUEGO)
    idx_opciones = sp.ensure(ACT_OPCIONES)
    idx_backup = sp.ensure(ACT_BACKUP)
    idx_game_proc = sp.ensure(":game")

    app_node = None
    for ch in root.children:
        if isinstance(ch, Node) and sp.get(ch.name) == "application":
            app_node = ch
            break
    assert app_node is not None, "Missing <application>"

    # 2. Strip third-party mod android:name on <application> (preserve Dex2C native runtime loaders)
    app_name_attr = attr_val(app_node, "name")
    if app_name_attr is not None:
        app_name = sp.get(app_name_attr.data)
        if is_third_party_mod_name(app_name) and not is_dex2c_application(app_name):
            app_node.attrs.remove(app_name_attr)

    # 3. Remove third-party mod components and old Mardestrella activities (idempotent)
    saved_launcher_filters = []
    kept_app_children = []
    for ch in app_node.children:
        if isinstance(ch, Node) and sp.get(ch.name) in ("activity", "service", "receiver", "provider"):
            na = attr_val(ch, "name")
            cname = sp.get(na.data) if na is not None else ""
            if is_third_party_mod_name(cname):
                continue
            if sp.get(ch.name) == "activity" and is_mardestrella_activity(cname):
                if cname == ACT_LANZADOR:
                    saved_launcher_filters.extend(c.clone() for c in ch.children if is_launcher_filter(c))
                continue
        if isinstance(ch, Node) and sp.get(ch.name) == "meta-data":
            na = attr_val(ch, "name")
            if na is not None and sp.get(na.data) == "unity.splash-enable":
                set_attr_bool(ch, "value", False)
        kept_app_children.append(ch)
    app_node.children = kept_app_children

    unity_act = None
    for ch in app_node.children:
        if isinstance(ch, Node) and sp.get(ch.name) == "activity":
            na = attr_val(ch, "name")
            if na and sp.get(na.data) == "com.unity3d.player.UnityPlayerActivity":
                unity_act = ch
                break
    assert unity_act is not None, "Missing UnityPlayerActivity"

    # Extract launcher intent-filter from UnityPlayerActivity (or previous LanzadorActivity)
    launcher_filters = [c for c in unity_act.children if is_launcher_filter(c)]
    if not launcher_filters:
        launcher_filters = saved_launcher_filters
    assert launcher_filters, "UnityPlayerActivity has no launcher intent-filter"

    # Strip launcher intent-filter from original UnityPlayerActivity & set exported=false
    unity_act.children = [c for c in unity_act.children if not is_launcher_filter(c)]
    set_attr_bool(unity_act, "exported", False)

    # 1. JuegoActivity: full clone of UnityPlayerActivity in isolated :game process
    juego_act = unity_act.clone()
    set_attr_str(juego_act, "name", idx_juego)
    set_attr_bool(juego_act, "exported", False)
    set_or_add_str_attr(juego_act, "process", ATTR_PROCESS_RES_ID, idx_game_proc)

    # 2. LanzadorActivity: clone attributes + attach launcher intent-filters (main process)
    lanz_act = unity_act.clone()
    lanz_act.children = [f.clone() for f in launcher_filters]
    set_attr_str(lanz_act, "name", idx_lanzador)
    set_attr_bool(lanz_act, "exported", True)

    # 3. OpcionesActivity & BackupActivity: minimal landscape activity clones (main process)
    def make_sub_activity(str_idx):
        n = unity_act.clone()
        n.children = []
        set_attr_str(n, "name", str_idx)
        set_attr_bool(n, "exported", False)
        return n

    opc_act = make_sub_activity(idx_opciones)
    bkp_act = make_sub_activity(idx_backup)

    # Insert right after UnityPlayerActivity
    idx = app_node.children.index(unity_act)
    app_node.children[idx + 1 : idx + 1] = [lanz_act, juego_act, opc_act, bkp_act]

    # Re-serialize whole AXML
    res_map = (
        struct.pack("<HHI", RES_XML_RESOURCE_MAP_TYPE, 8, 8 + len(res_ids) * 4)
        + struct.pack(f"<{len(res_ids)}I", *res_ids)
        if res_ids
        else b""
    )
    body = bytearray()
    body += sp.encode()
    body += res_map
    for p in prefix:
        body += p
    body += root.encode()
    for s in suffix:
        body += s

    return struct.pack("<HHI", RES_XML_TYPE, 8, 8 + len(body)) + bytes(body)


def main():
    if len(sys.argv) != 3:
        print(f"Usage: {sys.argv[0]} <in_AndroidManifest.xml> <out_AndroidManifest.xml>")
        sys.exit(1)
    with open(sys.argv[1], "rb") as f:
        src = f.read()
    dst = patch_manifest_bytes(src)
    with open(sys.argv[2], "wb") as f:
        f.write(dst)
    print(f"Patched manifest: {len(src)} -> {len(dst)} bytes")


if __name__ == "__main__":
    main()
