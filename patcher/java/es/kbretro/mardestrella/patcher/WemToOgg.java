package es.kbretro.mardestrella.patcher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Pure-Java Wwise RIFF Vorbis (.wem, 0xFFFF, fmtSize=0x42, no_granule, mod_packets)
 * to standard Ogg Vorbis (.ogg) converter based on hcs64/ww2ogg (BSD-3-Clause).
 *
 * Computes accurate Vorbis granule positions so Android MediaExtractor / MediaPlayer
 * can decode and loop the track seamlessly without glitches.
 */
public final class WemToOgg {
    private static final int[] OGG_CRC_TABLE = new int[256];
    static {
        for (int i = 0; i < 256; i++) {
            int r = i << 24;
            for (int j = 0; j < 8; j++) {
                if ((r & 0x80000000) != 0) {
                    r = (r << 1) ^ 0x04C11DB7;
                } else {
                    r <<= 1;
                }
            }
            OGG_CRC_TABLE[i] = r;
        }
    }

    private WemToOgg() {}

    public static byte[] convert(byte[] wem, byte[] packedCodebooks) throws IOException {
        if (wem == null || wem.length < 44) throw new IOException("WEM demasiado pequeño");
        if (packedCodebooks == null || packedCodebooks.length < 16) throw new IOException("Tabla de codebooks inválida");

        boolean littleEndian;
        if (match(wem, 0, 'R', 'I', 'F', 'F')) {
            littleEndian = true;
        } else if (match(wem, 0, 'R', 'I', 'F', 'X')) {
            littleEndian = false;
        } else {
            throw new IOException("No es un archivo RIFF/RIFX válido");
        }
        int riffSize = (int) (readU32(wem, 4, littleEndian) + 8L);
        if (riffSize > wem.length || riffSize < 12) throw new IOException("RIFF truncado");
        if (!match(wem, 8, 'W', 'A', 'V', 'E')) throw new IOException("Falta cabecera WAVE");

        int fmtOff = -1, fmtSize = -1;
        int vorbOff = -1, vorbSize = -1;
        int dataOff = -1, dataSize = -1;
        int smplOff = -1;

        int pos = 12;
        while (pos + 8 <= riffSize) {
            int csz = (int) readU32(wem, pos + 4, littleEndian);
            if (csz < 0 || pos + 8 + csz > riffSize) throw new IOException("Chunk truncado");
            if (match(wem, pos, 'f', 'm', 't', ' ')) {
                fmtOff = pos + 8;
                fmtSize = csz;
            } else if (match(wem, pos, 'v', 'o', 'r', 'b')) {
                vorbOff = pos + 8;
                vorbSize = csz;
            } else if (match(wem, pos, 's', 'm', 'p', 'l')) {
                smplOff = pos + 8;
            } else if (match(wem, pos, 'd', 'a', 't', 'a')) {
                dataOff = pos + 8;
                dataSize = csz;
            }
            pos += 8 + csz;
        }

        if (fmtOff < 0 || dataOff < 0) throw new IOException("Faltan chunks fmt/data");
        if (vorbOff < 0 && fmtSize == 0x42) {
            vorbOff = fmtOff + 0x18;
        } else if (vorbOff < 0) {
            throw new IOException("Se esperaba fmt de 0x42 bytes sin chunk vorb");
        }

        int codecId = readU16(wem, fmtOff, littleEndian);
        if (codecId != 0xFFFF) throw new IOException("Codec no es Wwise Vorbis (0x" + Integer.toHexString(codecId) + ")");
        int channels = readU16(wem, fmtOff + 2, littleEndian);
        int sampleRate = (int) readU32(wem, fmtOff + 4, littleEndian);
        int avgBytesPerSec = (int) readU32(wem, fmtOff + 8, littleEndian);
        int blockAlign = readU16(wem, fmtOff + 12, littleEndian);
        int bps = readU16(wem, fmtOff + 14, littleEndian);
        int extraLen = readU16(wem, fmtOff + 16, littleEndian);
        if (blockAlign != 0 || bps != 0 || extraLen != fmtSize - 0x12) {
            throw new IOException("Cabecera fmt Wwise Vorbis inesperada");
        }

        int loopCount = 0;
        long loopStart = 0, loopEnd = 0;
        if (smplOff >= 0 && smplOff + 0x20 <= wem.length) {
            loopCount = (int) readU32(wem, smplOff + 0x1C, littleEndian);
            if (loopCount == 1 && smplOff + 0x34 <= wem.length) {
                loopStart = readU32(wem, smplOff + 0x2C, littleEndian);
                loopEnd = readU32(wem, smplOff + 0x30, littleEndian);
            } else {
                loopCount = 0;
            }
        }

        long sampleCount = readU32(wem, vorbOff, littleEndian);
        boolean noGranule;
        boolean modPackets = false;
        int setupPktOff;
        int firstAudioOff;
        int uidOff;

        if (vorbSize == -1 || vorbSize == 0x2A) {
            noGranule = true;
            long modSignal = readU32(wem, vorbOff + 0x04, littleEndian);
            if (modSignal != 0x4A && modSignal != 0x4B && modSignal != 0x69 && modSignal != 0x70) {
                modPackets = true;
            }
            setupPktOff = (int) readU32(wem, vorbOff + 0x10, littleEndian);
            firstAudioOff = (int) readU32(wem, vorbOff + 0x14, littleEndian);
            uidOff = vorbOff + 0x24;
        } else if (vorbSize == 0x32 || vorbSize == 0x34) {
            noGranule = false;
            setupPktOff = (int) readU32(wem, vorbOff + 0x18, littleEndian);
            firstAudioOff = (int) readU32(wem, vorbOff + 0x1C, littleEndian);
            uidOff = vorbOff + 0x2C;
        } else {
            throw new IOException("Tamaño vorb no soportado: 0x" + Integer.toHexString(vorbSize));
        }

        int blocksize0Pow = wem[uidOff + 4] & 0xFF;
        int blocksize1Pow = wem[uidOff + 5] & 0xFF;
        int bs0 = 1 << blocksize0Pow;
        int bs1 = 1 << blocksize1Pow;

        if (loopCount != 0) {
            loopEnd = (loopEnd == 0) ? sampleCount : (loopEnd + 1);
            if (loopStart >= sampleCount || loopEnd > sampleCount || loopStart > loopEnd) {
                loopCount = 0;
            }
        }

        CodebookLibrary cbl = new CodebookLibrary(packedCodebooks);
        ByteArrayOutputStream oggOut = new ByteArrayOutputStream(wem.length + 16384);
        BitOggWriter os = new BitOggWriter(oggOut);

        // 1. Identification header packet
        writeVorbisPacketHeader(os, 1);
        os.putBits(0, 32); // version
        os.putBits(channels, 8);
        os.putBits(sampleRate, 32);
        os.putBits(0, 32); // bitrate max
        os.putBits(avgBytesPerSec * 8, 32); // bitrate nominal
        os.putBits(0, 32); // bitrate min
        os.putBits(blocksize0Pow, 4);
        os.putBits(blocksize1Pow, 4);
        os.putBits(1, 1); // framing
        os.flushPage(false, false);

        // 2. Comment header packet
        writeVorbisPacketHeader(os, 3);
        byte[] vendor = "Mardestrella WemToOgg".getBytes(StandardCharsets.UTF_8);
        os.putBits(vendor.length, 32);
        for (byte b : vendor) os.putBits(b & 0xFF, 8);
        if (loopCount == 0) {
            os.putBits(0, 32);
        } else {
            os.putBits(2, 32);
            writeComment(os, "LoopStart=" + loopStart);
            writeComment(os, "LoopEnd=" + loopEnd);
        }
        os.putBits(1, 1); // framing
        os.flushPage(false, false);

        // 3. Setup header packet (external aoTuV codebooks)
        writeVorbisPacketHeader(os, 5);
        int hdrSize = noGranule ? 2 : 6;
        int setupPos = dataOff + setupPktOff;
        int setupSize = readU16(wem, setupPos, littleEndian);
        if (!noGranule) {
            long sg = readU32(wem, setupPos + 2, littleEndian);
            if (sg != 0) throw new IOException("Setup packet granule != 0");
        }
        int setupPayloadOff = setupPos + hdrSize;
        if (setupPayloadOff + setupSize != dataOff + firstAudioOff) {
            throw new IOException("El paquete de audio no sigue inmediatamente al setup");
        }
        BitReader ss = new BitReader(wem, setupPayloadOff, setupSize);

        int codebookCountLess1 = ss.readBits(8);
        int codebookCount = codebookCountLess1 + 1;
        os.putBits(codebookCountLess1, 8);
        for (int i = 0; i < codebookCount; i++) {
            int cbId = ss.readBits(10);
            cbl.rebuild(cbId, os);
        }

        // Time domain transforms placeholder
        os.putBits(0, 6);
        os.putBits(0, 16);

        // Floors
        int floorCountLess1 = ss.readBits(6);
        int floorCount = floorCountLess1 + 1;
        os.putBits(floorCountLess1, 6);
        for (int i = 0; i < floorCount; i++) {
            os.putBits(1, 16); // floor type 1
            int partitions = ss.readBits(5);
            os.putBits(partitions, 5);
            int[] partClassList = new int[partitions];
            int maxClass = 0;
            for (int j = 0; j < partitions; j++) {
                int cls = ss.readBits(4);
                os.putBits(cls, 4);
                partClassList[j] = cls;
                if (cls > maxClass) maxClass = cls;
            }
            int[] classDimList = new int[maxClass + 1];
            for (int j = 0; j <= maxClass; j++) {
                int dimLess1 = ss.readBits(3);
                os.putBits(dimLess1, 3);
                classDimList[j] = dimLess1 + 1;
                int subclasses = ss.readBits(2);
                os.putBits(subclasses, 2);
                if (subclasses != 0) {
                    int masterbook = ss.readBits(8);
                    os.putBits(masterbook, 8);
                    if (masterbook >= codebookCount) throw new IOException("floor1 masterbook inválido");
                }
                int subCount = 1 << subclasses;
                for (int k = 0; k < subCount; k++) {
                    int subBookPlus1 = ss.readBits(8);
                    os.putBits(subBookPlus1, 8);
                    int subBook = subBookPlus1 - 1;
                    if (subBook >= 0 && subBook >= codebookCount) throw new IOException("floor1 subclass book inválido");
                }
            }
            os.putBits(ss.readBits(2), 2); // floor1_multiplier_less1
            int rangebits = ss.readBits(4);
            os.putBits(rangebits, 4);
            for (int j = 0; j < partitions; j++) {
                int dim = classDimList[partClassList[j]];
                for (int k = 0; k < dim; k++) {
                    os.putBits(ss.readBits(rangebits), rangebits);
                }
            }
        }

        // Residues
        int residueCountLess1 = ss.readBits(6);
        int residueCount = residueCountLess1 + 1;
        os.putBits(residueCountLess1, 6);
        for (int i = 0; i < residueCount; i++) {
            int resType = ss.readBits(2);
            if (resType > 2) throw new IOException("residue type inválido");
            os.putBits(resType, 16);
            os.putBits(ss.readBits(24), 24); // begin
            os.putBits(ss.readBits(24), 24); // end
            os.putBits(ss.readBits(24), 24); // partition_size_less1
            int classificationsLess1 = ss.readBits(6);
            int classifications = classificationsLess1 + 1;
            os.putBits(classificationsLess1, 6);
            int classbook = ss.readBits(8);
            os.putBits(classbook, 8);
            if (classbook >= codebookCount) throw new IOException("residue classbook inválido");
            int[] cascade = new int[classifications];
            for (int j = 0; j < classifications; j++) {
                int lowBits = ss.readBits(3);
                os.putBits(lowBits, 3);
                int bitflag = ss.readBits(1);
                os.putBits(bitflag, 1);
                int highBits = 0;
                if (bitflag != 0) {
                    highBits = ss.readBits(5);
                    os.putBits(highBits, 5);
                }
                cascade[j] = highBits * 8 + lowBits;
            }
            for (int j = 0; j < classifications; j++) {
                for (int k = 0; k < 8; k++) {
                    if ((cascade[j] & (1 << k)) != 0) {
                        int book = ss.readBits(8);
                        os.putBits(book, 8);
                        if (book >= codebookCount) throw new IOException("residue book inválido");
                    }
                }
            }
        }

        // Mappings
        int mappingCountLess1 = ss.readBits(6);
        int mappingCount = mappingCountLess1 + 1;
        os.putBits(mappingCountLess1, 6);
        for (int i = 0; i < mappingCount; i++) {
            os.putBits(0, 16); // mapping type 0
            int submapsFlag = ss.readBits(1);
            os.putBits(submapsFlag, 1);
            int submaps = 1;
            if (submapsFlag != 0) {
                int submapsLess1 = ss.readBits(4);
                os.putBits(submapsLess1, 4);
                submaps = submapsLess1 + 1;
            }
            int sqPolarFlag = ss.readBits(1);
            os.putBits(sqPolarFlag, 1);
            if (sqPolarFlag != 0) {
                int couplingStepsLess1 = ss.readBits(8);
                int couplingSteps = couplingStepsLess1 + 1;
                os.putBits(couplingStepsLess1, 8);
                int chBits = ilog(channels - 1);
                for (int j = 0; j < couplingSteps; j++) {
                    int mag = ss.readBits(chBits);
                    int ang = ss.readBits(chBits);
                    os.putBits(mag, chBits);
                    os.putBits(ang, chBits);
                    if (mag == ang || mag >= channels || ang >= channels) {
                        throw new IOException("coupling inválido");
                    }
                }
            }
            int reserved = ss.readBits(2);
            os.putBits(reserved, 2);
            if (reserved != 0) throw new IOException("mapping reserved != 0");
            if (submaps > 1) {
                for (int j = 0; j < channels; j++) {
                    int mux = ss.readBits(4);
                    os.putBits(mux, 4);
                    if (mux >= submaps) throw new IOException("mapping mux inválido");
                }
            }
            for (int j = 0; j < submaps; j++) {
                os.putBits(ss.readBits(8), 8); // time config
                int floorNum = ss.readBits(8);
                os.putBits(floorNum, 8);
                if (floorNum >= floorCount) throw new IOException("floor mapping inválido");
                int resNum = ss.readBits(8);
                os.putBits(resNum, 8);
                if (resNum >= residueCount) throw new IOException("residue mapping inválido");
            }
        }

        // Modes
        int modeCountLess1 = ss.readBits(6);
        int modeCount = modeCountLess1 + 1;
        os.putBits(modeCountLess1, 6);
        boolean[] modeBlockflag = new boolean[modeCount];
        int modeBits = ilog(modeCount - 1);
        for (int i = 0; i < modeCount; i++) {
            int bf = ss.readBits(1);
            os.putBits(bf, 1);
            modeBlockflag[i] = (bf != 0);
            os.putBits(0, 16); // windowtype
            os.putBits(0, 16); // transformtype
            int mapping = ss.readBits(8);
            os.putBits(mapping, 8);
            if (mapping >= mappingCount) throw new IOException("mode mapping inválido");
        }
        os.putBits(1, 1); // framing
        os.flushPage(false, false);

        if ((ss.totalBitsRead + 7) / 8 != setupSize) {
            throw new IOException("No se consumió exactamente el setup packet");
        }

        // 4. Audio packets with accurate granule positions
        int dataEnd = dataOff + dataSize;
        int curOff = dataOff + firstAudioOff;
        boolean prevBlockflag = false;
        int prevBlockSize = 0;
        long granulePos = 0;
        boolean firstAudio = true;

        while (curOff < dataEnd) {
            if (curOff + hdrSize > dataEnd) throw new IOException("Cabecera de paquete de audio truncada");
            int pktSize = readU16(wem, curOff, littleEndian);
            long pktGranule = noGranule ? 0 : readU32(wem, curOff + 2, littleEndian);
            int payOff = curOff + hdrSize;
            int nextOff = payOff + pktSize;
            if (nextOff > dataEnd) throw new IOException("Paquete de audio truncado");
            boolean isLast = (nextOff == dataEnd);

            int curBlockSize = bs0;
            long outGranule;
            if (modPackets) {
                if (pktSize < 1) throw new IOException("Paquete de audio vacío");
                BitReader ar = new BitReader(wem, payOff, 1);
                int modeNum = ar.readBits(modeBits);
                int remainder = ar.readBits(8 - modeBits);
                boolean curBf = modeBlockflag[modeNum];
                curBlockSize = curBf ? bs1 : bs0;

                if (firstAudio) {
                    granulePos = 0;
                    firstAudio = false;
                } else {
                    granulePos += (prevBlockSize + curBlockSize) / 4;
                }
                outGranule = noGranule ? granulePos : (pktGranule == 0xFFFFFFFFL ? granulePos : pktGranule);
                if (isLast && sampleCount > 0 && (outGranule > sampleCount || noGranule)) {
                    outGranule = sampleCount;
                }
                os.setGranule(outGranule);

                os.putBits(0, 1); // packet type = audio
                os.putBits(modeNum, modeBits);
                if (curBf) {
                    boolean nextBf = false;
                    if (nextOff + hdrSize <= dataEnd) {
                        int nSize = readU16(wem, nextOff, littleEndian);
                        if (nSize > 0 && nextOff + hdrSize + 1 <= dataEnd) {
                            BitReader nr = new BitReader(wem, nextOff + hdrSize, 1);
                            int nMode = nr.readBits(modeBits);
                            nextBf = modeBlockflag[nMode];
                        }
                    }
                    os.putBits(prevBlockflag ? 1 : 0, 1);
                    os.putBits(nextBf ? 1 : 0, 1);
                }
                os.putBits(remainder, 8 - modeBits);
                prevBlockflag = curBf;
                prevBlockSize = curBlockSize;
            } else {
                int firstByte = wem[payOff] & 0xFF;
                int modeNum = (firstByte >> 1) & ((1 << modeBits) - 1);
                boolean curBf = modeBlockflag[modeNum];
                curBlockSize = curBf ? bs1 : bs0;
                if (firstAudio) {
                    granulePos = 0;
                    firstAudio = false;
                } else {
                    granulePos += (prevBlockSize + curBlockSize) / 4;
                }
                outGranule = (noGranule || pktGranule == 0xFFFFFFFFL) ? granulePos : pktGranule;
                if (isLast && sampleCount > 0 && (outGranule > sampleCount || noGranule)) {
                    outGranule = sampleCount;
                }
                os.setGranule(outGranule);
                os.putBits(firstByte, 8);
                prevBlockSize = curBlockSize;
            }

            for (int i = 1; i < pktSize; i++) {
                os.putBits(wem[payOff + i] & 0xFF, 8);
            }

            os.finishPacket();
            if (isLast || outGranule > 0) {
                os.flushPage(false, isLast);
            }
            curOff = nextOff;
        }

        return oggOut.toByteArray();
    }

