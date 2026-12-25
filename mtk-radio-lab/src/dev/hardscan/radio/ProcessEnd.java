package dev.hardscan.radio;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Why Android ended the app the last times: the only witness when a recording stops together with the process. */
final class ProcessEnd {
    private ProcessEnd() {}

    static JSONArray lastRuns(Context context) {
        JSONArray all = new JSONArray();
        try {
            for (ApplicationExitInfo e : context.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null, 0, 5))
                all.put(new JSONObject().put("timeMs", e.getTimestamp()).put("reason", e.getReason()).put("name", name(e.getReason()))
                    .put("status", e.getStatus()).put("importance", e.getImportance()).put("pssKb", e.getPss()).put("text", e.getDescription()));
        } catch (RuntimeException | JSONException ignored) { }
        return all;
    }

    /** The end of the process that was recording at sinceMs, in words; empty when Android does not tell. */
    static String after(Context context, long sinceMs) {
        String found = "";
        try {
            for (ApplicationExitInfo e : context.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null, 0, 10))
                if (e.getTimestamp() >= sinceMs) found = name(e.getReason());
        } catch (RuntimeException ignored) { }
        return found;
    }

    static String name(int reason) {
        switch (reason) {
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "телефону не хватило памяти";
            case ApplicationExitInfo.REASON_CRASH: return "ошибка в приложении";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "ошибка в системной части приложения";
            case ApplicationExitInfo.REASON_ANR: return "приложение не отвечало";
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "система сочла расход ресурсов слишком большим";
            case ApplicationExitInfo.REASON_USER_REQUESTED: return "приложение закрыто пользователем или системной очисткой";
            case ApplicationExitInfo.REASON_USER_STOPPED: return "остановлен профиль пользователя";
            case ApplicationExitInfo.REASON_PERMISSION_CHANGE: return "изменены разрешения приложения";
            case ApplicationExitInfo.REASON_SIGNALED: return "система остановила процесс (сигнал)";
            case ApplicationExitInfo.REASON_EXIT_SELF: return "приложение завершилось само";
            case 14: return "система не смогла разморозить приложение";
            case 16: return "приложение обновлено";
            default: return "причина Android " + reason;
        }
    }
}
