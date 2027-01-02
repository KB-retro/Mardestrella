package es.kbretro.mardestrella.patcher;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** Streaming pure-Java raw-ZIP APK patcher with mod cleaner, BYO WEM->Ogg extraction, 16 KB ELF alignment, and ZIP64 support. */
public final class ApkZipPatcher {
    private static final int SIG_LFH = 0x04034B50;
    private static final int SIG_CDH = 0x02014B50;
    private static final int SIG_EOCD = 0x06054B50;
    private static final int SIG_Z64_EOCD = 0x06064B50;
    private static final int SIG_Z64_LOC = 0x07064B50;
    private static final int BUF_SIZE = 4 * 1024 * 1024;
    private static final int PAGE_ALIGN_SO = 16384;
    private static final int ALIGN_STORED = 4;
    private static final long U32_MAX = 0xFFFFFFFFL;

    private static final byte[] MARDESTRELLA_MARKER =
            "Les/kbretro/mardestrella/LanzadorActivity;".getBytes(StandardCharsets.UTF_8);

    private static final String[] MOD_ASSET_PREFIXES = {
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
    };

    private static final String[] MOD_LIB_PREFIXES = {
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
    };

    private static final String WEM_BASE = "assets/Audio/GeneratedSoundBanks/Android/Media/";
    private static final String[] TITLE_WEM_CANDIDATES = {
        WEM_BASE + "367955830.wem",  // SolsticeWarriors_136_Loop.wav (76.8s iconic looping melody)
        WEM_BASE + "621347577.wem",  // Mooncradle_Loop_137.wav (54.3s seamless melody loop)
        WEM_BASE + "274910670.wem",  // Mooncradle_Night_137_Loop.wav
        WEM_BASE + "335891296.wem",  // SolsticeShrine_120_Day.wav
        WEM_BASE + "70369920.wem",   // SoS-Title Screen 140 1barIntro 4.wav
    };
    private static final String MOON_WEM_PATH = WEM_BASE + "621347577.wem";
    private static final String[][] BGM_TRACKS = {
        { WEM_BASE + "367955830.wem", "bgm_title.ogg",      "Solsticio" },  // SolsticeWarriors_136_Loop
        { WEM_BASE + "621347577.wem", "bgm_title_moon.ogg", "Luna" },       // Mooncradle_Loop_137
        { WEM_BASE + "925385140.wem", "bgm_coral.ogg",      "Coral" },      // Coral Cascades - Day SNES
        { WEM_BASE + "290842287.wem", "bgm_brisk.ogg",      "Brisk" },      // Brisk_DAY_138_68
        { WEM_BASE + "156601329.wem", "bgm_serai.ogg",      "Seraï" },      // Serai's theme SNES Loop
    };

    public interface ProgressListener {
        void onProgress(String stage, int percent);
    }

    public interface PayloadSource {
        byte[] readBytes(String name) throws IOException;
        List<String> listAssetFiles() throws IOException;
    }

    public static final class PatchReport {
        public final int removedModFiles;
        public final int removedManifestMods;
        public final boolean bgmExtracted;
        public final String bgmSummary;

        PatchReport(int removedModFiles, int removedManifestMods, boolean bgmExtracted, String bgmSummary) {
            this.removedModFiles = removedModFiles;
            this.removedManifestMods = removedManifestMods;
            this.bgmExtracted = bgmExtracted;
            this.bgmSummary = bgmSummary;
        }
    }

    private static final class Entry {
        String name;
        byte[] nameRaw;
        int verMade, verNeed, flags, method, mtime, mdate;
        int crc, iattr, eattr;
        long csize, usize, lfhOff;
    }

    private ApkZipPatcher() {}

    public static PatchReport patch(File inputApk, File outputAlignedApk, PayloadSource payload, ProgressListener progress)
            throws IOException {
        try (RandomAccessFile rafIn = new RandomAccessFile(inputApk, "r");
             FileChannel chIn = rafIn.getChannel();
             RandomAccessFile rafOut = new RandomAccessFile(outputAlignedApk, "rw");
             FileChannel chOut = rafOut.getChannel()) {
            rafOut.setLength(0);
            return patch(chIn, chOut, payload, progress);
        }
    }