    private static void writeVorbisPacketHeader(BitOggWriter os, int type) throws IOException {
        os.putBits(type, 8);
        os.putBits('v', 8);
        os.putBits('o', 8);
        os.putBits('r', 8);
        os.putBits('b', 8);
        os.putBits('i', 8);
        os.putBits('s', 8);
    }

    private static void writeComment(BitOggWriter os, String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        os.putBits(b.length, 32);
        for (byte c : b) os.putBits(c & 0xFF, 8);
    }

    private static boolean match(byte[] d, int off, char a, char b, char c, char e) {
        return off + 4 <= d.length
                && (d[off] & 0xFF) == a
                && (d[off + 1] & 0xFF) == b
                && (d[off + 2] & 0xFF) == c
                && (d[off + 3] & 0xFF) == e;
    }

    private static int readU16(byte[] d, int off, boolean le) {
        if (le) return (d[off] & 0xFF) | ((d[off + 1] & 0xFF) << 8);
        return ((d[off] & 0xFF) << 8) | (d[off + 1] & 0xFF);
    }

    private static long readU32(byte[] d, int off, boolean le) {
        if (le) {
            return (d[off] & 0xFFL)
                    | ((d[off + 1] & 0xFFL) << 8)
                    | ((d[off + 2] & 0xFFL) << 16)
                    | ((d[off + 3] & 0xFFL) << 24);
        }
        return ((d[off] & 0xFFL) << 24)
                | ((d[off + 1] & 0xFFL) << 16)
                | ((d[off + 2] & 0xFFL) << 8)
                | (d[off + 3] & 0xFFL);
    }

