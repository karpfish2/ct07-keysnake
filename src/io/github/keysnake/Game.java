package io.github.keysnake;

import java.util.Random;

/**
 * Логика змейки без отрисовки. Поле COLS×ROWS, края — стена.
 * Тело — кольцевой буфер индексов клеток (голова в body[head]), занятость — boolean[] для O(1) проверки.
 * Каждая BONUS_EVERY-я съеденная еда выпускает бонус на BONUS_TICKS ходов: чем раньше съеден, тем больше очков.
 */
final class Game {
    static final int COLS = 20, ROWS = 24, CAP = COLS * ROWS;
    static final int UP = 0, RIGHT = 1, DOWN = 2, LEFT = 3;
    static final int[] DX = {0, 1, 0, -1}, DY = {-1, 0, 1, 0};
    static final int BONUS_EVERY = 5, BONUS_TICKS = 28;

    final int level;
    final int[] body = new int[CAP];
    final boolean[] occ = new boolean[CAP];
    int head, len, dir = RIGHT, food = -1, bonus = -1, bonusLeft, eaten, score;
    boolean over;

    /** Повороты, нажатые быстрее одного хода: применяются по одному за ход. */
    private final int[] turns = new int[2];
    private int nTurns;
    private final Random rnd = new Random();

    Game(int level) {
        this.level = Math.max(1, Math.min(9, level));
        head = CAP - 1;
    }

    void start() {
        int y = ROWS / 2, x0 = COLS / 2 - 4;
        for (int i = 0; i < 4; i++) push(y * COLS + x0 + i);
        dir = RIGHT;
        spawnFood();
    }

    /** Длительность хода, мс: уровень 1 — 360, уровень 9 — 80. */
    int delay() {
        return 360 - 35 * (level - 1);
    }

    /** k-я клетка тела, 0 — голова. */
    int cell(int k) {
        return body[(head - k + CAP) % CAP];
    }

    private void push(int c) {
        head = (head + 1) % CAP;
        body[head] = c;
        occ[c] = true;
        len++;
    }

    void turn(int d) {
        int last = nTurns > 0 ? turns[nTurns - 1] : dir;
        if (d == last || d == (last + 2) % 4 || nTurns == turns.length) return; // разворот назад запрещён
        turns[nTurns++] = d;
    }

    /** Один ход. После него проверяй {@link #over}. */
    void step() {
        if (over) return;
        if (nTurns > 0) {
            dir = turns[0];
            turns[0] = turns[1];
            nTurns--;
        }
        int h = body[head];
        int x = h % COLS + DX[dir], y = h / COLS + DY[dir];
        if (x < 0 || y < 0 || x >= COLS || y >= ROWS) {
            over = true;
            return;
        }
        int c = y * COLS + x;
        boolean eat = c == food;
        int tail = cell(len - 1);
        // В клетку хвоста можно: он уходит в этот же ход (если змейка не растёт).
        if (occ[c] && (eat || c != tail)) {
            over = true;
            return;
        }
        if (!eat) {
            occ[tail] = false;
            len--;
        }
        push(c);
        if (bonus >= 0) {
            if (c == bonus) {
                score += 5 * level + bonusLeft;
                bonus = -1;
            } else if (--bonusLeft <= 0) {
                bonus = -1;
            }
        }
        if (eat) {
            eaten++;
            score += level;
            food = -1;
            if (eaten % BONUS_EVERY == 0 && bonus < 0) {
                bonus = randomFree();
                bonusLeft = BONUS_TICKS;
            }
            spawnFood();
            if (food < 0) over = true; // поле заполнено целиком
        }
    }

    private void spawnFood() {
        food = randomFree();
    }

    private int randomFree() {
        int free = CAP - len - (food >= 0 ? 1 : 0) - (bonus >= 0 ? 1 : 0);
        if (free <= 0) return -1;
        int k = rnd.nextInt(free);
        for (int c = 0; c < CAP; c++) {
            if (occ[c] || c == food || c == bonus) continue;
            if (k-- == 0) return c;
        }
        return -1;
    }

    // ---------------- сохранение (игра переживает сворачивание и убийство процесса) ----------------

    String save() {
        StringBuilder sb = new StringBuilder(16 + len * 4);
        sb.append("1,").append(level).append(',').append(dir).append(',').append(food).append(',')
                .append(bonus).append(',').append(bonusLeft).append(',').append(eaten).append(',')
                .append(score).append(',').append(len);
        for (int k = len - 1; k >= 0; k--) sb.append(',').append(cell(k)); // от хвоста к голове
        return sb.toString();
    }

    static Game load(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            String[] p = s.split(",");
            if (!"1".equals(p[0])) return null;
            Game g = new Game(Integer.parseInt(p[1]));
            g.dir = Integer.parseInt(p[2]) & 3;
            int food = Integer.parseInt(p[3]);
            int bonus = Integer.parseInt(p[4]);
            g.bonusLeft = Integer.parseInt(p[5]);
            g.eaten = Integer.parseInt(p[6]);
            g.score = Integer.parseInt(p[7]);
            int n = Integer.parseInt(p[8]);
            if (n < 2 || n > CAP || p.length != 9 + n) return null;
            for (int i = 0; i < n; i++) {
                int c = Integer.parseInt(p[9 + i]);
                if (c < 0 || c >= CAP || g.occ[c]) return null;
                g.push(c);
            }
            g.food = food >= 0 && food < CAP && !g.occ[food] ? food : -1;
            g.bonus = bonus >= 0 && bonus < CAP && !g.occ[bonus] && bonus != g.food && g.bonusLeft > 0 ? bonus : -1;
            if (g.food < 0) g.spawnFood();
            return g;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
