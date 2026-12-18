package ru.vanilika.captcha;

import org.bukkit.entity.Player;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapPalette;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;

import java.awt.Color;
import java.util.Random;

/** Рисует «карту клада» с цифрами. Одна карта на всех, но у каждого игрока своя картинка. */
final class CodeMap extends MapRenderer {
    private static final String[][] FONT = {
            {"111", "101", "101", "101", "111"},
            {"010", "110", "010", "010", "111"},
            {"111", "001", "111", "100", "111"},
            {"111", "001", "111", "001", "111"},
            {"101", "101", "111", "001", "001"},
            {"111", "100", "111", "001", "111"},
            {"111", "100", "111", "101", "111"},
            {"111", "001", "001", "010", "010"},
            {"111", "101", "111", "101", "111"},
            {"111", "101", "111", "001", "111"},
    };
    private static final byte[] BLANK = new byte[128 * 128];

    private final CaptchaManager manager;

    CodeMap(CaptchaManager manager) {
        super(true);
        this.manager = manager;
    }

    @Override
    @SuppressWarnings("deprecation")
    public void render(MapView map, MapCanvas canvas, Player player) {
        CaptchaManager.Session s = manager.session(player);
        byte[] px = s == null ? BLANK : s.pixels;
        for (int y = 0; y < 128; y++) {
            for (int x = 0; x < 128; x++) canvas.setPixel(x, y, px[y * 128 + x]);
        }
    }

    // ---------- создание картинки ----------

    private static void dot(int[] rgb, int x, int y, int color) {
        if (x >= 0 && y >= 0 && x < 128 && y < 128) rgb[y * 128 + x] = color;
    }

    private static int mix(int r, int g, int b) {
        return (Math.max(0, Math.min(255, r)) << 16) | (Math.max(0, Math.min(255, g)) << 8) | Math.max(0, Math.min(255, b));
    }

    private static void line(int[] rgb, int x0, int y0, int x1, int y1, int color, int step) {
        int dx = Math.abs(x1 - x0), dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
        int err = dx - dy, n = 0;
        while (true) {
            if (step <= 1 || n % step < Math.max(1, step / 2)) dot(rgb, x0, y0, color);
            n++;
            if (x0 == x1 && y0 == y1) break;
            int e2 = 2 * err;
            if (e2 > -dy) {
                err -= dy;
                x0 += sx;
            }
            if (e2 < dx) {
                err += dx;
                y0 += sy;
            }
        }
    }

    /** Картинка 128x128 в цветах карты. code: цифры строкой. */
    @SuppressWarnings("deprecation")
    static byte[] render(String code, Random r) {
        int[] rgb = new int[128 * 128];
        // пергамент
        for (int y = 0; y < 128; y++) {
            for (int x = 0; x < 128; x++) {
                int edge = Math.min(Math.min(x, 127 - x), Math.min(y, 127 - y));
                int shade = edge < 3 ? -70 : edge < 8 ? -(8 - edge) * 5 : 0;
                int n = r.nextInt(13) - 6;
                rgb[y * 128 + x] = mix(222 + shade + n, 196 + shade + n, 150 + shade + n);
            }
        }
        // пунктир тропы к «кладу» по краям, чтобы цифры в середине читались
        int path = mix(160, 110, 60);
        line(rgb, 10, 112, 40, 118, path, 4);
        line(rgb, 40, 118, 80, 112, path, 4);
        line(rgb, 80, 112, 112, 118, path, 4);
        line(rgb, 14, 14, 50, 9, path, 4);
        line(rgb, 50, 9, 92, 14, path, 4);
        int red = mix(170, 40, 30);
        for (int i = -4; i <= 4; i++) {
            dot(rgb, 114 + i, 14 + i, red);
            dot(rgb, 114 + i, 14 - i, red);
            dot(rgb, 115 + i, 14 + i, red);
            dot(rgb, 115 + i, 14 - i, red);
        }
        // цифры: каждая 15x25, чуть смещённая вверх-вниз
        int scale = 5, count = code.length();
        int gap = 6;
        int total = count * 3 * scale + (count - 1) * gap;
        int x0 = (128 - total) / 2;
        for (int i = 0; i < count; i++) {
            String[] rows = FONT[code.charAt(i) - '0'];
            int ox = x0 + i * (3 * scale + gap) + r.nextInt(3) - 1;
            int oy = 51 + r.nextInt(9) - 4;
            int ink = mix(55 + r.nextInt(20), 35 + r.nextInt(15), 20);
            for (int ry = 0; ry < 5; ry++) {
                for (int cx = 0; cx < 3; cx++) {
                    if (rows[ry].charAt(cx) != '1') continue;
                    for (int dy = 0; dy < scale; dy++) {
                        for (int dx = 0; dx < scale; dx++) dot(rgb, ox + cx * scale + dx, oy + ry * scale + dy, ink);
                    }
                }
            }
        }
        // лёгкие помехи: тонкие светлые царапины и точки (человеку не мешают)
        int scratch = mix(185, 150, 105);
        for (int i = 0; i < 5; i++) line(rgb, r.nextInt(128), 40 + r.nextInt(50), r.nextInt(128), 40 + r.nextInt(50), scratch, 1);
        for (int i = 0; i < 90; i++) dot(rgb, r.nextInt(128), r.nextInt(128), mix(140 + r.nextInt(40), 110 + r.nextInt(30), 70));
        // в цвета карты
        byte[] out = new byte[128 * 128];
        java.util.Map<Integer, Byte> cache = new java.util.HashMap<>();
        for (int i = 0; i < out.length; i++) {
            final int c = rgb[i];
            Byte b = cache.get(c);
            if (b == null) {
                b = MapPalette.matchColor(new Color(c));
                cache.put(c, b);
            }
            out[i] = b;
        }
        return out;
    }
}
