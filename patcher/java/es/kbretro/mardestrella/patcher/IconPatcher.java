package es.kbretro.mardestrella.patcher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Cambia el icono del APK del juego: añade nuestros PNG y redirige hacia ellos
 * las entradas de resources.arsc. Los XML adaptables se conservan; se redirige
 * su capa foreground (opaca, así que tapa el fondo original).
 */
final class IconPatcher {
    private static final int ATTR_ICON = 0x01010002, ATTR_ROUND_ICON = 0x0101052c, ATTR_DRAWABLE = 0x01010199;
    private static final int TYPE_REFERENCE = 1, TYPE_STRING = 3;

    static final String FG = "res/mardestrella_icon_fg.png";
    static final String SQUARE = "res/mardestrella_icon_sq.png";
    static final String ROUND = "res/mardestrella_icon_rd.png";

    interface Zip { byte[] read(String name) throws IOException; }

    static final class Result {
        byte[] arsc;
        /** Entradas nuevas del ZIP -> nombre del asset del parcheador. */
        final Map<String, String> files = new LinkedHashMap<>();
    }

    private static ByteBuffer le(byte[] b) { return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); }
    private static int u16(ByteBuffer b, int o) { return b.getShort(o) & 0xFFFF; }

    /** Devuelve null si no se ha podido cambiar nada. */
    static Result patch(byte[] manifest, byte[] arsc, Zip zip) throws IOException {
        Result r = new Result();
        r.arsc = arsc.clone();
        int icon = xmlRef(manifest, "application", ATTR_ICON);
        int round = xmlRef(manifest, "application", ATTR_ROUND_ICON);
        if (icon != 0) apply(r, zip, icon, SQUARE, "mardestrella/icono_app_cuadrado.png");
        if (round != 0 && round != icon) apply(r, zip, round, ROUND, "mardestrella/icono_app_redondo.png");
        return r.files.isEmpty() ? null : r;
    }

    private static void apply(Result r, Zip zip, int id, String legacy, String asset) throws IOException {
        List<String> strings = globalStrings(r.arsc);
        int n = values(r.arsc, id).size();
        for (int i = 0; i < n; i++) {
            // Se relee en cada vuelta: al crecer la tabla de cadenas cambian las posiciones
            int[] v = values(r.arsc, id).get(i);
            int type = r.arsc[v[0]] & 0xFF;
            if (type == TYPE_REFERENCE) {
                if (v[1] != id) apply(r, zip, v[1], legacy, asset);
            } else if (type == TYPE_STRING) {
                String path = strings.get(v[1]);
                if (path.endsWith(".xml")) {
                    byte[] xml = zip.read(path);
                    if (xml == null) continue;
                    int fg = xmlRef(xml, "foreground", ATTR_DRAWABLE);
                    if (fg != 0) redirect(r, fg, FG, "mardestrella/icono_app_fg.png");
                } else {
                    redirectValue(r, v[0], legacy, asset);
                }
            }
        }
    }

    /** Apunta todas las configuraciones de un recurso a un archivo nuestro. */
    private static void redirect(Result r, int id, String file, String asset) {
        int n = values(r.arsc, id).size();
        for (int i = 0; i < n; i++) {
            int[] v = values(r.arsc, id).get(i);
            int type = r.arsc[v[0]] & 0xFF;
            // cadena (ruta), referencia o color
            if (type == TYPE_REFERENCE && v[1] != id) redirect(r, v[1], file, asset);
            else redirectValue(r, v[0], file, asset);
        }
    }

    /** typeOff: posición del byte dataType de un Res_value. */
    private static void redirectValue(Result r, int typeOff, String file, String asset) {
        int index = globalStrings(r.arsc).indexOf(file);
        if (index < 0) {
            index = le(r.arsc).getInt(12 + 8);
            int before = r.arsc.length;
            r.arsc = appendString(r.arsc, file);
            // La tabla de cadenas va antes de los paquetes: todo lo posterior se desplaza
            typeOff += r.arsc.length - before;
        }
        r.arsc[typeOff] = TYPE_STRING;
        le(r.arsc).putInt(typeOff + 1, index);
        r.files.put(file, asset);
    }

    /** { posición del byte dataType, dato } por cada configuración del recurso. */
    private static List<int[]> values(byte[] arsc, int id) {
        List<int[]> out = new ArrayList<>();
        ByteBuffer b = le(arsc);
        int pkgId = id >>> 24, typeId = (id >>> 16) & 0xFF, entry = id & 0xFFFF;
        for (int p = u16(b, 2); p + 8 <= arsc.length; p += b.getInt(p + 4)) {
            if (u16(b, p) != 0x0200 || b.getInt(p + 8) != pkgId) continue;
            for (int c = p + u16(b, p + 2); c < p + b.getInt(p + 4); c += b.getInt(c + 4)) {
                if (u16(b, c) != 0x0201 || (arsc[c + 8] & 0xFF) != typeId) continue;
                int flags = arsc[c + 9] & 0xFF, count = b.getInt(c + 12);
                int start = b.getInt(c + 16), table = c + u16(b, c + 2), off = -1;
                if ((flags & 1) != 0) {          // sparse
                    for (int i = 0; i < count; i++)
                        if (u16(b, table + i * 4) == entry) off = u16(b, table + i * 4 + 2) * 4;
                } else if (entry < count) {
                    if ((flags & 2) != 0) {      // offset16
                        int o = u16(b, table + entry * 2);
                        if (o != 0xFFFF) off = o * 4;
                    } else off = b.getInt(table + entry * 4);
                }
                if (off < 0) continue;
                int e = c + start + off, ef = u16(b, e + 2);
                if ((ef & 0x0008) != 0) {        // compacta: el tipo va en los flags
                    // Formato no reescribible aquí
                    continue;
                }
                if ((ef & 0x0001) != 0) continue; // compleja
                int v = e + u16(b, e);
                out.add(new int[] { v + 3, b.getInt(v + 4) });
            }
        }
        return out;
    }

    private static List<String> globalStrings(byte[] arsc) {
        ByteBuffer b = le(arsc);
        return pool(b, 12);
    }

    private static List<String> pool(ByteBuffer b, int p) {
        int count = b.getInt(p + 8), start = p + b.getInt(p + 20);
        boolean utf8 = (b.getInt(p + 16) & 0x100) != 0;
        List<String> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int o = start + b.getInt(p + u16(b, p + 2) + i * 4);
            if (utf8) {
                o += (b.get(o) & 0x80) != 0 ? 2 : 1;           // longitud UTF-16
                int len = b.get(o++) & 0xFF;
                if ((len & 0x80) != 0) len = ((len & 0x7F) << 8) | (b.get(o++) & 0xFF);
                out.add(new String(b.array(), o, len, StandardCharsets.UTF_8));
            } else {
                int len = u16(b, o);
                o += 2;
                if ((len & 0x8000) != 0) { len = ((len & 0x7FFF) << 16) | u16(b, o); o += 2; }
                out.add(new String(b.array(), o, len * 2, StandardCharsets.UTF_16LE));
            }
        }
        return out;
    }

    /** Añade una cadena ASCII corta al final de la tabla global. */
    private static byte[] appendString(byte[] arsc, String s) {
        ByteBuffer b = le(arsc);
        int p = 12, header = u16(b, p + 2), size = b.getInt(p + 4);
        int count = b.getInt(p + 8), styles = b.getInt(p + 12), flags = b.getInt(p + 16);
        int strStart = b.getInt(p + 20), styStart = b.getInt(p + 24);
        int strEnd = styles > 0 ? styStart : size;

        ByteArrayOutputStream str = new ByteArrayOutputStream();
        str.write(arsc, p + strStart, strEnd - strStart);
        int newOffset = str.size();
        if ((flags & 0x100) != 0) {
            str.write(s.length());
            str.write(s.length());
            byte[] raw = s.getBytes(StandardCharsets.UTF_8);
            str.write(raw, 0, raw.length);
            str.write(0);
        } else {
            str.write(s.length());
            str.write(0);
            byte[] raw = s.getBytes(StandardCharsets.UTF_16LE);
            str.write(raw, 0, raw.length);
            str.write(0);
            str.write(0);
        }
        while (str.size() % 4 != 0) str.write(0);

        int newStrStart = strStart + 4;
        int newStyStart = styles > 0 ? newStrStart + str.size() : 0;
        int styleBytes = styles > 0 ? size - styStart : 0;
        int newSize = newStrStart + str.size() + styleBytes;
        ByteBuffer out = ByteBuffer.allocate(arsc.length - size + newSize).order(ByteOrder.LITTLE_ENDIAN);
        out.put(arsc, 0, p + header);
        out.put(arsc, p + header, count * 4);
        out.putInt(newOffset);
        out.put(arsc, p + header + count * 4, strStart - header - count * 4);
        out.put(str.toByteArray());
        if (styles > 0) out.put(arsc, p + styStart, styleBytes);
        out.put(arsc, p + size, arsc.length - p - size);
        out.putInt(4, out.capacity());
        out.putInt(p + 4, newSize);
        out.putInt(p + 8, count + 1);
        out.putInt(p + 16, flags & ~1);
        out.putInt(p + 20, newStrStart);
        out.putInt(p + 24, newStyStart);
        return out.array();
    }

    /** Referencia (@id) de un atributo en un XML binario; 0 si no está. */
    private static int xmlRef(byte[] xml, String tag, int attrId) {
        ByteBuffer b = le(xml);
        List<String> strings = null;
        int[] map = new int[0];
        for (int c = 8; c + 8 <= xml.length; c += b.getInt(c + 4)) {
            int type = u16(b, c);
            if (type == 0x0001) strings = pool(b, c);
            else if (type == 0x0180) {
                map = new int[(b.getInt(c + 4) - 8) / 4];
                for (int i = 0; i < map.length; i++) map[i] = b.getInt(c + 8 + i * 4);
            } else if (type == 0x0102 && strings != null && tag.equals(strings.get(b.getInt(c + 20)))) {
                int ext = c + 16, at = ext + u16(b, ext + 8), n = u16(b, ext + 12);
                for (int i = 0; i < n; i++, at += u16(b, ext + 10)) {
                    int name = b.getInt(at + 4);
                    if (name < map.length && map[name] == attrId && (xml[at + 15] & 0xFF) == TYPE_REFERENCE)
                        return b.getInt(at + 16);
                }
            }
        }
        return 0;
    }
}
