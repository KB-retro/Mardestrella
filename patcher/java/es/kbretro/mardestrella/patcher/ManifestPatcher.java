package es.kbretro.mardestrella.patcher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Pure-Java binary AndroidManifest.xml (AXML) patcher matching scripts/patch_manifest.py. */
public final class ManifestPatcher {
    private static final int RES_XML_TYPE = 0x0003;
    private static final int RES_STRING_POOL_TYPE = 0x0001;
    private static final int RES_XML_RESOURCE_MAP_TYPE = 0x0180;
    private static final int RES_XML_START_NAMESPACE = 0x0100;
    private static final int RES_XML_END_NAMESPACE = 0x0101;
    private static final int RES_XML_START_ELEMENT = 0x0102;
    private static final int RES_XML_END_ELEMENT = 0x0103;

    private static final int UTF8_FLAG = 0x00000100;
    private static final int SORTED_FLAG = 0x00000001;
    private static final int ATTR_PROCESS_RES_ID = 0x01010011;
    private static final int TYPE_STRING = 0x03;
    private static final int TYPE_INT_BOOLEAN = 0x12;

    private static final String PKG = "es.kbretro.mardestrella";
    private static final String ACT_LANZADOR = PKG + ".LanzadorActivity";
    private static final String ACT_JUEGO = PKG + ".JuegoActivity";
    private static final String ACT_OPCIONES = PKG + ".OpcionesActivity";
    private static final String ACT_BACKUP = PKG + ".BackupActivity";

    private static final String[] MOD_PREFIXES = {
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
    };

    public static final class Result {
        public final byte[] bytes;
        public final int cleanedComponents;
        public final boolean cleanedAppName;
        public final boolean removedOverlayPerm;

        Result(byte[] bytes, int cleanedComponents, boolean cleanedAppName, boolean removedOverlayPerm) {
            this.bytes = bytes;
            this.cleanedComponents = cleanedComponents;
            this.cleanedAppName = cleanedAppName;
            this.removedOverlayPerm = removedOverlayPerm;
        }

        public int totalCleaned() {
            return cleanedComponents + (cleanedAppName ? 1 : 0) + (removedOverlayPerm ? 1 : 0);
        }
    }

    private ManifestPatcher() {}

    private static boolean isThirdPartyModName(String name) {
        if (name == null || name.isEmpty()) return false;
        String low = name.toLowerCase(Locale.ROOT);
        for (String p : MOD_PREFIXES) {
            if (low.startsWith(p)) return true;
        }
        return false;
    }

    private static boolean isDex2CApplication(String name) {
        if (name == null || name.isEmpty()) return false;
        String low = name.toLowerCase(Locale.ROOT);
        return low.equals("com.pdalife.pdaapplication")
                || low.startsWith("np.dcc.")
                || low.endsWith(".pdaapplication")
                || low.endsWith(".protectapplication")
                || low.endsWith(".dccapplication");
    }

    private static boolean isMardestrellaActivity(String name) {
        return name != null && name.startsWith(PKG + ".");
    }

    public static byte[] patch(byte[] data) throws IOException {
        return patchWithReport(data).bytes;
    }

