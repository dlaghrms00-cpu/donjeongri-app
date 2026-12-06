package com.donjeongri.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import java.text.NumberFormat;
import java.util.Locale;
import java.util.Map;

/** 자동 기록·승인취소·예산 알림을 휴대폰 상단에 띄워요. */
public final class Notifier {

    public static final String EXTRA_TX = "txId";
    private static final String CH_AUTO = "auto";
    private static final String CH_BUDGET = "budget";
    private static final int ID_CANCEL = 1;

    private Notifier() {}

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) { return prefs(c).getBoolean("notify", true); }

    public static void setEnabled(Context c, boolean on) { prefs(c).edit().putBoolean("notify", on).apply(); }

    private static NotificationManager manager(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return null;
        if (nm.getNotificationChannel(CH_AUTO) == null) {
            nm.createNotificationChannel(new NotificationChannel(CH_AUTO, "자동 기록 알림", NotificationManager.IMPORTANCE_LOW));
        }
        if (nm.getNotificationChannel(CH_BUDGET) == null) {
            nm.createNotificationChannel(new NotificationChannel(CH_BUDGET, "예산 알림", NotificationManager.IMPORTANCE_DEFAULT));
        }
        return nm;
    }

    private static boolean allowed(Context c) {
        if (!enabled(c)) return false;
        return Build.VERSION.SDK_INT < 33
                || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private static PendingIntent open(Context c, long txId) {
        Intent i = new Intent(c, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (txId > 0) i.putExtra(EXTRA_TX, txId);
        return PendingIntent.getActivity(c, (int) (txId % Integer.MAX_VALUE), i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** "스타벅스 -12,500원 · 카페·간식" — 누르면 그 기록을 고치는 창이 열려요. */
    public static void recorded(Context c, Db.Tx t) {
        if (!allowed(c)) return;
        NotificationManager nm = manager(c);
        if (nm == null) return;
        boolean in = "in".equals(t.type);
        String name = (t.memo == null || t.memo.isEmpty()) ? t.cat : t.memo;
        Notification n = new Notification.Builder(c, CH_AUTO)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("가계부에 기록했어요")
                .setContentText(name + " " + (in ? "+" : "-") + won(t.amt) + " · " + t.cat + " (눌러서 고치기)")
                .setContentIntent(open(c, t.id))
                .setAutoCancel(true)
                .build();
        nm.notify((int) (t.id % Integer.MAX_VALUE) + 100, n);
    }

    public static void canceled(Context c, Db.Tx t) {
        if (!allowed(c)) return;
        NotificationManager nm = manager(c);
        if (nm == null) return;
        String name = (t.memo == null || t.memo.isEmpty()) ? t.cat : t.memo;
        Notification n = new Notification.Builder(c, CH_AUTO)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("승인취소로 기록을 지웠어요")
                .setContentText(t.date + " " + name + " -" + won(t.amt))
                .setContentIntent(open(c, 0))
                .setAutoCancel(true)
                .build();
        nm.notify(ID_CANCEL, n);
    }

    /**
     * 지출이 추가된 뒤 그 분류의 이번 달 예산을 확인해요.
     * 80%와 100%를 처음 넘을 때 한 번씩만 알려요.
     */
    public static void checkBudget(Context c, Db db, Db.Tx t) {
        if (!"out".equals(t.type) || t.date == null || t.date.length() < 7) return;
        Long budget = db.budgets().get(t.cat);
        if (budget == null || budget <= 0) return;
        String ym = t.date.substring(0, 7);
        Map<String, Long> spent = db.spentByCat(ym);
        long s = spent.containsKey(t.cat) ? spent.get(t.cat) : 0;
        int pct = (int) Math.min(999, s * 100 / budget);
        int level = pct >= 100 ? 100 : (pct >= 80 ? 80 : 0);
        if (level == 0) return;
        SharedPreferences p = c.getSharedPreferences("budgetAlerts", Context.MODE_PRIVATE);
        String key = ym + "|" + t.cat;
        if (p.getInt(key, 0) >= level) return;
        p.edit().putInt(key, level).apply();
        if (!allowed(c)) return;
        NotificationManager nm = manager(c);
        if (nm == null) return;
        String title = level >= 100 ? t.cat + " 예산을 넘었어요" : t.cat + " 예산의 " + pct + "%를 썼어요";
        Notification n = new Notification.Builder(c, CH_BUDGET)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(won(s) + " / " + won(budget) + " (" + ym.substring(5) + "월)")
                .setContentIntent(open(c, 0))
                .setAutoCancel(true)
                .build();
        nm.notify(("b" + key).hashCode(), n);
    }

    static String won(long n) {
        return (n < 0 ? "-" : "") + NumberFormat.getInstance(Locale.KOREA).format(Math.abs(n)) + "원";
    }
}