    private static int ilog(int v) {
        int ret = 0;
        while (v > 0) {
            ret++;
            v >>>= 1;
        }
        return ret;
    }

    private static int bookMaptype1Quantvals(int entries, int dimensions) {
        int bits = ilog(entries);
        int vals = entries >>> ((bits - 1) * (dimensions - 1) / dimensions);
        while (true) {
            long acc = 1;
            long acc1 = 1;
            for (int i = 0; i < dimensions; i++) {
                acc *= vals;
                acc1 *= (vals + 1);
            }
            if (acc <= entries && acc1 > entries) {
                return vals;
            }
            if (acc > entries) vals--;
            else vals++;
        }
    }

    private static int oggCrc(byte[] buf, int len) {
        int crc = 0;
        for (int i = 0; i < len; i++) {
            crc = (crc << 8) ^ OGG_CRC_TABLE[((crc >>> 24) & 0xFF) ^ (buf[i] & 0xFF)];
        }
        return crc;
    }

    private static final class BitReader {
        private final byte[] data;
        private int pos;
        private final int end;
        private int bitBuf;
        private int bitsLeft;
        int totalBitsRead;

        BitReader(byte[] data, int off, int len) {
            this.data = data;
            this.pos = off;
            this.end = off + len;
        }

        int readBit() throws IOException {
            if (bitsLeft == 0) {
                if (pos >= end) throw new IOException("Fin inesperado de bitstream Vorbis");
                bitBuf = data[pos++] & 0xFF;
                bitsLeft = 8;
            }
            totalBitsRead++;
            bitsLeft--;
            return (bitBuf & (0x80 >>> bitsLeft)) != 0 ? 1 : 0;
        }

