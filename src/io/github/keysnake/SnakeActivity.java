package io.github.keysnake;

import android.app.Activity;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.view.KeyEvent;
import android.view.WindowManager;

/**
 * Ретро-змейка для кнопочного CT07.
 *   D-pad или 2/4/6/8 — направление, OK или 5 — пауза, зелёная — новая игра,
 *   левая софт — меню, правая софт — пауза и меню (в меню — выход).
 * Игра сохраняется при сворачивании и после убийства процесса продолжается с паузы.
 */
public final class SnakeActivity extends Activity {
    private static final int M_CONTINUE = 0, M_NEW = 1, M_SPEED = 2, M_PALETTE = 3, M_RECORDS = 4, M_EXIT = 5;
    private static final int START_DELAY = 500, BLINK_MS = 180, BLINKS = 6;

    private SnakeView view;
    private Game game;
    private SharedPreferences prefs;
    private int palette, keySeed, blinks;
    private int[] menuIds = new int[0];
    private final Handler handler = new Handler();

    private final ContentObserver mouseObserver = new ContentObserver(handler) {
        @Override
        public void onChange(boolean self) {
            MouseMode.removeSelf(SnakeActivity.this);
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (view.state != SnakeView.PLAY || game == null) return;
            game.step();
            if (game.over) startDying();
            else handler.postDelayed(this, game.delay());
            view.invalidate();
        }
    };