    public static PatchReport patch(FileChannel chIn, FileChannel chOut, PayloadSource payload, ProgressListener progress)
            throws IOException {
        if (progress != null) progress.onProgress("Leyendo APK original…", 2);
        long[] cdInfo = findEocd(chIn);
        List<Entry> entries = readCdEntries(chIn, cdInfo[0], (int) cdInfo[1]);

        int maxDex = 1;
        Entry maxDexEntry = null;
        Entry manifestEntry = null;
        Map<String, Entry> entryMap = new HashMap<>(entries.size());
        long totalBytes = 0;
        Pattern dexPat = Pattern.compile("^classes(\\d*)\\.dex$");
        for (Entry e : entries) {
            entryMap.put(e.name, e);
            Matcher m = dexPat.matcher(e.name);
            if (m.matches()) {
                String num = m.group(1);
                int idx = (num == null || num.isEmpty()) ? 1 : Integer.parseInt(num);
                if (idx >= maxDex) {
                    maxDex = idx;
                    maxDexEntry = e;
                }
            }
            if ("AndroidManifest.xml".equals(e.name)) {
                manifestEntry = e;
            } else if (!isOldSig(e.name) && !isThirdPartyModFile(e.name)) {
                totalBytes += Math.max(0, e.csize);
            }
        }
        if (manifestEntry == null) {
            boolean esSplit = entryMap.containsKey("base.apk");
            if (!esSplit) {
                for (String n : entryMap.keySet()) {
                    if (n.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                        esSplit = true;
                        break;
                    }
                }
            }
            if (esSplit) {
                throw new IOException("Este archivo es un paquete dividido (.apks/.xapk). Selecciona un APK completo único ARM64 de Sea of Stars.");
            }
            throw new IOException("No se encontró AndroidManifest.xml en el APK");
        }

        // Idempotent re-patching: replace existing Mardestrella DEX slot if present
        String nextDexName = "classes" + (maxDex + 1) + ".dex";
        if (maxDexEntry != null && maxDexEntry.usize < 8_000_000L) {
            try {
                byte[] dexBytes = readEntryBytes(chIn, maxDexEntry);
                if (containsBytes(dexBytes, MARDESTRELLA_MARKER)) {
                    nextDexName = maxDexEntry.name;
                }
            } catch (Throwable ignored) {}
        }

        List<Entry> outCd = new ArrayList<>(entries.size() + 32);
        ByteBuffer copyBuf = ByteBuffer.allocateDirect(BUF_SIZE);
        long copiedBytes = 0;
        int lastPct = 2;
        int removedModFiles = 0;

        // Icono propio; si algo falla se conserva el original del juego
        IconPatcher.Result icons = null;
        try {
            Entry arsc = entryMap.get("resources.arsc");
            if (arsc != null) {
                icons = IconPatcher.patch(readEntryBytes(chIn, manifestEntry), readEntryBytes(chIn, arsc), n -> {
                    Entry x = entryMap.get(n);
                    return x == null ? null : readEntryBytes(chIn, x);
                });
            }
        } catch (Throwable t) {
            icons = null;
        }

        for (Entry e : entries) {
            String name = e.name;
            if (icons != null && ("resources.arsc".equals(name) || icons.files.containsKey(name))) {
                continue;
            }
            if (isOldSig(name)
                    || "AndroidManifest.xml".equals(name)
                    || name.equals(nextDexName)
                    || "lib/arm64-v8a/libmardestrella.so".equals(name)
                    || name.startsWith("assets/mardestrella/")) {
                continue;
            }
            if (isThirdPartyModFile(name)) {
                removedModFiles++;
                continue;
            }
            Entry out = copyEntryRaw(chIn, chOut, e, copyBuf);
            outCd.add(out);
            copiedBytes += Math.max(0, e.csize);
            if (progress != null && totalBytes > 0) {
                int pct = 5 + (int) ((copiedBytes * 76L) / totalBytes);
                if (pct > lastPct) {
                    lastPct = pct;
                    progress.onProgress("Limpiando mods y empaquetando juego…", Math.min(81, pct));
                }
            }
        }

        if (progress != null) progress.onProgress("Parcheando manifiesto e inyectando mod…", 83);

        byte[] origManifest = readEntryBytes(chIn, manifestEntry);
        ManifestPatcher.Result mRes = ManifestPatcher.patchWithReport(origManifest);
        outCd.add(writeNewEntry(chOut, "AndroidManifest.xml", mRes.bytes, true));

        if (icons != null) {
            // resources.arsc debe ir sin comprimir y alineado (Android 11+)
            outCd.add(writeNewEntry(chOut, "resources.arsc", icons.arsc, false));
            for (Map.Entry<String, String> f : icons.files.entrySet()) {
                outCd.add(writeNewEntry(chOut, f.getKey(), payload.readBytes(f.getValue()), false));
            }
        }

        outCd.add(writeNewEntry(chOut, nextDexName, payload.readBytes("classes5.dex"), true));
        outCd.add(writeNewEntry(chOut, "lib/arm64-v8a/libmardestrella.so", payload.readBytes("libmardestrella.so"), false));

        List<String> assets = payload.listAssetFiles();
        for (int i = 0; i < assets.size(); i++) {
            String fn = assets.get(i);
            if ("icono_app_fg.png".equals(fn)
                    || "icono_app_cuadrado.png".equals(fn)
                    || "icono_app_redondo.png".equals(fn)) {
                continue; // ya inyectados en res/mardestrella_icon_*.png por IconPatcher
            }
            byte[] data = payload.readBytes("mardestrella/" + fn);
            String low = fn.toLowerCase(Locale.ROOT);
            boolean store = low.endsWith(".mp4") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png") || low.endsWith(".ogg");
            outCd.add(writeNewEntry(chOut, "assets/mardestrella/" + fn, data, !store));
        }

        // BYO launcher music extraction (5 looping Wwise .wem -> Ogg Vorbis STORED)
        boolean bgmExtracted = false;
        String bgmSummary = "no encontrada en el APK";
        if (progress != null) progress.onProgress("Extrayendo pistas de música (BYO)…", 86);
        try {
            byte[] codebooks = payload.readBytes("packed_codebooks_aoTuV_603.bin");
            List<String> extractedNames = new ArrayList<>();
            boolean hasPrimary = false;
            for (String[] tr : BGM_TRACKS) {
                Entry we = entryMap.get(tr[0]);
                if (we == null) continue;
                try {
                    byte[] wem = readEntryBytes(chIn, we);
                    byte[] ogg = WemToOgg.convert(wem, codebooks);
                    outCd.add(writeNewEntry(chOut, "assets/mardestrella/" + tr[1], ogg, false));
                    extractedNames.add(tr[2]);
                    bgmExtracted = true;
                    if ("bgm_title.ogg".equals(tr[1])) hasPrimary = true;
                } catch (Throwable ignored) {}
            }
            if (!hasPrimary) {
                for (String cand : TITLE_WEM_CANDIDATES) {
                    Entry we = entryMap.get(cand);
                    if (we == null) continue;
                    try {
                        byte[] wem = readEntryBytes(chIn, we);
                        byte[] ogg = WemToOgg.convert(wem, codebooks);
                        outCd.add(writeNewEntry(chOut, "assets/mardestrella/bgm_title.ogg", ogg, false));
                        extractedNames.add(0, cand.substring(cand.lastIndexOf('/') + 1));
                        bgmExtracted = true;
                        break;
                    } catch (Throwable ignored) {}
                }
            }
            if (!extractedNames.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                sb.append(extractedNames.size()).append(extractedNames.size() == 1 ? " pista (" : " pistas (");
                for (int i = 0; i < extractedNames.size(); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(extractedNames.get(i));
                }
                sb.append(')');
                bgmSummary = sb.toString();
            }
        } catch (Throwable t) {
            bgmSummary = "omitida (" + t.getMessage() + ")";
        }

        finalizeZip(chOut, outCd);
        if (progress != null) progress.onProgress("APK alineado (16 KB) listo para firmar…", 89);
        return new PatchReport(removedModFiles, mRes.totalCleaned(), bgmExtracted, bgmSummary);
    }

