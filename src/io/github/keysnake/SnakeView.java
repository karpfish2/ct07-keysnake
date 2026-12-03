package io.github.keysnake;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.DisplayMetrics;
import android.view.View;

/**
 * Весь экран — один View в стиле монохромного ЖК: однотонный фон, «погашенные» пиксели поля,
 * горящие пиксели с тенью на подложке. Неизменная часть (фон, сетка, рамка) рисуется один раз
 * в Bitmap RGB_565 и пересоздаётся только при смене размера или палитры.
 *
 *   HUD:   счёт пиксельными цифрами · полоска бонуса · уровень
 *   поле:  Game.COLS × Game.ROWS клеток (на 240×320 — по 11 px)
 *   бар софт-клавиш: левая · OK · правая
 */
final class SnakeView extends View {
    static final int MENU = 0, RECORDS = 1, PLAY = 2, PAUSE = 3, DYING = 4, OVER = 5;

    static final String[] PALETTE_NAMES = {"ЖК", "Янтарь", "Ч/Б", "Цвет Key*"};
    private static final int[] BG = {0xFFAEBF8E, 0xFF1C1408, 0xFFC9CCC5};
    private static final int[] INK = {0xFF1E2A14, 0xFFFFB33C, 0xFF15171A};

    /** Цифры 3×5, построчно. */
    private static final String[] DIGITS = {
            "111101101101111", "010110010010111", "111001111100111", "111001111001111", "101101111001001",
            "111100111001111", "111100111101111", "111001001001001", "111101111101111", "111101111001111",
    };
    /** «ЗМЕЙКА» шрифтом 5×7. */
    private static final String[] TITLE = {
            "01110" + "10001" + "00001" + "00110" + "00001" + "10001" + "01110",
            "10001" + "11011" + "10101" + "10101" + "10001" + "10001" + "10001",
            "11111" + "10000" + "10000" + "11110" + "10000" + "10000" + "11111",
            "01010" + "00100" + "10001" + "10011" + "10101" + "11001" + "10001",
            "10001" + "10010" + "10100" + "11000" + "10100" + "10010" + "10001",
            "01110" + "10001" + "10001" + "11111" + "10001" + "10001" + "10001",
    };
    /** Еда и бонус 3×3 внутри клетки: ромб и мигающее кольцо. */
    private static final String FOOD = "010101010", BONUS = "111101111";

    // ---- состояние, которое ведёт SnakeActivity ----
    Game game;
    int state = MENU;
    String[] items = new String[0], values = new String[0];
    int sel;
    int speed = 5;
    final int[] best = new int[10];
    boolean snakeVisible = true, newRecord;

    private int bg, ink, shadow, ghost;
    private Bitmap backdrop;
    private final float d, sp;
    private int w, h, px, hudH, softH, frame, inset, cell, fx, fy, fw, fh;

    private final Paint fill = new Paint(); // без сглаживания: пиксели должны быть резкими
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

    SnakeView(Context c) {
        super(c);
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        d = dm.density;
        sp = dm.scaledDensity;
        text.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        setPalette(0, 3);
    }

    /** @param keySeed индекс ThemeColors.SEEDS для палитры «Цвет Key*». */
    void setPalette(int idx, int keySeed) {
        if (idx < BG.length) {
            bg = BG[idx];
            ink = INK[idx];
        } else {
            double hue = ThemeColors.toLch(ThemeColors.SEEDS[keySeed])[2];
            bg = ThemeColors.tone(hue, 18, 82);
            ink = ThemeColors.tone(hue, 36, 14);
        }
        shadow = ThemeColors.withAlpha(ink, 0x3C);
        ghost = ThemeColors.withAlpha(ink, 0x16);
        dropBackdrop();
        invalidate();
    }

    private void dropBackdrop() {
        if (backdrop != null) backdrop.recycle();
        backdrop = null;
    }

    void release() {
        dropBackdrop();
    }

