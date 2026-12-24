package com.immersive.rewrite;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class TagMetadata {
    private static final int LIMIT = 16 * 1024 * 1024;
    String title = "", artist = "", album = "", lyrics = "";

    static String clean(String text) {
        return text == null ? "" : text.replace("\u0000", "").replace("\ufeff", "")
                .replace("\r\n", "\n").replace('\r', '\n').trim();
    }

    static TagMetadata read(InputStream input) throws IOException {
        TagMetadata tags = new TagMetadata();
        if (input == null) return tags;
        DataInputStream stream = new DataInputStream(new BufferedInputStream(input));
        stream.mark(12);
        byte[] header = new byte[10];
        stream.readFully(header);
        String magic = new String(header, StandardCharsets.ISO_8859_1);
        if (magic.startsWith("ID3")) {
            int length = syncSize(header, 6);
            if (length > LIMIT) return tags;
            byte[] data = new byte[length];
            stream.readFully(data);
            tags.id3(data, header[3], header[5]);
        } else if (magic.startsWith("fLaC")) {
            stream.reset();
            stream.readInt();
            tags.flac(stream);
        } else if (magic.startsWith("OggS")) {
            stream.reset();
            tags.ogg(stream);
        } else if (magic.startsWith("ftyp", 4)) {
            stream.reset();
            tags.atoms(stream, Long.MAX_VALUE, 0, "");
        }
        return tags;
    }

    private static int syncSize(byte[] data, int offset) {
        int size = 0;
        for (int index = 0; index < 4; index++) size = (size << 7) | (data[offset + index] & 127);
        return size;
    }

    private void put(String key, String text) {
        String value = clean(text);
        if (value.isEmpty()) return;
        switch (key.toUpperCase(Locale.ROOT)) {
            case "TT2": case "TIT2": case "TITLE": case "©NAM": title = value; break;
            case "TP1": case "TPE1": case "ARTIST": case "©ART": artist = value; break;
            case "TAL": case "TALB": case "ALBUM": case "©ALB": album = value; break;
            case "ULT": case "USLT": case "©LYR": case "LYRICS": case "LYRIC":
            case "UNSYNCEDLYRICS": case "UNSYNCED LYRICS": case "LRC":
            case "SYNCEDLYRICS": case "UNSYNCED_LYRICS":
                if (lyrics.isEmpty() || value.contains("[0") || value.length() > lyrics.length() && !lyrics.contains("[0")) lyrics = value;
                break;
        }
    }

    private static int terminator(byte[] data, int start, int end, int width) {
        for (int pos = start; pos <= end - width; pos += width) {
            if (data[pos] == 0 && (width == 1 || data[pos + 1] == 0)) return pos;
        }
        return end;
    }

    private void id3(byte[] data, int version, int flags) throws IOException {
        if (version < 2 || version > 4) return;
        int pos = 0;
        if ((flags & 64) != 0 && data.length >= 4) {
            pos = version == 4 ? syncSize(data, 0) : 4 + ByteBuffer.wrap(data).getInt();
        }
        int header = version == 2 ? 6 : 10;
        while (pos >= 0 && pos <= data.length - header && data[pos] != 0) {
            String key = new String(data, pos, version == 2 ? 3 : 4, StandardCharsets.ISO_8859_1);
            int length = version == 4 ? syncSize(data, pos + 4) : version == 3
                    ? ByteBuffer.wrap(data, pos + 4, 4).getInt() : ByteBuffer.wrap(data, pos + 2, 4).getInt() & 0xffffff;
            int start = pos + header;
            if (length < 1 || length > data.length - start) break;
            pos = start + length;
            if (length > 2097152 || !(key.startsWith("T") || key.equals("USLT") || key.equals("ULT") || key.equals("SYLT"))) continue;
            int encoding = data[start++] & 255;
            int width = encoding == 1 || encoding == 2 ? 2 : 1;
            String charset = encoding == 1 ? "UTF-16" : encoding == 2 ? "UTF-16BE" : encoding == 3 ? "UTF-8" : "ISO-8859-1";
            boolean sync = key.equals("SYLT");
            boolean custom = key.equals("TXXX") || key.equals("TXX");
            if (sync && (pos - start < 5 || data[start + 3] != 2)) continue;
            if (sync || key.equals("USLT") || key.equals("ULT")) start += sync ? 5 : 3;
            if (start >= pos) continue;
            if (custom || !key.startsWith("T")) {
                int end = terminator(data, start, pos, width);
                if (custom) key = clean(new String(data, start, end - start, charset));
                if (encoding == 1 && start + 1 < end && data[start] == -1 && data[start + 1] == -2) charset = "UTF-16LE";
                start = end + width;
            }
            if (start >= pos) continue;
            if (!sync) {
                put(key, new String(data, start, pos - start, charset));
                continue;
            }
            StringBuilder timed = new StringBuilder();
            while (start < pos) {
                int end = terminator(data, start, pos, width);
                if (end + width + 4 > pos) break;
                long millis = ByteBuffer.wrap(data, end + width, 4).getInt() & 0xffffffffL;
                timed.append('[').append(millis / 60000).append(':').append((millis % 60000) / 1000.0)
                        .append(']').append(clean(new String(data, start, end - start, charset))).append('\n');
                start = end + width + 4;
            }
            put("LYRICS", timed.toString());
        }
    }

    private void comments(byte[] data, int offset) {
        ByteBuffer buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        buffer.position(offset);
        if (buffer.remaining() < 8) return;
        int vendor = buffer.getInt();
        if (vendor < 0 || vendor > buffer.remaining() - 4) return;
        buffer.position(buffer.position() + vendor);
        int count = buffer.getInt();
        while (count-- > 0 && buffer.remaining() >= 4) {
            int length = buffer.getInt();
            if (length < 0 || length > buffer.remaining()) return;
            if (length <= 2097152) {
                String field = new String(data, buffer.position(), length, StandardCharsets.UTF_8);
                int equal = field.indexOf('=');
                if (equal > 0) put(field.substring(0, equal), field.substring(equal + 1));
            }
            buffer.position(buffer.position() + length);
        }
    }

    private static void skip(DataInputStream stream, long length) throws IOException {
        while (length > 0) {
            long skipped = stream.skip(length);
            if (skipped <= 0) { stream.readByte(); skipped = 1; }
            length -= skipped;
        }
    }

    private void flac(DataInputStream stream) throws IOException {
        for (int block = 0; block < 128; block++) {
            int header = stream.readInt();
            int length = header & 0xffffff;
            if (((header >>> 24) & 127) == 4) {
                byte[] data = new byte[length];
                stream.readFully(data);
                comments(data, 0);
                return;
            }
            if (header < 0) return;
            skip(stream, length);
        }
    }

    private void ogg(DataInputStream stream) throws IOException {
        ByteArrayOutputStream packet = new ByteArrayOutputStream();
        for (int page = 0; page < 256; page++) {
            if (stream.readInt() != 0x4f676753) return;
            skip(stream, 22);
            byte[] segments = new byte[stream.readUnsignedByte()];
            stream.readFully(segments);
            for (byte segment : segments) {
                int size = segment & 255;
                byte[] part = new byte[size];
                stream.readFully(part);
                packet.write(part);
                if (packet.size() > 4194304) return;
                if (size == 255) continue;
                byte[] data = packet.toByteArray();
                String name = new String(data, 0, Math.min(data.length, 8), StandardCharsets.ISO_8859_1);
                if (name.startsWith("OpusTags")) { comments(data, 8); return; }
                if (name.startsWith("\003vorbis")) { comments(data, 7); return; }
                if (!name.startsWith("OpusHead") && !name.startsWith("\001vorbis")) return;
                packet.reset();
            }
        }
    }

    private void atoms(DataInputStream stream, long remaining, int depth, String parent) throws IOException {
        if (depth > 8) { skip(stream, remaining); return; }
        while (remaining >= 8) {
            int first = stream.read();
            if (first < 0) return;
            long length = ((long) first << 24) | (stream.readUnsignedByte() << 16) | stream.readUnsignedShort();
            byte[] name = new byte[4];
            stream.readFully(name);
            String type = new String(name, StandardCharsets.ISO_8859_1);
            int header = 8;
            if (length == 1) { length = stream.readLong(); header = 16; }
            if (length < header || length > remaining) return;
            remaining -= length;
            long payload = length - header;
            if (type.equals("data") && payload >= 8 && payload <= 2097152) {
                int format = stream.readInt();
                stream.readInt();
                byte[] text = new byte[(int) payload - 8];
                stream.readFully(text);
                put(parent, new String(text, format == 2 ? StandardCharsets.UTF_16BE : StandardCharsets.UTF_8));
            } else if (type.equals("moov") || type.equals("udta") || type.equals("ilst") || type.equals("meta")
                    || type.equals("©nam") || type.equals("©ART") || type.equals("©alb") || type.equals("©lyr")) {
                if (type.equals("meta") && payload >= 4) { stream.readInt(); payload -= 4; }
                atoms(stream, payload, depth + 1, type);
                if (type.equals("moov")) return;
            } else skip(stream, payload);
        }
        skip(stream, remaining);
    }
}