    private static boolean isThirdPartyModFile(String name) {
        String low = name.toLowerCase(Locale.ROOT);
        for (String p : MOD_ASSET_PREFIXES) {
            if (low.startsWith(p)) return true;
        }
        for (String p : MOD_LIB_PREFIXES) {
            if (low.startsWith(p) && low.endsWith(".so")) return true;
        }
        return false;
    }

    private static boolean containsBytes(byte[] haystack, byte[] needle) {
        if (needle.length == 0 || haystack.length < needle.length) return false;
        int limit = haystack.length - needle.length;
        byte first = needle[0];
        for (int i = 0; i <= limit; i++) {
            if (haystack[i] != first) continue;
            boolean ok = true;
            for (int j = 1; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    ok = false;
                    break;
                }
            }
            if (ok) return true;
        }
        return false;
    }

    private static boolean isOldSig(String name) {
        String u = name.toUpperCase(Locale.ROOT);
        if (!u.startsWith("META-INF/")) return false;
        String base = u.substring("META-INF/".length());
        if (base.contains("/")) return false;
        return base.equals("MANIFEST.MF")
                || base.endsWith(".SF")
                || base.endsWith(".RSA")
                || base.endsWith(".DSA")
                || base.endsWith(".EC");
    }

    private static int alignmentFor(String name, int method) {
        if (method != 0) return 0;
        if (name.startsWith("lib/") && name.endsWith(".so")) return PAGE_ALIGN_SO;
        return ALIGN_STORED;
    }

    private static byte[] buildAlignedExtra(long baseDataStart, long usize, long csize, boolean needZ64, int align) {
        int z64Len = needZ64 ? 20 : 0; // HH(4) + Q(8) + Q(8)
        int pad = 0;
        if (align > 1) {
            long cur = baseDataStart + z64Len;
            int rem = (int) (cur % align);
            if (rem != 0) pad = align - rem;
        }
        ByteBuffer bb = ByteBuffer.allocate(z64Len + pad).order(ByteOrder.LITTLE_ENDIAN);
        if (needZ64) {
            bb.putShort((short) 0x0001);
            bb.putShort((short) 16);
            bb.putLong(usize);
            bb.putLong(csize);
        }
        return bb.array();
    }

    private static Entry copyEntryRaw(FileChannel chIn, FileChannel chOut, Entry e, ByteBuffer buf) throws IOException {
        ByteBuffer lfhIn = readFullyAt(chIn, e.lfhOff, 30);
        lfhIn.order(ByteOrder.LITTLE_ENDIAN);
        if (lfhIn.getInt(0) != SIG_LFH) {
            throw new IOException("LFH inválido para " + e.name);
        }
        int fnLen = lfhIn.getShort(26) & 0xFFFF;
        int exLen = lfhIn.getShort(28) & 0xFFFF;
        byte[] fnBytes = new byte[fnLen];
        readFullyAt(chIn, e.lfhOff + 30, fnLen).get(fnBytes);
        long srcDataOff = e.lfhOff + 30L + fnLen + exLen;

        long newOff = chOut.position();
        int outFlags = e.flags & ~0x0008;
        boolean needZ64 = e.csize >= U32_MAX || e.usize >= U32_MAX || newOff >= U32_MAX;
        int outVer = Math.max(e.verNeed, needZ64 ? 45 : 20);
        int align = alignmentFor(e.name, e.method);
        byte[] lfhExtra = buildAlignedExtra(newOff + 30L + fnBytes.length, e.usize, e.csize, needZ64, align);

        ByteBuffer lfhOut = ByteBuffer.allocate(30 + fnBytes.length + lfhExtra.length).order(ByteOrder.LITTLE_ENDIAN);
        lfhOut.putInt(SIG_LFH);
        lfhOut.putShort((short) outVer);
        lfhOut.putShort((short) outFlags);
        lfhOut.putShort((short) e.method);
        lfhOut.putShort((short) e.mtime);
        lfhOut.putShort((short) e.mdate);
        lfhOut.putInt(e.crc);
        lfhOut.putInt(needZ64 ? -1 : (int) e.csize);
        lfhOut.putInt(needZ64 ? -1 : (int) e.usize);
        lfhOut.putShort((short) fnBytes.length);
        lfhOut.putShort((short) lfhExtra.length);
        lfhOut.put(fnBytes);
        lfhOut.put(lfhExtra);
        lfhOut.flip();
        writeAll(chOut, lfhOut);

        long rem = e.csize;
        long pos = srcDataOff;
        while (rem > 0) {
            buf.clear();
            if (rem < buf.limit()) buf.limit((int) rem);
            int n = chIn.read(buf, pos);
            if (n <= 0) throw new IOException("EOF inesperado copiando " + e.name);
            buf.flip();
            writeAll(chOut, buf);
            pos += n;
            rem -= n;
        }

        Entry out = new Entry();
        out.name = e.name;
        out.nameRaw = fnBytes;
        out.verMade = Math.max(e.verMade, outVer);
        out.verNeed = outVer;
        out.flags = outFlags;
        out.method = e.method;
        out.mtime = e.mtime;
        out.mdate = e.mdate;
        out.crc = e.crc;
        out.csize = e.csize;
        out.usize = e.usize;
        out.iattr = e.iattr;
        out.eattr = e.eattr;
        out.lfhOff = newOff;
        return out;
    }

    private static Entry writeNewEntry(FileChannel chOut, String name, byte[] data, boolean compress) throws IOException {
        byte[] nameRaw = name.getBytes(StandardCharsets.UTF_8);
        CRC32 crc = new CRC32();
        crc.update(data);
        int crcVal = (int) crc.getValue();
        long usize = data.length;
        byte[] payload;
        int method;
        if (compress) {
            payload = deflateRaw(data);
            method = 8;
        } else {
            payload = data;
            method = 0;
        }
        long csize = payload.length;
        long newOff = chOut.position();
        boolean needZ64 = newOff >= U32_MAX || csize >= U32_MAX || usize >= U32_MAX;
        int outVer = needZ64 ? 45 : 20;
        int align = alignmentFor(name, method);
        byte[] lfhExtra = buildAlignedExtra(newOff + 30L + nameRaw.length, usize, csize, needZ64, align);

        ByteBuffer lfhOut = ByteBuffer.allocate(30 + nameRaw.length + lfhExtra.length).order(ByteOrder.LITTLE_ENDIAN);
        lfhOut.putInt(SIG_LFH);
        lfhOut.putShort((short) outVer);
        lfhOut.putShort((short) 0);
        lfhOut.putShort((short) method);
        lfhOut.putShort((short) 0);
        lfhOut.putShort((short) 0x5421);
        lfhOut.putInt(crcVal);
        lfhOut.putInt(needZ64 ? -1 : (int) csize);
        lfhOut.putInt(needZ64 ? -1 : (int) usize);
        lfhOut.putShort((short) nameRaw.length);
        lfhOut.putShort((short) lfhExtra.length);
        lfhOut.put(nameRaw);
        lfhOut.put(lfhExtra);
        lfhOut.flip();
        writeAll(chOut, lfhOut);
        writeAll(chOut, ByteBuffer.wrap(payload));

        Entry e = new Entry();
        e.name = name;
        e.nameRaw = nameRaw;
        e.verMade = outVer;
        e.verNeed = outVer;
        e.flags = 0;
        e.method = method;
        e.mtime = 0;
        e.mdate = 0x5421;
        e.crc = crcVal;
        e.csize = csize;
        e.usize = usize;
        e.lfhOff = newOff;
        return e;
    }

    private static void finalizeZip(FileChannel chOut, List<Entry> cd) throws IOException {
        long cdOff = chOut.position();
        ByteArrayOutputStream cdStream = new ByteArrayOutputStream(cd.size() * 96);
        for (Entry e : cd) {
            boolean zU = e.usize >= U32_MAX;
            boolean zC = e.csize >= U32_MAX;
            boolean zO = e.lfhOff >= U32_MAX;
            int zCount = (zU ? 1 : 0) + (zC ? 1 : 0) + (zO ? 1 : 0);
            int exLen = zCount > 0 ? (4 + zCount * 8) : 0;

            ByteBuffer bb = ByteBuffer.allocate(46 + e.nameRaw.length + exLen).order(ByteOrder.LITTLE_ENDIAN);
            bb.putInt(SIG_CDH);
            bb.putShort((short) e.verMade);
            bb.putShort((short) e.verNeed);
            bb.putShort((short) e.flags);
            bb.putShort((short) e.method);
            bb.putShort((short) e.mtime);
            bb.putShort((short) e.mdate);
            bb.putInt(e.crc);
            bb.putInt(zC ? -1 : (int) e.csize);
            bb.putInt(zU ? -1 : (int) e.usize);
            bb.putShort((short) e.nameRaw.length);
            bb.putShort((short) exLen);
            bb.putShort((short) 0);
            bb.putShort((short) 0);
            bb.putShort((short) e.iattr);
            bb.putInt(e.eattr);
            bb.putInt(zO ? -1 : (int) e.lfhOff);
            bb.put(e.nameRaw);
            if (zCount > 0) {
                bb.putShort((short) 0x0001);
                bb.putShort((short) (zCount * 8));
                if (zU) bb.putLong(e.usize);
                if (zC) bb.putLong(e.csize);
                if (zO) bb.putLong(e.lfhOff);
            }
            cdStream.write(bb.array());
        }
        byte[] cdBytes = cdStream.toByteArray();
        writeAll(chOut, ByteBuffer.wrap(cdBytes));

        long cdSize = cdBytes.length;
        int total = cd.size();
        if (cdOff >= U32_MAX || cdSize >= U32_MAX || total >= 0xFFFF) {
            long z64Off = chOut.position();
            ByteBuffer z64 = ByteBuffer.allocate(56 + 20 + 22).order(ByteOrder.LITTLE_ENDIAN);
            z64.putInt(SIG_Z64_EOCD);
            z64.putLong(44);
            z64.putShort((short) 45);
            z64.putShort((short) 45);
            z64.putInt(0);
            z64.putInt(0);
            z64.putLong(total);
            z64.putLong(total);
            z64.putLong(cdSize);
            z64.putLong(cdOff);

            z64.putInt(SIG_Z64_LOC);
            z64.putInt(0);
            z64.putLong(z64Off);
            z64.putInt(1);

            z64.putInt(SIG_EOCD);
            z64.putShort((short) 0);
            z64.putShort((short) 0);
            z64.putShort((short) 0xFFFF);
            z64.putShort((short) 0xFFFF);
            z64.putInt(-1);
            z64.putInt(-1);
            z64.putShort((short) 0);
            z64.flip();
            writeAll(chOut, z64);
        } else {
            ByteBuffer eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN);
            eocd.putInt(SIG_EOCD);
            eocd.putShort((short) 0);
            eocd.putShort((short) 0);
            eocd.putShort((short) total);
            eocd.putShort((short) total);
            eocd.putInt((int) cdSize);
            eocd.putInt((int) cdOff);
            eocd.putShort((short) 0);
            eocd.flip();
            writeAll(chOut, eocd);
        }
    }

    private static long[] findEocd(FileChannel ch) throws IOException {
        long size = ch.size();
        int tailLen = (int) Math.min(size, 65557L);
        ByteBuffer tail = readFullyAt(ch, size - tailLen, tailLen);
        tail.order(ByteOrder.LITTLE_ENDIAN);
        int pos = -1;
        for (int i = tailLen - 22; i >= 0; i--) {
            if (tail.getInt(i) == SIG_EOCD) {
                pos = i;
                break;
            }
        }
        if (pos < 0) throw new IOException("No se encontró EOCD en el APK");
        long total = tail.getShort(pos + 10) & 0xFFFFL;
        long cdOff = tail.getInt(pos + 16) & 0xFFFFFFFFL;
        if (cdOff == U32_MAX || total == 0xFFFFL) {
            long eocdOff = size - tailLen + pos;
            ByteBuffer loc = readFullyAt(ch, eocdOff - 20, 20);
            loc.order(ByteOrder.LITTLE_ENDIAN);
            if (loc.getInt(0) != SIG_Z64_LOC) throw new IOException("Falta ZIP64 locator");
            long z64Off = loc.getLong(8);
            ByteBuffer z64 = readFullyAt(ch, z64Off, 56);
            z64.order(ByteOrder.LITTLE_ENDIAN);
            if (z64.getInt(0) != SIG_Z64_EOCD) throw new IOException("ZIP64 EOCD inválido");
            total = z64.getLong(32);
            cdOff = z64.getLong(48);
        }
        return new long[] { cdOff, total };
    }

    private static List<Entry> readCdEntries(FileChannel ch, long cdOff, int count) throws IOException {
        List<Entry> list = new ArrayList<>(count);
        long pos = cdOff;
        for (int i = 0; i < count; i++) {
            ByteBuffer b = readFullyAt(ch, pos, 46);
            b.order(ByteOrder.LITTLE_ENDIAN);
            if (b.getInt(0) != SIG_CDH) throw new IOException("CDH inválido en entrada " + i);
            Entry e = new Entry();
            e.verMade = b.getShort(4) & 0xFFFF;
            e.verNeed = b.getShort(6) & 0xFFFF;
            e.flags = b.getShort(8) & 0xFFFF;
            e.method = b.getShort(10) & 0xFFFF;
            e.mtime = b.getShort(12) & 0xFFFF;
            e.mdate = b.getShort(14) & 0xFFFF;
            e.crc = b.getInt(16);
            e.csize = b.getInt(20) & 0xFFFFFFFFL;
            e.usize = b.getInt(24) & 0xFFFFFFFFL;
            int fnLen = b.getShort(28) & 0xFFFF;
            int exLen = b.getShort(30) & 0xFFFF;
            int cmLen = b.getShort(32) & 0xFFFF;
            e.iattr = b.getShort(36) & 0xFFFF;
            e.eattr = b.getInt(38);
            e.lfhOff = b.getInt(42) & 0xFFFFFFFFL;
            pos += 46;

            byte[] fn = new byte[fnLen];
            readFullyAt(ch, pos, fnLen).get(fn);
            e.nameRaw = fn;
            e.name = new String(fn, StandardCharsets.UTF_8);
            pos += fnLen;

            if (exLen > 0) {
                ByteBuffer ex = readFullyAt(ch, pos, exLen);
                ex.order(ByteOrder.LITTLE_ENDIAN);
                int p = 0;
                while (p + 4 <= exLen) {
                    int id = ex.getShort(p) & 0xFFFF;
                    int sz = ex.getShort(p + 2) & 0xFFFF;
                    p += 4;
                    if (id == 0x0001) {
                        int ep = p;
                        if (e.usize == U32_MAX && ep + 8 <= p + sz) { e.usize = ex.getLong(ep); ep += 8; }
                        if (e.csize == U32_MAX && ep + 8 <= p + sz) { e.csize = ex.getLong(ep); ep += 8; }
                        if (e.lfhOff == U32_MAX && ep + 8 <= p + sz) { e.lfhOff = ex.getLong(ep); ep += 8; }
                    }
                    p += sz;
                }
            }
            pos += exLen + cmLen;
            list.add(e);
        }
        return list;
    }

    private static byte[] readEntryBytes(FileChannel ch, Entry e) throws IOException {
        ByteBuffer lfh = readFullyAt(ch, e.lfhOff, 30);
        lfh.order(ByteOrder.LITTLE_ENDIAN);
        int method = lfh.getShort(8) & 0xFFFF;
        int fnLen = lfh.getShort(26) & 0xFFFF;
        int exLen = lfh.getShort(28) & 0xFFFF;
        byte[] raw = new byte[(int) e.csize];
        readFullyAt(ch, e.lfhOff + 30L + fnLen + exLen, raw.length).get(raw);
        if (method == 0) return raw;
        if (method == 8) return inflateRaw(raw, (int) e.usize);
        throw new IOException("Método ZIP no soportado: " + method);
    }

    private static byte[] deflateRaw(byte[] data) {
        Deflater d = new Deflater(6, true);
        d.setInput(data);
        d.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
        byte[] buf = new byte[16384];
        while (!d.finished()) {
            int n = d.deflate(buf);
            out.write(buf, 0, n);
        }
        d.end();
        return out.toByteArray();
    }

    private static byte[] inflateRaw(byte[] data, int expected) throws IOException {
        Inflater inf = new Inflater(true);
        inf.setInput(data);
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, expected));
        byte[] buf = new byte[16384];
        try {
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0) {
                    if (inf.needsInput() || inf.needsDictionary()) break;
                } else {
                    out.write(buf, 0, n);
                }
            }
        } catch (DataFormatException e) {
            throw new IOException("Error descomprimiendo entrada ZIP", e);
        } finally {
            inf.end();
        }
        return out.toByteArray();
    }

    private static ByteBuffer readFullyAt(FileChannel ch, long offset, int len) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(len);
        long pos = offset;
        while (b.hasRemaining()) {
            int n = ch.read(b, pos);
            if (n < 0) throw new IOException("EOF inesperado en offset " + pos);
            pos += n;
        }
        b.flip();
        return b;
    }

    private static void writeAll(FileChannel ch, ByteBuffer b) throws IOException {
        while (b.hasRemaining()) ch.write(b);
    }
}