        int readBits(int count) throws IOException {
            int val = 0;
            for (int i = 0; i < count; i++) {
                if (readBit() != 0) val |= (1 << i);
            }
            return val;
        }
    }

    private static final class BitOggWriter {
        private static final int HEADER_BYTES = 27;
        private static final int MAX_SEGMENTS = 255;
        private static final int SEG_SIZE = 255;

        private final ByteArrayOutputStream out;
        private final byte[] page = new byte[HEADER_BYTES + MAX_SEGMENTS + MAX_SEGMENTS * SEG_SIZE];
        private final byte[] lacing = new byte[MAX_SEGMENTS];
        private int segCount = 0;
        private int packetStart = 0;
        private int bitBuf;
        private int bitsStored;
        private int payloadBytes;
        private boolean first = true;
        private boolean continued = false;
        private long granule = 0;
        private int seqNo = 0;

        BitOggWriter(ByteArrayOutputStream out) {
            this.out = out;
        }

        void setGranule(long g) {
            this.granule = g;
        }

        void putBit(int bit) throws IOException {
            if (bit != 0) bitBuf |= (1 << bitsStored);
            bitsStored++;
            if (bitsStored == 8) flushBits();
        }

        void putBits(long val, int count) throws IOException {
            for (int i = 0; i < count; i++) {
                putBit((int) ((val >>> i) & 1L));
            }
        }

