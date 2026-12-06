package com.donjeongri.app;

import android.app.Notification;
import android.content.Intent;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 휴대폰 상단에 뜨는 알림(카드 승인, 은행 입출금, 문자 알림 등)을 읽어
 * 금액이 있는 결제·입출금 알림이면 가계부에 자동으로 기록해요.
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

            String text = textOf(n.extras);
            Parser.Result r = Parser.parse(text);
            if (r == null) return;

            Db db = Db.get(this);
            if (db.recentDuplicate(r.type, r.amt, DUP_WINDOW_MS)) return;

            LocalDateTime now = LocalDateTime.now();
            Db.Tx t = new Db.Tx();
            t.date = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
            t.time = now.format(DateTimeFormatter.ofPattern("HH:mm"));
            t.type = r.type;
            t.cat = r.cat;
            t.memo = r.memo;
            t.amt = r.amt;
            t.auto = true;
            db.insert(t);
            sendBroadcast(new Intent(ACTION_CHANGED).setPackage(getPackageName()));
        } catch (Exception ignored) {
            // 알림 하나를 못 읽어도 서비스는 계속 돌아가야 해요.
        }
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
