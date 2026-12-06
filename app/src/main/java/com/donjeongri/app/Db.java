package com.donjeongri.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** 기록을 휴대폰 안의 SQLite에 저장해요. */
public final class Db extends SQLiteOpenHelper {

    public static final String[] OUT_CATS = {"식비", "카페·간식", "교통", "주거·관리비", "통신", "쇼핑", "문화·여가", "경조사", "업무·부업", "기타"};
    public static final String[] IN_CATS = {"월급", "부업", "용돈·기타"};

    public static final class Tx {
        public long id;
        public String date;   // yyyy-MM-dd
        public String time;   // HH:mm
        public String type;   // out / in
        public String cat;
        public String memo;
        public long amt;
        public boolean side;  // 부업 경비
        public boolean auto;  // 알림에서 자동 기록
    }

    private static Db instance;

    public static synchronized Db get(Context c) {
        if (instance == null) instance = new Db(c.getApplicationContext());
        return instance;
    }

    private Db(Context c) { super(c, "donjeongri.db", null, 1); }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE tx (id INTEGER PRIMARY KEY AUTOINCREMENT, date TEXT NOT NULL, time TEXT, type TEXT NOT NULL, cat TEXT, memo TEXT, amt INTEGER NOT NULL, side INTEGER DEFAULT 0, auto INTEGER DEFAULT 0, created INTEGER)");
        db.execSQL("CREATE INDEX tx_date ON tx(date)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int o, int n) {}

    public long insert(Tx t) {
        ContentValues v = values(t);
        v.put("created", System.currentTimeMillis());
        return getWritableDatabase().insert("tx", null, v);
    }

    public void update(Tx t) {
        getWritableDatabase().update("tx", values(t), "id=?", new String[]{String.valueOf(t.id)});
    }

    public void delete(long id) {
        getWritableDatabase().delete("tx", "id=?", new String[]{String.valueOf(id)});
    }

    public void deleteAll() { getWritableDatabase().delete("tx", null, null); }

    /** 같은 금액·종류가 최근 몇 분 안에 자동 기록됐는지 (문자와 앱 알림이 함께 올 때 중복 방지) */
    public boolean recentDuplicate(String type, long amt, long withinMs) {
        long since = System.currentTimeMillis() - withinMs;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT 1 FROM tx WHERE type=? AND amt=? AND auto=1 AND created>=? LIMIT 1",
                new String[]{type, String.valueOf(amt), String.valueOf(since)})) {
            return c.moveToFirst();
        }
    }

    public List<Tx> month(String ym) {
        return query("SELECT * FROM tx WHERE substr(date,1,7)=? ORDER BY date DESC, time DESC, id DESC", new String[]{ym});
    }

    public List<Tx> all() {
        return query("SELECT * FROM tx ORDER BY date, time, id", null);
    }

    /** 올해 1월부터 ym 달까지 [부업 수입, 부업 경비] */
    public long[] sideTotals(String ym) {
        String from = ym.substring(0, 4) + "-01";
        long in = 0, out = 0;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT type, cat, side, amt FROM tx WHERE substr(date,1,7) BETWEEN ? AND ?", new String[]{from, ym})) {
            while (c.moveToNext()) {
                if ("in".equals(c.getString(0)) && "부업".equals(c.getString(1))) in += c.getLong(3);
                if ("out".equals(c.getString(0)) && c.getInt(2) == 1) out += c.getLong(3);
            }
        }
        return new long[]{in, out};
    }

    private List<Tx> query(String sql, String[] args) {
        List<Tx> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(sql, args)) {
            while (c.moveToNext()) {
                Tx t = new Tx();
                t.id = c.getLong(c.getColumnIndexOrThrow("id"));
                t.date = c.getString(c.getColumnIndexOrThrow("date"));
                t.time = c.getString(c.getColumnIndexOrThrow("time"));
                t.type = c.getString(c.getColumnIndexOrThrow("type"));
                t.cat = c.getString(c.getColumnIndexOrThrow("cat"));
                t.memo = c.getString(c.getColumnIndexOrThrow("memo"));
                t.amt = c.getLong(c.getColumnIndexOrThrow("amt"));
                t.side = c.getInt(c.getColumnIndexOrThrow("side")) == 1;
                t.auto = c.getInt(c.getColumnIndexOrThrow("auto")) == 1;
                list.add(t);
            }
        }
        return list;
    }

    private static ContentValues values(Tx t) {
        ContentValues v = new ContentValues();
        v.put("date", t.date);
        v.put("time", t.time);
        v.put("type", t.type);
        v.put("cat", t.cat);
        v.put("memo", t.memo);
        v.put("amt", t.amt);
        v.put("side", t.side ? 1 : 0);
        v.put("auto", t.auto ? 1 : 0);
        return v;
    }
}