    @Override
    protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        w = nw;
        h = nh;
        px = Math.max(2, Math.round(4 * d));
        hudH = 5 * px + 2 * Math.max(2, Math.round(4 * d));
        softH = Math.round(Math.max(26 * d, 15 * sp * 1.6f));
        frame = Math.max(2, Math.round(2 * d));
        inset = frame + Math.max(1, Math.round(2 * d));
        int availW = w - 2 * Math.max(2, Math.round(3 * d)) - 2 * inset;
        int availH = h - hudH - softH - 2 * inset;
        cell = Math.max(4, Math.min(availW / Game.COLS, availH / Game.ROWS));
        fw = cell * Game.COLS;
        fh = cell * Game.ROWS;
        fx = (w - fw) / 2;
        fy = hudH + (h - hudH - softH - fh) / 2;
        dropBackdrop();
    }

    // ---------------- примитивы ----------------

    /** Горящий пиксель (прямоугольник) с тенью на подложке ЖК. */
    private void lit(Canvas c, int l, int t, int r, int b) {
        fill.setColor(shadow);
        c.drawRect(l + 1, t + 1, r + 1, b + 1, fill);
        fill.setColor(ink);
        c.drawRect(l, t, r, b, fill);
    }

    /** Рисует битовую маску cols×rows пикселями размера p (с зазором 1 px). */
    private void glyph(Canvas c, String bits, int cols, int x, int y, int p) {
        int s = Math.max(1, p - 1);
        for (int i = 0; i < bits.length(); i++) {
            if (bits.charAt(i) != '1') continue;
            int gx = x + (i % cols) * p, gy = y + (i / cols) * p;
            lit(c, gx, gy, gx + s, gy + s);
        }
    }

    /** @return ширина нарисованного числа. */
    private int digits(Canvas c, String num, int x, int y, int p) {
        for (int i = 0; i < num.length(); i++) {
            char ch = num.charAt(i);
            if (ch >= '0' && ch <= '9') glyph(c, DIGITS[ch - '0'], 3, x + i * 4 * p, y, p);
        }
        return num.length() * 4 * p - p;
    }

    private void frameBox(Canvas c, int l, int t, int r, int b) {
        lit(c, l, t, r, t + frame);
        lit(c, l, b - frame, r, b);
        lit(c, l, t, l + frame, b);
        lit(c, r - frame, t, r, b);
    }

    private void buildBackdrop() {
        backdrop = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
        Canvas c = new Canvas(backdrop);
        c.drawColor(bg);
        fill.setColor(ghost);
        int s = cell - 1;
        for (int y = 0; y < Game.ROWS; y++) {
            for (int x = 0; x < Game.COLS; x++) {
                int l = fx + x * cell, t = fy + y * cell;
                c.drawRect(l, t, l + s, t + s, fill);
            }
        }
        frameBox(c, fx - inset, fy - inset, fx + fw - 1 + inset, fy + fh - 1 + inset);
        fill.setColor(ink);
        int sy = h - softH;
        c.drawRect(fx - inset, sy, fx + fw - 1 + inset, sy + 1, fill);
    }

    // ---------------- отрисовка ----------------

    @Override
    protected void onDraw(Canvas c) {
        if (w == 0 || h == 0) return;
        if (backdrop == null) buildBackdrop();
        c.drawBitmap(backdrop, 0, 0, null);
        switch (state) {
            case MENU:
                drawTitle(c);
                drawMenu(c);
                break;
            case RECORDS:
                drawRecords(c);
                break;
            default:
                drawGame(c);
                if (state == PAUSE) {
                    drawBox(c, "ПАУЗА", "OK — дальше");
                } else if (state == OVER && game != null) {
                    drawBox(c, "КОНЕЦ ИГРЫ", "Счёт " + game.score,
                            newRecord ? "Новый рекорд!" : "Рекорд " + best[game.level]);
                }
        }
        drawHud(c);
        drawSoft(c);
    }

    private void drawGame(Canvas c) {
        Game g = game;
        if (g == null) return;
        if (g.food >= 0) sprite(c, g.food, FOOD);
        if (g.bonus >= 0 && (g.bonusLeft > 8 || (g.bonusLeft & 1) == 0)) sprite(c, g.bonus, BONUS);
        if (!snakeVisible) return;
        int s = cell - 1;
        for (int k = g.len - 1; k >= 0; k--) {
            int cc = g.cell(k);
            int l = fx + (cc % Game.COLS) * cell, t = fy + (cc / Game.COLS) * cell;
            lit(c, l, t, l + s, t + s);
            if (k == 0) { // глаз: вперёд по ходу и чуть влево от направления
                int e = Math.max(2, cell / 4);
                int fwd = s / 2 - e, side = e;
                int ex = l + (s - e) / 2 + Game.DX[g.dir] * fwd + Game.DY[g.dir] * side;
                int ey = t + (s - e) / 2 + Game.DY[g.dir] * fwd - Game.DX[g.dir] * side;
                fill.setColor(bg);
                c.drawRect(ex, ey, ex + e, ey + e, fill);
            }
        }
    }

    private void sprite(Canvas c, int cc, String bits) {
        int s = cell - 1, sub = Math.max(1, s / 3), off = (s - 3 * sub) / 2;
        glyph(c, bits, 3, fx + (cc % Game.COLS) * cell + off, fy + (cc / Game.COLS) * cell + off, sub);
    }

    private void drawHud(Canvas c) {
        int y = (hudH - 5 * px) / 2;
        int left = fx - inset, right = fx + fw - 1 + inset;
        text.setTextSize(14 * sp);
        text.setColor(ink);
        float base = y + 5 * px - 1;
        boolean menu = state == MENU || state == RECORDS;

        // слева: счёт (в меню — рекорд выбранной скорости)
        if (menu) {
            text.setTextAlign(Paint.Align.LEFT);
            c.drawText("РЕКОРД", left, base, text);
            digits(c, String.valueOf(best[speed]), left + (int) text.measureText("РЕКОРД ") , y, px);
        } else if (game != null) {
            digits(c, String.valueOf(game.score), left, y, px);
        }

        // справа: уровень
        int lvl = menu || game == null ? speed : game.level;
        int dx = right - 3 * px + 1;
        glyph(c, DIGITS[lvl], 3, dx, y, px);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText("УР", dx - px, base, text);

        // в центре: обратный отсчёт бонуса
        if (!menu && game != null && game.bonus >= 0) {
            int n = (game.bonusLeft + 1) / 2;
            int total = (Game.BONUS_TICKS + 1) / 2;
            int bx = (w - (total * px + 4 * px)) / 2;
            glyph(c, BONUS, 3, bx, y + px, px * 2 / 3 + 1);
            int s = Math.max(1, px - 1);
            for (int i = 0; i < n; i++) {
                int l = bx + 4 * px + i * px;
                lit(c, l, y + 2 * px, l + s, y + 2 * px + s);
            }
        }
    }

    private void drawSoft(Canvas c) {
        String l = "", m = "", r = "";
        switch (state) {
            case MENU:
                l = game != null && !game.over ? "Игра" : "";
                m = "Выбор";
                r = "Выход";
                break;
            case RECORDS:
                r = "Назад";
                break;
            case PLAY:
                l = "Меню"; m = "Пауза"; r = "Назад";
                break;
            case PAUSE:
                l = "Меню"; m = "Дальше"; r = "Назад";
                break;
            case OVER:
                l = "Меню"; m = "Ещё"; r = "Назад";
                break;
        }
        text.setTextSize(15 * sp);
        text.setColor(ink);
        float base = h - softH + (softH + text.getTextSize() * 0.7f) / 2f;
        text.setTextAlign(Paint.Align.LEFT);
        c.drawText(l, fx - inset, base, text);
        text.setTextAlign(Paint.Align.CENTER);
        c.drawText(m, w / 2f, base, text);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText(r, fx + fw - 1 + inset, base, text);
    }

    private int titleBottom(int p) {
        return fy + cell + 7 * p;
    }

    private int titlePixel() {
        return Math.max(2, Math.min(5, (fw - 2 * cell) / 35));
    }

    private void drawTitle(Canvas c) {
        int p = titlePixel();
        int x = (w - (TITLE.length * 6 - 1) * p) / 2, y = fy + cell;
        for (String g : TITLE) {
            glyph(c, g, 5, x, y, p);
            x += 6 * p;
        }
    }

    private void drawMenu(Canvas c) {
        text.setTextSize(16 * sp);
        int top = titleBottom(titlePixel()) + cell;
        int rowH = Math.round(text.getTextSize() * 1.9f);
        if (items.length > 0) rowH = Math.min(rowH, (fy + fh - cell / 2 - top) / items.length);
        int l = fx + cell / 2, r = fx + fw - cell / 2;
        for (int i = 0; i < items.length; i++) {
            int t = top + i * rowH;
            boolean on = i == sel;
            if (on) lit(c, l, t, r, t + rowH - 2);
            text.setColor(on ? bg : ink);
            float base = t + (rowH - 2) / 2f + text.getTextSize() * 0.36f;
            text.setTextAlign(Paint.Align.LEFT);
            c.drawText(items[i], l + 4 * d, base, text);
            if (values[i] != null) {
                text.setTextAlign(Paint.Align.RIGHT);
                c.drawText(values[i], r - 4 * d, base, text);
            }
        }
    }

    private void drawRecords(Canvas c) {
        text.setTextSize(17 * sp);
        text.setColor(ink);
        text.setTextAlign(Paint.Align.CENTER);
        int t = fy + cell;
        c.drawText("РЕКОРДЫ", w / 2f, t + text.getTextSize(), text);
        t += Math.round(text.getTextSize() * 1.6f);
        text.setTextSize(15 * sp);
        // Шрифт зависит от системного масштаба: строки ужимаются, чтобы все 9 влезли в рамку.
        int rowH = Math.min(Math.round(text.getTextSize() * 1.75f), (fy + fh - cell / 2 - t) / 9);
        if (rowH < text.getTextSize() * 1.25f) text.setTextSize(rowH / 1.25f);
        int l = fx + cell / 2, r = fx + fw - cell / 2;
        for (int lv = 1; lv <= 9; lv++) {
            boolean on = lv == speed;
            if (on) lit(c, l, t, r, t + rowH - 2);
            text.setColor(on ? bg : ink);
            float base = t + (rowH - 2) / 2f + text.getTextSize() * 0.36f;
            text.setTextAlign(Paint.Align.LEFT);
            c.drawText("Скорость " + lv, l + 4 * d, base, text);
            text.setTextAlign(Paint.Align.RIGHT);
            c.drawText(best[lv] > 0 ? String.valueOf(best[lv]) : "—", r - 4 * d, base, text);
            t += rowH;
        }
    }

    /** Окошко поверх поля: первая строка — заголовок. */
    private void drawBox(Canvas c, String... lines) {
        text.setTextSize(16 * sp);
        int lh = Math.round(text.getTextSize() * 1.7f);
        int bw = fw - 2 * cell, bh = lines.length * lh + 2 * cell;
        int l = (w - bw) / 2, t = fy + (fh - bh) / 2;
        fill.setColor(bg);
        c.drawRect(l, t, l + bw, t + bh, fill);
        frameBox(c, l, t, l + bw, t + bh);
        text.setTextAlign(Paint.Align.CENTER);
        text.setColor(ink);
        for (int i = 0; i < lines.length; i++) {
            text.setTextSize((i == 0 ? 18 : 15) * sp);
            float base = t + cell + i * lh + lh / 2f + text.getTextSize() * 0.36f;
            c.drawText(lines[i], w / 2f, base, text);
        }
    }
}
