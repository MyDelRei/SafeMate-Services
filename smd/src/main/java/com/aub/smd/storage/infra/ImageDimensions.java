package com.aub.smd.storage.infra;

import com.aub.smd.storage.api.ImageFormat;

/**
 * Reads width and height straight from PNG / JPEG / WEBP headers.
 * No image decoding and no extra dependency (the JDK cannot read WEBP).
 * Returns {@code null} when the header is missing or broken; never throws.
 */
public final class ImageDimensions {

    private ImageDimensions() {
    }

    /** @return {@code [width, height]} or {@code null} */
    public static int[] read(ImageFormat format, byte[] b) {
        try {
            int[] size = switch (format) {
                case PNG -> png(b);
                case JPEG -> jpeg(b);
                case WEBP -> webp(b);
            };
            return size != null && size[0] > 0 && size[1] > 0 ? size : null;
        } catch (IndexOutOfBoundsException e) {
            return null; // truncated header
        }
    }

    // PNG: 8-byte signature, then the IHDR chunk: length(4) "IHDR"(4) width(4) height(4), big-endian.
    private static int[] png(byte[] b) {
        if (b[12] != 'I' || b[13] != 'H' || b[14] != 'D' || b[15] != 'R') {
            return null;
        }
        return new int[]{be32(b, 16), be32(b, 20)};
    }

    // JPEG: walk the marker segments until a Start-Of-Frame (SOFn) segment.
    private static int[] jpeg(byte[] b) {
        int i = 2; // after SOI (FF D8)
        while (i + 3 < b.length) {
            if (u8(b, i) != 0xFF) {
                return null;
            }
            int marker = u8(b, i + 1);
            if (marker == 0xFF) { // fill byte
                i++;
                continue;
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) { // no length field
                i += 2;
                continue;
            }
            if (marker == 0xD9 || marker == 0xDA) { // EOI or start of scan: no frame header found
                return null;
            }
            int length = be16(b, i + 2);
            if (length < 2) {
                return null;
            }
            boolean sof = marker >= 0xC0 && marker <= 0xCF
                    && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
            if (sof) {
                // FF Cn, length(2), precision(1), height(2), width(2)
                return new int[]{be16(b, i + 7), be16(b, i + 5)};
            }
            i += 2 + length;
        }
        return null;
    }

    // WEBP: "RIFF" size "WEBP", then the first chunk at offset 12.
    private static int[] webp(byte[] b) {
        String chunk = new String(b, 12, 4, java.nio.charset.StandardCharsets.US_ASCII);
        return switch (chunk) {
            // Extended: flags(1) reserved(3) canvasWidth-1 (24 bit LE) canvasHeight-1 (24 bit LE)
            case "VP8X" -> new int[]{le24(b, 24) + 1, le24(b, 27) + 1};
            // Lossy: frame tag(3) start code 9D 01 2A, width(14 bit LE), height(14 bit LE)
            case "VP8 " -> {
                if (u8(b, 23) != 0x9D || u8(b, 24) != 0x01 || u8(b, 25) != 0x2A) {
                    yield null;
                }
                yield new int[]{le16(b, 26) & 0x3FFF, le16(b, 28) & 0x3FFF};
            }
            // Lossless: signature 0x2F, then 14 bit width-1 and 14 bit height-1 (LE bit order)
            case "VP8L" -> {
                if (u8(b, 20) != 0x2F) {
                    yield null;
                }
                int bits = u8(b, 21) | u8(b, 22) << 8 | u8(b, 23) << 16 | u8(b, 24) << 24;
                yield new int[]{(bits & 0x3FFF) + 1, ((bits >>> 14) & 0x3FFF) + 1};
            }
            default -> null;
        };
    }

    private static int u8(byte[] b, int i) {
        return b[i] & 0xFF;
    }

    private static int be16(byte[] b, int i) {
        return u8(b, i) << 8 | u8(b, i + 1);
    }

    private static int be32(byte[] b, int i) {
        return u8(b, i) << 24 | u8(b, i + 1) << 16 | u8(b, i + 2) << 8 | u8(b, i + 3);
    }

    private static int le16(byte[] b, int i) {
        return u8(b, i) | u8(b, i + 1) << 8;
    }

    private static int le24(byte[] b, int i) {
        return u8(b, i) | u8(b, i + 1) << 8 | u8(b, i + 2) << 16;
    }
}