    private final Runnable blink = new Runnable() {
        @Override
        public void run() {
            if (view.state != SnakeView.DYING) return;
            view.snakeVisible = !view.snakeVisible;
            view.invalidate();
            if (++blinks < BLINKS) handler.postDelayed(this, BLINK_MS);
            else finishGame();
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        MouseMode.removeSelf(this);
        super.onCreate(b);
        prefs = getSharedPreferences("snake", MODE_PRIVATE);
        view = new SnakeView(this);
        view.setFocusable(false); // все клавиши приходят в onKeyDown активити
        setContentView(view);

        view.speed = clamp(prefs.getInt("speed", 5), 1, 9);
        palette = clamp(prefs.getInt("palette", 0), 0, SnakeView.PALETTE_NAMES.length - 1);
        for (int lv = 1; lv <= 9; lv++) view.best[lv] = prefs.getInt("best" + lv, 0);
        game = Game.load(prefs.getString("game", null));
        view.game = game;
        if (game != null) setState(SnakeView.PAUSE);
        else openMenu(M_NEW);
    }

    @Override
    protected void onResume() {
        super.onResume();
        MouseMode.removeSelf(this);
        getContentResolver().registerContentObserver(MouseMode.URI, false, mouseObserver);
        keySeed = ThemeColors.defaultSeed(this, 3);
        view.setPalette(palette, keySeed);
        if (view.state == SnakeView.DYING) finishGame();
    }

    @Override
    protected void onPause() {
        super.onPause();
        getContentResolver().unregisterContentObserver(mouseObserver);
        handler.removeCallbacks(tick);
        handler.removeCallbacks(blink);
        if (view.state == SnakeView.PLAY) setState(SnakeView.PAUSE);
        save();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        view.release();
    }

    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (!has) pause(); // шторка, входящий звонок, системный диалог
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN) view.release(); // подложка пересоздастся при показе
    }

    private void save() {
        SharedPreferences.Editor e = prefs.edit()
                .putInt("speed", view.speed)
                .putInt("palette", palette)
                .putString("game", game != null && !game.over ? game.save() : null);
        for (int lv = 1; lv <= 9; lv++) e.putInt("best" + lv, view.best[lv]);
        e.apply();
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ---------------- состояния ----------------

    private void setState(int s) {
        view.state = s;
        if (s == SnakeView.PLAY) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view.invalidate();
    }

    private boolean resumable() {
        return game != null && !game.over;
    }

    private void newGame() {
        handler.removeCallbacks(tick);
        handler.removeCallbacks(blink);
        game = new Game(view.speed);
        game.start();
        view.game = game;
        view.newRecord = false;
        view.snakeVisible = true;
        setState(SnakeView.PLAY);
        save(); // чтобы после внезапной смерти процесса не воскресла прошлая игра
        handler.postDelayed(tick, START_DELAY);
    }

    private void resume() {
        if (!resumable()) return;
        view.snakeVisible = true;
        setState(SnakeView.PLAY);
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, START_DELAY);
    }

    private void pause() {
        if (view.state != SnakeView.PLAY) return;
        handler.removeCallbacks(tick);
        setState(SnakeView.PAUSE);
        save(); // force-stop или выдернутая батарея не дают onPause
    }

    private void startDying() {
        blinks = 0;
        setState(SnakeView.DYING);
        handler.postDelayed(blink, BLINK_MS);
    }

    private void finishGame() {
        handler.removeCallbacks(blink);
        view.snakeVisible = true;
        int lv = game.level;
        view.newRecord = game.score > view.best[lv];
        if (view.newRecord) view.best[lv] = game.score;
        setState(SnakeView.OVER);
        save();
    }

    // ---------------- меню ----------------

    private void openMenu(int focus) {
        handler.removeCallbacks(tick);
        boolean can = resumable();
        int n = can ? 6 : 5;
        menuIds = new int[n];
        String[] items = new String[n], values = new String[n];
        int i = 0;
        if (can) menuIds[i++] = M_CONTINUE;
        menuIds[i++] = M_NEW;
        menuIds[i++] = M_SPEED;
        menuIds[i++] = M_PALETTE;
        menuIds[i++] = M_RECORDS;
        menuIds[i] = M_EXIT;
        view.sel = 0;
        for (i = 0; i < n; i++) {
            switch (menuIds[i]) {
                case M_CONTINUE: items[i] = "Продолжить"; break;
                case M_NEW: items[i] = "Новая игра"; break;
                case M_SPEED: items[i] = "Скорость"; values[i] = "< " + view.speed + " >"; break;
                case M_PALETTE: items[i] = "Экран"; values[i] = "< " + SnakeView.PALETTE_NAMES[palette] + " >"; break;
                case M_RECORDS: items[i] = "Рекорды"; break;
                case M_EXIT: items[i] = "Выход"; break;
            }
            if (menuIds[i] == focus) view.sel = i;
        }
        view.items = items;
        view.values = values;
        setState(SnakeView.MENU);
    }

    private void select(int id) {
        switch (id) {
            case M_CONTINUE: resume(); break;
            case M_NEW: newGame(); break;
            case M_SPEED:
            case M_PALETTE: adjust(id, 1); break;
            case M_RECORDS: setState(SnakeView.RECORDS); break;
            case M_EXIT: finish(); break;
        }
    }

    private void adjust(int id, int dir) {
        if (id == M_SPEED) {
            view.speed = (view.speed - 1 + dir + 9) % 9 + 1;
        } else if (id == M_PALETTE) {
            int n = SnakeView.PALETTE_NAMES.length;
            palette = (palette + dir + n) % n;
            view.setPalette(palette, keySeed);
        } else {
            return;
        }
        save();
        openMenu(id);
    }

    private boolean menuKeyDown(int code, KeyEvent e) {
        int n = menuIds.length;
        boolean first = e.getRepeatCount() == 0;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
                view.sel = (view.sel - 1 + n) % n;
                view.invalidate();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                view.sel = (view.sel + 1) % n;
                view.invalidate();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                adjust(menuIds[view.sel], -1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                adjust(menuIds[view.sel], 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (first) select(menuIds[view.sel]);
                return true;
        }
        if (code >= KeyEvent.KEYCODE_1 && code <= KeyEvent.KEYCODE_9) { // цифра = номер пункта
            int i = code - KeyEvent.KEYCODE_1;
            if (first && i < n) {
                view.sel = i;
                select(menuIds[i]);
            }
            return true;
        }
        return false;
    }

    // ---------------- клавиши ----------------

    private static int dirFor(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_2: return Game.UP;
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_6: return Game.RIGHT;
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_8: return Game.DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_4: return Game.LEFT;
            default: return -1;
        }
    }

    private static boolean isOk(int code) {
        return code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_5;
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        boolean first = e.getRepeatCount() == 0;
        if (code == KeyEvent.KEYCODE_CALL) {
            if (first && view.state != SnakeView.DYING) newGame();
            return true;
        }
        switch (view.state) {
            case SnakeView.MENU:
                if (menuKeyDown(code, e)) return true;
                break;
            case SnakeView.PLAY: {
                int dir = dirFor(code);
                if (dir >= 0) {
                    game.turn(dir);
                    return true;
                }
                if (isOk(code)) {
                    if (first) pause();
                    return true;
                }
                break;
            }
            case SnakeView.PAUSE: {
                int dir = dirFor(code);
                if (dir >= 0 || isOk(code)) {
                    if (first) {
                        if (dir >= 0) game.turn(dir);
                        resume();
                    }
                    return true;
                }
                break;
            }
            case SnakeView.OVER:
                if (isOk(code)) {
                    if (first) newGame();
                    return true;
                }
                break;
        }
        switch (code) {
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_SOFT_RIGHT:
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SOFT_LEFT:
            case KeyEvent.KEYCODE_STAR:
            case KeyEvent.KEYCODE_POUND:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                return true; // действие (если есть) — на onKeyUp
        }
        if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) return true;
        return super.onKeyDown(code, e);
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        switch (code) {
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_SOFT_RIGHT:
                if (e.isCanceled()) return true;
                switch (view.state) {
                    case SnakeView.MENU: finish(); break;
                    case SnakeView.RECORDS: openMenu(M_RECORDS); break;
                    case SnakeView.PLAY:
                    case SnakeView.PAUSE:
                    case SnakeView.OVER: pause(); openMenu(M_CONTINUE); break;
                }
                return true;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SOFT_LEFT:
                switch (view.state) {
                    case SnakeView.MENU: if (resumable()) setState(SnakeView.PAUSE); break;
                    case SnakeView.RECORDS: openMenu(M_RECORDS); break;
                    case SnakeView.PLAY:
                    case SnakeView.PAUSE:
                    case SnakeView.OVER: pause(); openMenu(M_CONTINUE); break;
                }
                return true;
            case KeyEvent.KEYCODE_CALL:
                return true; // иначе PhoneWindow откроет звонилку
        }
        return super.onKeyUp(code, e);
    }
}
