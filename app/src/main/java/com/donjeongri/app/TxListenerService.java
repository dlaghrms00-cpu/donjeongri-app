package com.donjeongri.app;

import android.app.Notification;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 휴대폰 상단에 뜨는 알림 중 카드사·은행·페이·문자 앱이 보낸 결제·입출금 알림을 읽어
 * 가계부에 자동으로 기록해요. 승인취소 알림이 오면 원래 기록을 찾아 지워요.
 * 알림 내용은 휴대폰 밖으로 보내지 않아요.
 */
public class TxListenerService extends NotificationListenerService {

    public static final String ACTION_CHANGED = "com.donjeongri.app.CHANGED";
    private static final long DUP_WINDOW_MS = 3 * 60 * 1000;

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            if (sbn == null || getPackageName().equals(sbn.getPackageName())) return;
            Notification n = sbn.getNotification();
            if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0 || sbn.isOngoing()) return;

            Bundle e = n.extras;
            CharSequence title = e == null ? null : e.getCharSequence(Notification.EXTRA_TITLE);
            // 1) 금융 앱·문자 앱·카카오 알림톡이 보낸 알림만 읽어요. 대화 메시지는 건너뛰어요.
            if (!Parser.isFinancialSource(sbn.getPackageName(), title == null ? null : title.toString())) return;

            Parser.Result r = Parser.parse(textOf(e));
            if (r == null) return;

            Db db = Db.get(this);
            if ("cancel".equals(r.type)) {
                handleCancel(db, r);
                return;
            }

            // 2) 가맹점까지 보고 중복을 판단해요. 같은 금액이라도 가맹점이 다르면 둘 다 기록해요.
            if (db.recentDuplicate(r.type, r.amt, r.memo, DUP_WINDOW_MS)) return;

            LocalDateTime now = LocalDateTime.now();
            Db.Tx t = new Db.Tx();
            t.date = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
            t.time = now.format(DateTimeFormatter.ofPattern("HH:mm"));
            t.type = r.type;
            t.cat = r.cat;
            t.memo = r.memo;
            t.amt = r.amt;
            t.auto = true;
            // 사장님이 전에 이 가맹점·보낸 사람을 분류해 둔 적이 있으면 그 분류를 써요.
            Db.Rule rule = db.getRule(r.type, r.memo);
            if (rule != null) { t.cat = rule.cat; t.side = rule.side; t.fixed = rule.fixed; }
            db.insert(t);
            changed();
            Notifier.recorded(this, t);
            Notifier.checkBudget(this, db, t);
        } catch (Exception ignored) {
            // 알림 하나를 못 읽어도 서비스는 계속 돌아가야 해요.
        }
    }

    /** 3) 승인취소: 같은 취소 알림이 문자와 앱으로 두 번 와도 한 번만 처리해요. */
    private void handleCancel(Db db, Parser.Result r) {
        SharedPreferences p = getSharedPreferences("cancel", MODE_PRIVATE);
        long now = System.currentTimeMillis();
        String key = r.amt + "|" + (r.memo == null ? "" : r.memo);
        if (key.equals(p.getString("lastKey", "")) && now - p.getLong("lastAt", 0) < DUP_WINDOW_MS) return;
        p.edit().putString("lastKey", key).putLong("lastAt", now).apply();

        Db.Tx target = db.findCancelTarget(r.amt, r.memo);
        if (target == null) return;
        db.delete(target.id);
        changed();
        Notifier.canceled(this, target);
    }

    private void changed() {
        sendBroadcast(new Intent(ACTION_CHANGED).setPackage(getPackageName()));
    }

    private static String textOf(Bundle e) {
        if (e == null) return "";
        StringBuilder sb = new StringBuilder();
        append(sb, e.getCharSequence(Notification.EXTRA_TITLE));
        CharSequence big = e.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (big != null) append(sb, big);
        else append(sb, e.getCharSequence(Notification.EXTRA_TEXT));
        CharSequence[] lines = e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null) for (CharSequence l : lines) append(sb, l);
        return sb.toString();
    }

    private static void append(StringBuilder sb, CharSequence cs) {
        if (cs != null && cs.length() > 0) sb.append(cs).append('\n');
    }
}
