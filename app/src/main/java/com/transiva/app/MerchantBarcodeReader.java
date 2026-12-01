package com.transiva.app;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.common.HybridBinarizer;

import java.util.Collections;

/** Reads the visible camera frame and makes a second pass over likely retail barcodes. */
final class MerchantBarcodeReader {
    private final MultiFormatReader fast = new MultiFormatReader();
    private final MultiFormatReader thorough = new MultiFormatReader();

    MerchantBarcodeReader() {
        fast.setHints(Collections.emptyMap());
        thorough.setHints(Collections.singletonMap(DecodeHintType.TRY_HARDER, Boolean.TRUE));
    }

    Detection read(byte[] pixels, int width, int height) {
        LuminanceSource full = source(pixels, width, height, 0, 0, width, height);
        BinaryBitmap frame = binary(full);
        String code = decode(fast, frame);
        if (code != null) return new Detection(code, null);

        Region candidate = locate(pixels, width, height);
        if (candidate != null) {
            int padding = Math.max(20, Math.max(candidate.right - candidate.left,
                    candidate.bottom - candidate.top) / 3);
            int left = Math.max(0, candidate.left - padding);
            int top = Math.max(0, candidate.top - padding);
            int right = Math.min(width, candidate.right + padding);
            int bottom = Math.min(height, candidate.bottom + padding);
            LuminanceSource area = source(pixels, width, height, left, top, right - left, bottom - top);
            if (candidate.vertical) area = rotate(area);
            code = decode(thorough, binary(area));
            // Interpolating a small crop gives the reader more samples across narrow bars.
            if (code == null && area.getWidth() + area.getHeight() < 800) {
                code = decode(thorough, binary(enlarge(area)));
            }
            if (code != null) return new Detection(code, null);
        }

        code = decode(thorough, frame);
        if (code == null) code = decode(thorough, binary(rotate(full)));
        return new Detection(code, code == null ? candidate : null);
    }

    private static LuminanceSource source(byte[] pixels, int width, int height,
                                          int left, int top, int cropWidth, int cropHeight) {
        return new PlanarYUVLuminanceSource(pixels, width, height, left, top, cropWidth, cropHeight, false);
    }

    private static BinaryBitmap binary(LuminanceSource image) {
        return new BinaryBitmap(new HybridBinarizer(image));
    }

    private static String decode(MultiFormatReader reader, BinaryBitmap image) {
        try {
            return reader.decodeWithState(image).getText();
        } catch (NotFoundException ignored) {
            return null;
        } finally {
            reader.reset();
        }
    }

    private static LuminanceSource rotate(LuminanceSource image) {
        int width = image.getWidth(), height = image.getHeight();
        byte[] original = image.getMatrix(), rotated = new byte[original.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                rotated[(width - 1 - x) * height + y] = original[y * width + x];
            }
        }
        return source(rotated, height, width, 0, 0, height, width);
    }

    private static LuminanceSource enlarge(LuminanceSource image) {
        int width = image.getWidth(), height = image.getHeight();
        byte[] original = image.getMatrix(), enlarged = new byte[width * height * 4];
        for (int y = 0; y < height; y++) {
            int output = y * 4 * width;
            for (int x = 0; x < width; x++) {
                int current = original[y * width + x] & 255;
                int next = original[y * width + Math.min(width - 1, x + 1)] & 255;
                enlarged[output++] = (byte) current;
                enlarged[output++] = (byte) ((current + next) / 2);
            }
            System.arraycopy(enlarged, y * 4 * width, enlarged, output, width * 2);
        }
        return source(enlarged, width * 2, height * 2, 0, 0, width * 2, height * 2);
    }

    private static Region locate(byte[] pixels, int width, int height) {
        Region horizontal = findStripes(pixels, width, height, 1, width, false);
        Region vertical = findStripes(pixels, height, width, width, 1, true);
        if (vertical == null || horizontal != null && horizontal.score >= vertical.score) return horizontal;
        return vertical;
    }

    private static Region findStripes(byte[] pixels, int length, int lines,
                                      int step, int rowStep, boolean vertical) {
        Region best = null;
        int gap = Math.max(7, length / 55);
        int spacing = Math.max(4, lines / 45);
        for (int line = 4; line < lines - 4; line += spacing) {
            int start = 0, last = -gap - 1, sign = 0, edges = 0;
            for (int x = 2; x < length - 1; x++) {
                int index = line * rowStep + x * step;
                int edge = gradient(pixels, index, step);
                if (Math.abs(edge) >= 24) {
                    // Bars create the same edge on nearby parallel rows. Text usually does not.
                    int direction = Integer.signum(edge);
                    int above = gradient(pixels, index - 3 * rowStep, step) * direction;
                    int below = gradient(pixels, index + 3 * rowStep, step) * direction;
                    if (above >= 12 && below >= 12) {
                        if (edges == 0) start = x;
                        if (direction != sign) edges++;
                        sign = direction;
                        last = x;
                    }
                }
                if (x - last <= gap && x != length - 2) continue;
                int span = last - start;
                if (edges >= 18 && span >= 25 && edges * 10 >= span) {
                    int score = Math.min(edges, 64) * 3
                            - Math.abs(start + last - length) * 35 / length
                            - Math.abs(2 * line - lines) * 25 / lines;
                    if (best == null || score > best.score) {
                        best = vertical ? new Region(line - 4, start, line + 5, last + 1, true, score)
                                : new Region(start, line - 4, last + 1, line + 5, false, score);
                    }
                }
                sign = 0;
                edges = 0;
            }
        }
        return best;
    }

    private static int gradient(byte[] pixels, int index, int step) {
        int current = pixels[index] & 255;
        int edge = current - (pixels[index - step] & 255);
        int wide = current - (pixels[index - 2 * step] & 255);
        return Math.abs(edge) >= Math.abs(wide) ? edge : wide;
    }

    static final class Detection {
        final String code;
        final Region region;

        Detection(String code, Region region) {
            this.code = code;
            this.region = region;
        }
    }

    static final class Region {
        final int left, top, right, bottom;
        final boolean vertical;
        final int score;

        Region(int left, int top, int right, int bottom, boolean vertical, int score) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.vertical = vertical;
            this.score = score;
        }

        float zoomFactor(int width, int height) {
            float safeX = Math.max(Math.abs(left * 2f / width - 1), Math.abs(right * 2f / width - 1));
            float safeY = Math.max(Math.abs(top * 2f / height - 1), Math.abs(bottom * 2f / height - 1));
            float size = (vertical ? bottom - top : right - left) / (float) (vertical ? height : width);
            return Math.min(.8f / (Math.max(safeX, safeY) + .12f), .42f / size);
        }
    }
}