    public static Result patchWithReport(byte[] data) throws IOException {
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int ftype = buf.getShort(0) & 0xFFFF;
        int fhsize = buf.getShort(2) & 0xFFFF;
        if (ftype != RES_XML_TYPE || fhsize != 8) {
            throw new IOException("AndroidManifest.xml binario inválido (type=0x" + Integer.toHexString(ftype) + ")");
        }

        int spSize = buf.getInt(12);
        StringPool sp = StringPool.parse(data, 8, spSize);
        int pos = 8 + spSize;

        List<Integer> resIds = new ArrayList<>();
        if (pos + 8 <= data.length) {
            int ctype = buf.getShort(pos) & 0xFFFF;
            int csize = buf.getInt(pos + 4);
            if (ctype == RES_XML_RESOURCE_MAP_TYPE) {
                int count = (csize - 8) / 4;
                for (int i = 0; i < count; i++) {
                    resIds.add(buf.getInt(pos + 8 + i * 4));
                }
                pos += csize;
            }
        }

        List<byte[]> prefix = new ArrayList<>();
        List<byte[]> suffix = new ArrayList<>();
        Node root = parseTree(data, pos, prefix, suffix);
        if (root == null) {
            throw new IOException("AndroidManifest.xml sin nodo raíz");
        }

        int cleanedComponents = 0;
        boolean cleanedAppName = false;
        boolean removedOverlayPerm = false;

        // 1. Remove SYSTEM_ALERT_WINDOW (floating mod menu permission)
        List<Object> keptRootChildren = new ArrayList<>();
        for (Object ch : root.children) {
            if (ch instanceof Node && "uses-permission".equals(sp.get(((Node) ch).name))) {
                Attr na = ((Node) ch).findAttr(sp, "name");
                if (na != null && "android.permission.SYSTEM_ALERT_WINDOW".equals(sp.get(na.data))) {
                    removedOverlayPerm = true;
                    continue;
                }
            }
            keptRootChildren.add(ch);
        }
        root.children = keptRootChildren;

        ensureAttrResId(sp, resIds, "process", ATTR_PROCESS_RES_ID);
        int idxLanzador = sp.ensure(ACT_LANZADOR);
        int idxJuego = sp.ensure(ACT_JUEGO);
        int idxOpciones = sp.ensure(ACT_OPCIONES);
        int idxBackup = sp.ensure(ACT_BACKUP);
        int idxGameProc = sp.ensure(":game");

        Node appNode = null;
        for (Object ch : root.children) {
            if (ch instanceof Node && "application".equals(sp.get(((Node) ch).name))) {
                appNode = (Node) ch;
                break;
            }
        }
        if (appNode == null) {
            throw new IOException("Falta <application> en AndroidManifest.xml");
        }

        // 2. Strip third-party mod android:name on <application> (preserve Dex2C native runtime loaders)
        Attr appNameAttr = appNode.findAttr(sp, "name");
        if (appNameAttr != null) {
            String appName = sp.get(appNameAttr.data);
            if (isThirdPartyModName(appName) && !isDex2CApplication(appName)) {
                appNode.attrs.remove(appNameAttr);
                cleanedAppName = true;
            }
        }

        // 3. Remove third-party mod components and old Mardestrella activities (idempotent re-patch)
        List<Node> savedLauncherFilters = new ArrayList<>();
        List<Object> keptAppChildren = new ArrayList<>();
        for (Object ch : appNode.children) {
            if (ch instanceof Node) {
                Node n = (Node) ch;
                String tag = sp.get(n.name);
                if ("activity".equals(tag) || "service".equals(tag)
                        || "receiver".equals(tag) || "provider".equals(tag)) {
                    Attr na = n.findAttr(sp, "name");
                    String cname = (na != null) ? sp.get(na.data) : "";
                    if (isThirdPartyModName(cname)) {
                        cleanedComponents++;
                        continue;
                    }
                    if ("activity".equals(tag) && isMardestrellaActivity(cname)) {
                        if (ACT_LANZADOR.equals(cname)) {
                            for (Object sub : n.children) {
                                if (isLauncherFilter(sp, sub)) {
                                    savedLauncherFilters.add(((Node) sub).cloneNode());
                                }
                            }
                        }
                        continue;
                    }
                }
                if ("meta-data".equals(tag)) {
                    Attr na = n.findAttr(sp, "name");
                    if (na != null && "unity.splash-enable".equals(sp.get(na.data))) {
                        n.setBoolAttr(sp, "value", false);
                    }
                }
            }
            keptAppChildren.add(ch);
        }
        appNode.children = keptAppChildren;

        Node unityAct = null;
        int unityIdx = -1;
        for (int i = 0; i < appNode.children.size(); i++) {
            Object ch = appNode.children.get(i);
            if (ch instanceof Node && "activity".equals(sp.get(((Node) ch).name))) {
                Attr na = ((Node) ch).findAttr(sp, "name");
                if (na != null && "com.unity3d.player.UnityPlayerActivity".equals(sp.get(na.data))) {
                    unityAct = (Node) ch;
                    unityIdx = i;
                    break;
                }
            }
        }
        if (unityAct == null) {
            throw new IOException("No se encontró com.unity3d.player.UnityPlayerActivity");
        }

        List<Node> launcherFilters = new ArrayList<>();
        List<Object> keptChildren = new ArrayList<>();
        for (Object ch : unityAct.children) {
            if (isLauncherFilter(sp, ch)) {
                launcherFilters.add((Node) ch);
            } else {
                keptChildren.add(ch);
            }
        }
        if (launcherFilters.isEmpty()) {
            launcherFilters.addAll(savedLauncherFilters);
        }
        if (launcherFilters.isEmpty()) {
            throw new IOException("UnityPlayerActivity no tiene intent-filter LAUNCHER");
        }

        unityAct.children = keptChildren;
        unityAct.setBoolAttr(sp, "exported", false);

        // JuegoActivity runs in isolated :game process so Unity teardown never kills LanzadorActivity
        Node juegoAct = unityAct.cloneNode();
        juegoAct.setStrAttr(sp, "name", idxJuego);
        juegoAct.setBoolAttr(sp, "exported", false);
        setOrAddStrAttr(juegoAct, sp, resIds, "process", ATTR_PROCESS_RES_ID, idxGameProc);

        Node lanzAct = unityAct.cloneNode();
        lanzAct.children = new ArrayList<>();
        for (Node f : launcherFilters) {
            lanzAct.children.add(f.cloneNode());
        }
        lanzAct.setStrAttr(sp, "name", idxLanzador);
        lanzAct.setBoolAttr(sp, "exported", true);

        Node opcAct = unityAct.cloneNode();
        opcAct.children = new ArrayList<>();
        opcAct.setStrAttr(sp, "name", idxOpciones);
        opcAct.setBoolAttr(sp, "exported", false);

        Node bkpAct = unityAct.cloneNode();
        bkpAct.children = new ArrayList<>();
        bkpAct.setStrAttr(sp, "name", idxBackup);
        bkpAct.setBoolAttr(sp, "exported", false);

        appNode.children.add(unityIdx + 1, bkpAct);
        appNode.children.add(unityIdx + 1, opcAct);
        appNode.children.add(unityIdx + 1, juegoAct);
        appNode.children.add(unityIdx + 1, lanzAct);

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(sp.encode());
        if (!resIds.isEmpty()) {
            ByteBuffer rm = ByteBuffer.allocate(8 + resIds.size() * 4).order(ByteOrder.LITTLE_ENDIAN);
            rm.putShort((short) RES_XML_RESOURCE_MAP_TYPE);
            rm.putShort((short) 8);
            rm.putInt(8 + resIds.size() * 4);
            for (int rid : resIds) rm.putInt(rid);
            body.write(rm.array());
        }
        for (byte[] p : prefix) body.write(p);
        root.writeTo(body);
        for (byte[] s : suffix) body.write(s);
        byte[] bodyBytes = body.toByteArray();

        ByteBuffer out = ByteBuffer.allocate(8 + bodyBytes.length).order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short) RES_XML_TYPE);
        out.putShort((short) 8);
        out.putInt(8 + bodyBytes.length);
        out.put(bodyBytes);
        return new Result(out.array(), cleanedComponents, cleanedAppName, removedOverlayPerm);
    }

    private static int ensureAttrResId(StringPool sp, List<Integer> resIds, String attrName, int resId) {
        for (int i = 0; i < resIds.size(); i++) {
            if (resIds.get(i) == resId) return i;
        }
        int idx = sp.strings.size();
        sp.strings.add(attrName);
        sp.flags &= ~SORTED_FLAG;
        while (resIds.size() < idx) resIds.add(0);
        resIds.add(resId);
        return idx;
    }

    private static void setOrAddStrAttr(Node node, StringPool sp, List<Integer> resIds,
                                        String attrName, int resId, int valStrIdx) {
        for (Attr a : node.attrs) {
            int rid = (a.name >= 0 && a.name < resIds.size()) ? resIds.get(a.name) : 0;
            if (rid == resId || attrName.equals(sp.get(a.name))) {
                a.rawVal = valStrIdx;
                a.dtype = TYPE_STRING;
                a.data = valStrIdx;
                return;
            }
        }
        Attr nameAttr = node.findAttr(sp, "name");
        int androidNs = (nameAttr != null) ? nameAttr.ns : -1;
        int idxAttr = ensureAttrResId(sp, resIds, attrName, resId);
        Attr newAttr = new Attr();
        newAttr.ns = androidNs;
        newAttr.name = idxAttr;
        newAttr.rawVal = valStrIdx;
        newAttr.tvSize = 8;
        newAttr.res0 = 0;
        newAttr.dtype = TYPE_STRING;
        newAttr.data = valStrIdx;

        int ins = node.attrs.size();
        for (int i = 0; i < node.attrs.size(); i++) {
            Attr a = node.attrs.get(i);
            int rid = (a.name >= 0 && a.name < resIds.size()) ? resIds.get(a.name) : 0;
            if (rid == 0 || rid > resId) {
                ins = i;
                break;
            }
        }
        node.attrs.add(ins, newAttr);
        if (node.idIdx > 0 && ins < node.idIdx) node.idIdx++;
        if (node.clsIdx > 0 && ins < node.clsIdx) node.clsIdx++;
        if (node.styIdx > 0 && ins < node.styIdx) node.styIdx++;
    }

    private static boolean isLauncherFilter(StringPool sp, Object obj) {
        if (!(obj instanceof Node)) return false;
        Node n = (Node) obj;
        if (!"intent-filter".equals(sp.get(n.name))) return false;
        for (Object sub : n.children) {
            if (sub instanceof Node) {
                Node sn = (Node) sub;
                String tag = sp.get(sn.name);
                if ("action".equals(tag) || "category".equals(tag)) {
                    Attr na = sn.findAttr(sp, "name");
                    if (na != null) {
                        String v = sp.get(na.data);
                        if ("android.intent.action.MAIN".equals(v)
                                || "android.intent.category.LAUNCHER".equals(v)
                                || "android.intent.category.LEANBACK_LAUNCHER".equals(v)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static Node parseTree(byte[] data, int start, List<byte[]> prefix, List<byte[]> suffix) {
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        List<Node> stack = new ArrayList<>();
        Node root = null;
        int pos = start;
        while (pos + 8 <= data.length) {
            int ctype = buf.getShort(pos) & 0xFFFF;
            int csize = buf.getInt(pos + 4);
            if (csize < 8 || pos + csize > data.length) break;
            if (ctype == RES_XML_START_ELEMENT) {
                int line = buf.getInt(pos + 8);
                int comment = buf.getInt(pos + 12);
                int ns = buf.getInt(pos + 16);
                int name = buf.getInt(pos + 20);
                int astart = buf.getShort(pos + 24) & 0xFFFF;
                int asize = buf.getShort(pos + 26) & 0xFFFF;
                int acount = buf.getShort(pos + 28) & 0xFFFF;
                int idIdx = buf.getShort(pos + 30) & 0xFFFF;
                int clsIdx = buf.getShort(pos + 32) & 0xFFFF;
                int styIdx = buf.getShort(pos + 34) & 0xFFFF;
                List<Attr> attrs = new ArrayList<>(acount);
                int ap = pos + 16 + astart;
                for (int i = 0; i < acount; i++) {
                    Attr a = new Attr();
                    a.ns = buf.getInt(ap);
                    a.name = buf.getInt(ap + 4);
                    a.rawVal = buf.getInt(ap + 8);
                    a.tvSize = buf.getShort(ap + 12);
                    a.res0 = buf.get(ap + 14);
                    a.dtype = buf.get(ap + 15);
                    a.data = buf.getInt(ap + 16);
                    attrs.add(a);
                    ap += asize;
                }
                Node node = new Node(line, comment, ns, name, attrs, idIdx, clsIdx, styIdx);
                if (!stack.isEmpty()) {
                    stack.get(stack.size() - 1).children.add(node);
                } else {
                    root = node;
                }
                stack.add(node);
            } else if (ctype == RES_XML_END_ELEMENT) {
                int line = buf.getInt(pos + 8);
                if (!stack.isEmpty()) {
                    Node n = stack.remove(stack.size() - 1);
                    n.endLine = line;
                }
            } else if (ctype == RES_XML_START_NAMESPACE) {
                prefix.add(slice(data, pos, csize));
            } else if (ctype == RES_XML_END_NAMESPACE) {
                suffix.add(slice(data, pos, csize));
            } else {
                byte[] raw = slice(data, pos, csize);
                if (!stack.isEmpty()) {
                    stack.get(stack.size() - 1).children.add(raw);
                } else {
                    suffix.add(raw);
                }
            }
            pos += csize;
        }
        return root;
    }

    private static byte[] slice(byte[] src, int off, int len) {
        byte[] out = new byte[len];
        System.arraycopy(src, off, out, 0, len);
        return out;
    }

    private static final class Attr {
        int ns, name, rawVal, data;
        short tvSize;
        byte res0, dtype;

        Attr cloneAttr() {
            Attr a = new Attr();
            a.ns = ns; a.name = name; a.rawVal = rawVal; a.tvSize = tvSize;
            a.res0 = res0; a.dtype = dtype; a.data = data;
            return a;
        }

        void writeTo(ByteBuffer bb) {
            bb.putInt(ns);
            bb.putInt(name);
            bb.putInt(rawVal);
            bb.putShort(tvSize);
            bb.put(res0);
            bb.put(dtype);
            bb.putInt(data);
        }
    }

    private static final class Node {
        int line, comment, ns, name, idIdx, clsIdx, styIdx, endLine;
        List<Attr> attrs;
        List<Object> children = new ArrayList<>();

        Node(int line, int comment, int ns, int name, List<Attr> attrs, int idIdx, int clsIdx, int styIdx) {
            this.line = line; this.comment = comment; this.ns = ns; this.name = name;
            this.attrs = attrs; this.idIdx = idIdx; this.clsIdx = clsIdx; this.styIdx = styIdx;
            this.endLine = line;
        }

        Attr findAttr(StringPool sp, String target) {
            for (Attr a : attrs) {
                if (target.equals(sp.get(a.name))) return a;
            }
            return null;
        }

        void setStrAttr(StringPool sp, String target, int strIdx) {
            Attr a = findAttr(sp, target);
            if (a != null) {
                a.rawVal = strIdx;
                a.dtype = TYPE_STRING;
                a.data = strIdx;
            }
        }

        void setBoolAttr(StringPool sp, String target, boolean val) {
            Attr a = findAttr(sp, target);
            if (a != null) {
                a.rawVal = -1;
                a.dtype = TYPE_INT_BOOLEAN;
                a.data = val ? -1 : 0;
            }
        }

        Node cloneNode() {
            List<Attr> ac = new ArrayList<>(attrs.size());
            for (Attr a : attrs) ac.add(a.cloneAttr());
            Node c = new Node(line, comment, ns, name, ac, idIdx, clsIdx, styIdx);
            c.endLine = endLine;
            for (Object ch : children) {
                if (ch instanceof Node) c.children.add(((Node) ch).cloneNode());
                else if (ch instanceof byte[]) c.children.add(((byte[]) ch).clone());
            }
            return c;
        }

        void writeTo(ByteArrayOutputStream out) throws IOException {
            int csize = 36 + attrs.size() * 20;
            ByteBuffer bb = ByteBuffer.allocate(csize).order(ByteOrder.LITTLE_ENDIAN);
            bb.putShort((short) RES_XML_START_ELEMENT);
            bb.putShort((short) 16);
            bb.putInt(csize);
            bb.putInt(line);
            bb.putInt(comment);
            bb.putInt(ns);
            bb.putInt(name);
            bb.putShort((short) 20);
            bb.putShort((short) 20);
            bb.putShort((short) attrs.size());
            bb.putShort((short) idIdx);
            bb.putShort((short) clsIdx);
            bb.putShort((short) styIdx);
            for (Attr a : attrs) a.writeTo(bb);
            out.write(bb.array());

            for (Object ch : children) {
                if (ch instanceof Node) ((Node) ch).writeTo(out);
                else if (ch instanceof byte[]) out.write((byte[]) ch);
            }

            ByteBuffer end = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
            end.putShort((short) RES_XML_END_ELEMENT);
            end.putShort((short) 16);
            end.putInt(24);
            end.putInt(endLine != 0 ? endLine : line);
            end.putInt(-1);
            end.putInt(ns);
            end.putInt(name);
            out.write(end.array());
        }
    }

    private static final class StringPool {
        int flags;
        boolean isUtf8;
        List<String> strings = new ArrayList<>();
        int[] styleOffsets = new int[0];
        byte[] stylesRaw = new byte[0];

        static StringPool parse(byte[] data, int off, int size) {
            ByteBuffer buf = ByteBuffer.wrap(data, off, size).slice().order(ByteOrder.LITTLE_ENDIAN);
            StringPool sp = new StringPool();
            int hsize = buf.getShort(2) & 0xFFFF;
            int scount = buf.getInt(8);
            int stcount = buf.getInt(12);
            sp.flags = buf.getInt(16);
            sp.isUtf8 = (sp.flags & UTF8_FLAG) != 0;
            int sstart = buf.getInt(20);
            int ststart = buf.getInt(24);

            int[] offsets = new int[scount];
            for (int i = 0; i < scount; i++) offsets[i] = buf.getInt(hsize + i * 4);
            sp.styleOffsets = new int[stcount];
            for (int i = 0; i < stcount; i++) sp.styleOffsets[i] = buf.getInt(hsize + (scount + i) * 4);
            if (stcount > 0 && ststart > 0 && ststart < size) {
                sp.stylesRaw = slice(data, off + ststart, size - ststart);
            }

            for (int i = 0; i < scount; i++) {
                int p = off + sstart + offsets[i];
                if (sp.isUtf8) {
                    int[] r1 = decLen8(data, p);
                    int[] r2 = decLen8(data, r1[1]);
                    sp.strings.add(new String(data, r2[1], r2[0], StandardCharsets.UTF_8));
                } else {
                    int[] r1 = decLen16(data, p);
                    sp.strings.add(new String(data, r1[1], r1[0] * 2, StandardCharsets.UTF_16LE));
                }
            }
            return sp;
        }

        private static int[] decLen8(byte[] data, int pos) {
            int v = data[pos++] & 0xFF;
            if ((v & 0x80) != 0) {
                v = ((v & 0x7F) << 8) | (data[pos++] & 0xFF);
            }
            return new int[] { v, pos };
        }

        private static void encLen8(ByteArrayOutputStream out, int n) {
            if (n < 0x80) {
                out.write(n);
            } else {
                out.write(0x80 | (n >> 8));
                out.write(n & 0xFF);
            }
        }

        private static int[] decLen16(byte[] data, int pos) {
            int v = (data[pos] & 0xFF) | ((data[pos + 1] & 0xFF) << 8);
            pos += 2;
            if ((v & 0x8000) != 0) {
                int lo = (data[pos] & 0xFF) | ((data[pos + 1] & 0xFF) << 8);
                pos += 2;
                v = ((v & 0x7FFF) << 16) | lo;
            }
            return new int[] { v, pos };
        }

        private static void encLen16(ByteArrayOutputStream out, int n) {
            if (n < 0x8000) {
                out.write(n & 0xFF);
                out.write((n >> 8) & 0xFF);
            } else {
                int hi = 0x8000 | (n >> 16);
                out.write(hi & 0xFF);
                out.write((hi >> 8) & 0xFF);
                out.write(n & 0xFF);
                out.write((n >> 8) & 0xFF);
            }
        }

        String get(int idx) {
            return (idx >= 0 && idx < strings.size()) ? strings.get(idx) : "";
        }

        int ensure(String s) {
            int i = strings.indexOf(s);
            if (i >= 0) return i;
            strings.add(s);
            flags &= ~SORTED_FLAG;
            return strings.size() - 1;
        }

        byte[] encode() throws IOException {
            int scount = strings.size();
            int stcount = styleOffsets.length;
            int[] offsets = new int[scount];
            ByteArrayOutputStream blob = new ByteArrayOutputStream();
            for (int i = 0; i < scount; i++) {
                String s = strings.get(i);
                offsets[i] = blob.size();
                if (isUtf8) {
                    byte[] raw = s.getBytes(StandardCharsets.UTF_8);
                    encLen8(blob, s.length());
                    encLen8(blob, raw.length);
                    blob.write(raw);
                    blob.write(0);
                } else {
                    byte[] raw = s.getBytes(StandardCharsets.UTF_16LE);
                    encLen16(blob, raw.length / 2);
                    blob.write(raw);
                    blob.write(0);
                    blob.write(0);
                }
            }
            while ((blob.size() & 3) != 0) blob.write(0);
            byte[] blobBytes = blob.toByteArray();

            int hsize = 28;
            int sstart = hsize + (scount + stcount) * 4;
            int ststart = stcount > 0 ? (sstart + blobBytes.length) : 0;
            int csize = sstart + blobBytes.length + stylesRaw.length;

            ByteBuffer bb = ByteBuffer.allocate(csize).order(ByteOrder.LITTLE_ENDIAN);
            bb.putShort((short) RES_STRING_POOL_TYPE);
            bb.putShort((short) hsize);
            bb.putInt(csize);
            bb.putInt(scount);
            bb.putInt(stcount);
            bb.putInt(flags);
            bb.putInt(sstart);
            bb.putInt(ststart);
            for (int o : offsets) bb.putInt(o);
            for (int o : styleOffsets) bb.putInt(o);
            bb.put(blobBytes);
            bb.put(stylesRaw);
            return bb.array();
        }
    }
}
