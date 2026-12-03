package io.github.keysnake;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

/**
 * «Режим мыши» прошивки CT07 (MouseObserverController в system_server).
 * Прошивка включает курсор вместо D-pad для пакетов из Settings.Global "mouse_support_list"
 * и сама дописывает туда каждое установленное/обновлённое приложение. Решение принимается
 * в момент, когда активити выходит на передний план, и потом не пересматривается.
 *
 * Поэтому: (1) сразу после обновления вычеркиваем себя (UpdateReceiver),
 * (2) при каждом показе проверяем ещё раз, и если пришлось вычёркивать, пока мы на экране, —
 * перезапускаем активити, чтобы прошивка пересчитала режим.
 * Нужен WRITE_SECURE_SETTINGS (выдаётся через adb, см. install.sh); без него ничего не делаем.
 */
final class MouseMode {
    static final String KEY = "mouse_support_list";
    static final Uri URI = Settings.Global.getUriFor(KEY);

    private MouseMode() {}

    /** @return true, если пакет был в списке и его удалось убрать. */
    static boolean removeSelf(Context ctx) {
        try {
            ContentResolver cr = ctx.getContentResolver();
            String self = ctx.getPackageName();
            String v = Settings.Global.getString(cr, KEY);
            if (v == null) return false;
            StringBuilder sb = new StringBuilder();
            boolean found = false;
            for (String p : v.split(",")) {
                if (p.trim().equals(self)) { found = true; continue; }
                if (!p.isEmpty()) sb.append(p).append(',');
            }
            if (found) Settings.Global.putString(cr, KEY, sb.toString());
            return found;
        } catch (Exception e) {
            return false; // нет разрешения
        }
    }

    /** Срабатывает сразу после обновления приложения — раньше, чем его откроют. */
    public static final class UpdateReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            removeSelf(c);
        }
    }
}