        private void flushBits() throws IOException {
            if (bitsStored != 0) {
                if (payloadBytes == MAX_SEGMENTS * SEG_SIZE) {
                    throw new IOException("Paquete Ogg excede tamaño máximo de página");
                }
                page[HEADER_BYTES + MAX_SEGMENTS + payloadBytes++] = (byte) bitBuf;
                bitsStored = 0;
                bitBuf = 0;
            }
        }

        void finishPacket() throws IOException {
            if (payloadBytes != MAX_SEGMENTS * SEG_SIZE) flushBits();
            int pktLen = payloadBytes - packetStart;
            if (pktLen <= 0) return;
            int rem = pktLen;
            while (rem >= SEG_SIZE) {
                if (segCount >= MAX_SEGMENTS) throw new IOException("Demasiados segmentos Ogg en una página");
                lacing[segCount++] = (byte) SEG_SIZE;
                rem -= SEG_SIZE;
            }
            if (segCount < MAX_SEGMENTS) {
                lacing[segCount++] = (byte) rem;
            }
            packetStart = payloadBytes;
        }

        void flushPage(boolean nextContinued, boolean last) throws IOException {
            finishPacket();
            if (payloadBytes == 0 || segCount == 0) return;

            int segments = segCount;
            System.arraycopy(page, HEADER_BYTES + MAX_SEGMENTS, page, HEADER_BYTES + segments, payloadBytes);

            page[0] = 'O';
            page[1] = 'g';
            page[2] = 'g';
            page[3] = 'S';
            page[4] = 0;
            page[5] = (byte) ((continued ? 1 : 0) | (first ? 2 : 0) | (last ? 4 : 0));
            writeLe64(page, 6, granule);
            writeLe32(page, 14, 1); // stream serial number
            writeLe32(page, 18, seqNo);
            writeLe32(page, 22, 0);
            page[26] = (byte) segments;

            System.arraycopy(lacing, 0, page, 27, segments);

            int total = HEADER_BYTES + segments + payloadBytes;
            writeLe32(page, 22, oggCrc(page, total));
            out.write(page, 0, total);

            seqNo++;
            first = false;
            continued = nextContinued;
            payloadBytes = 0;
            packetStart = 0;
            segCount = 0;
        }

        private static void writeLe32(byte[] d, int off, int v) {
            d[off] = (byte) (v & 0xFF);
            d[off + 1] = (byte) ((v >>> 8) & 0xFF);
            d[off + 2] = (byte) ((v >>> 16) & 0xFF);
            d[off + 3] = (byte) ((v >>> 24) & 0xFF);
        }

        private static void writeLe64(byte[] d, int off, long v) {
            writeLe32(d, off, (int) (v & 0xFFFFFFFFL));
            writeLe32(d, off + 4, (int) ((v >>> 32) & 0xFFFFFFFFL));
        }
    }

    private static final class CodebookLibrary {
        private final byte[] data;
        private final int[] offsets;
        private final int count;

        CodebookLibrary(byte[] packed) throws IOException {
            int offsetOffset = (int) readU32(packed, packed.length - 4, true);
            if (offsetOffset <= 0 || offsetOffset >= packed.length) {
                throw new IOException("Índice de codebooks corrupto");
            }
            this.data = packed;
            this.count = (packed.length - offsetOffset) / 4;
            this.offsets = new int[this.count];
            for (int i = 0; i < this.count; i++) {
                this.offsets[i] = (int) readU32(packed, offsetOffset + i * 4, true);
            }
        }

        void rebuild(int id, BitOggWriter bos) throws IOException {
            if (id < 0 || id >= count - 1) throw new IOException("ID de codebook inválido: " + id);
            int start = offsets[id];
            int size = offsets[id + 1] - start;
            if (start < 0 || size <= 0 || start + size > data.length) {
                throw new IOException("Rango de codebook inválido: " + id);
            }
            BitReader bis = new BitReader(data, start, size);

            int dimensions = bis.readBits(4);
            int entries = bis.readBits(14);
            bos.putBits(0x564342, 24);
            bos.putBits(dimensions, 16);
            bos.putBits(entries, 24);

            int ordered = bis.readBits(1);
            bos.putBits(ordered, 1);
            if (ordered != 0) {
                int initialLen = bis.readBits(5);
                bos.putBits(initialLen, 5);
                int cur = 0;
                while (cur < entries) {
                    int nbits = ilog(entries - cur);
                    int num = bis.readBits(nbits);
                    bos.putBits(num, nbits);
                    cur += num;
                }
                if (cur > entries) throw new IOException("current_entry fuera de rango");
            } else {
                int cwLenLen = bis.readBits(3);
                int sparse = bis.readBits(1);
                if (cwLenLen == 0 || cwLenLen > 5) throw new IOException("codeword length inválido");
                bos.putBits(sparse, 1);
                for (int i = 0; i < entries; i++) {
                    boolean present = true;
                    if (sparse != 0) {
                        int p = bis.readBits(1);
                        bos.putBits(p, 1);
                        present = (p != 0);
                    }
                    if (present) {
                        int cwLen = bis.readBits(cwLenLen);
                        bos.putBits(cwLen, 5);
                    }
                }
            }

            int lookupType = bis.readBits(1);
            bos.putBits(lookupType, 4);
            if (lookupType == 1) {
                bos.putBits(bis.readBits(32), 32); // min
                bos.putBits(bis.readBits(32), 32); // max
                int valLen = bis.readBits(4);
                bos.putBits(valLen, 4);
                bos.putBits(bis.readBits(1), 1); // sequence flag
                int qv = bookMaptype1Quantvals(entries, dimensions);
                for (int i = 0; i < qv; i++) {
                    bos.putBits(bis.readBits(valLen + 1), valLen + 1);
                }
            } else if (lookupType != 0) {
                throw new IOException("lookup type no soportado: " + lookupType);
            }

            if (bis.totalBitsRead / 8 + 1 != size) {
                throw new IOException("Desajuste de tamaño en codebook " + id);
            }
        }
    }
}
