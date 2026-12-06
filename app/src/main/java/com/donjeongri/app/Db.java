package com.donjeongri.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 기록을 휴대폰 안의 SQLite에 저장해요.
 * 버전 2: 고정지출 표시, 가맹점별 분류 규칙(학습), 분류별 예산을 추가했어요.
 */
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
        public boolean fixed; // 매달 나가는 돈 (고정지출)

        public Tx copy() {
            Tx t = new Tx();
            t.id = id; t.date = date; t.time = time; t.type = type; t.cat = cat; t.memo = memo;
            t.amt = amt; t.side = side; t.auto = auto; t.fixed = fixed;
            return t;
        }
    }

    /** 가맹점(또는 보낸 사람)별로 사장님이 정해 둔 분류 */
    public static final class Rule {
        public String key, type, memo, cat;
        public boolean side, fixed;
    }

    private static Db instance;

    public static synchronized Db get(Context c) {
        if (instance == null) instance = new Db(c.getApplicationContext());
        return instance;
    }

    private Db(Context c) { super(c, "donjeongri.db", null, 2); }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE tx (id INTEGER PRIMARY KEY AUTOINCREMENT, date TEXT NOT NULL, time TEXT, type TEXT NOT NULL, cat TEXT, memo TEXT, amt INTEGER NOT NULL, side INTEGER DEFAULT 0, auto INTEGER DEFAULT 0, created INTEGER, fixed INTEGER DEFAULT 0)");
        db.execSQL("CREATE INDEX tx_date ON tx(date)");
        createV2Tables(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int o, int n) {
        if (o < 2) {
            db.execSQL("ALTER TABLE tx ADD COLUMN fixed INTEGER DEFAULT 0");
            createV2Tables(db);
        }
    }

    private static void createV2Tables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS rules (k TEXT PRIMARY KEY, type TEXT, memo TEXT, cat TEXT, side INTEGER DEFAULT 0, fixed INTEGER DEFAULT 0)");
        db.execSQL("CREATE TABLE IF NOT EXISTS budgets (cat TEXT PRIMARY KEY, amt INTEGER NOT NULL)");
    }

    // ---------- 기록 ----------

    public long insert(Tx t) {
        ContentValues v = values(t);
        v.put("created", System.currentTimeMillis());
        t.id = getWritableDatabase().insert("tx", null, v);
        return t.id;
    }

    public void update(Tx t) {
        getWritableDatabase().update("tx", values(t), "id=?", new String[]{String.valueOf(t.id)});
    }

    public void delete(long id) {
        getWritableDatabase().delete("tx", "id=?", new String[]{String.valueOf(id)});
    }

    public void deleteAll() {
        SQLiteDatabase w = getWritableDatabase();
        w.delete("tx", null, null);
        w.delete("rules", null, null);
        w.delete("budgets", null, null);
    }

    public Tx byId(long id) {
        List<Tx> l = query("SELECT * FROM tx WHERE id=?", new String[]{String.valueOf(id)});
        return l.isEmpty() ? null : l.get(0);
    }

    /** 백업을 불러올 때: 날짜·종류·금액·내용이 같은 기록이 이미 있는지 */
    public boolean exists(String date, String type, long amt, String memo) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT 1 FROM tx WHERE date=? AND type=? AND amt=? AND IFNULL(memo,'')=? LIMIT 1",
                new String[]{date, type, String.valueOf(amt), memo == null ? "" : memo})) {
            return c.moveToFirst();
        }
    }

    /**
     * 최근 몇 분 안에 같은 거래가 자동 기록됐는지 (문자와 앱 알림이 함께 올 때 중복 방지).
     * 종류·금액이 같고, 가맹점이 같거나 한쪽이 비어 있거나 한쪽이 다른 쪽을 포함하면 같은 거래로 봐요.
     */
    public boolean recentDuplicate(String type, long amt, String memo, long withinMs) {
        long since = System.currentTimeMillis() - withinMs;
        String m = memo == null ? "" : memo.trim();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT memo FROM tx WHERE type=? AND amt=? AND auto=1 AND created>=?",
                new String[]{type, String.valueOf(amt), String.valueOf(since)})) {
            while (c.moveToNext()) {
                String o = c.isNull(0) ? "" : c.getString(0).trim();
                if (m.isEmpty() || o.isEmpty() || m.contains(o) || o.contains(m)) return true;
            }
        }
        return false;
    }

    /**
     * 승인취소 알림에 맞는 원래 지출 기록을 찾아요.
     * 금액이 같은 최근 30일 안의 지출 중 가맹점이 같은 가장 최근 기록을 골라요.
     * 취소 알림에 가맹점이 없으면 같은 금액의 가장 최근 기록을 골라요.
     */
    public Tx findCancelTarget(long amt, String memo) {
        String since = LocalDate.now().minusDays(30).toString();
        String m = memo == null ? "" : memo.trim();
        List<Tx> list = query("SELECT * FROM tx WHERE type='out' AND amt=? AND date>=? ORDER BY date DESC, time DESC, id DESC",
                new String[]{String.valueOf(amt), since});
        if (list.isEmpty()) return null;
        if (m.isEmpty()) return list.get(0);
        for (Tx t : list) {
            String o = t.memo == null ? "" : t.memo.trim();
            if (!o.isEmpty() && (o.contains(m) || m.contains(o))) return t;
        }
        // 가맹점이 다른 기록은 지우지 않아요. 가맹점이 비어 있는 기록만 대신 골라요.
        for (Tx t : list) {
            if (t.memo == null || t.memo.trim().isEmpty()) return t;
        }
        return null;
    }

    public List<Tx> month(String ym) {
        return query("SELECT * FROM tx WHERE substr(date,1,7)=? ORDER BY date DESC, time DESC, id DESC", new String[]{ym});
    }

    public List<Tx> all() {
        return query("SELECT * FROM tx ORDER BY date, time, id", null);
    }

    /** 내용이나 분류에 검색어가 들어간 기록 (모든 달, 최근 300개) */
    public List<Tx> search(String q) {
        String like = "%" + q.replace("%", "").replace("_", "") + "%";
        return query("SELECT * FROM tx WHERE memo LIKE ? OR cat LIKE ? ORDER BY date DESC, time DESC, id DESC LIMIT 300",
                new String[]{like, like});
    }

    // ---------- 합계 ----------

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

    /** 한 해의 월별 [부업 수입, 부업 경비] (index 0 = 1월) */
    public long[][] sideByMonth(int year) {
        long[][] r = new long[12][2];
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT CAST(substr(date,6,2) AS INTEGER), type, cat, side, amt FROM tx WHERE substr(date,1,4)=?",
                new String[]{String.valueOf(year)})) {
            while (c.moveToNext()) {
                int m = c.getInt(0) - 1;
                if (m < 0 || m > 11) continue;
                if ("in".equals(c.getString(1)) && "부업".equals(c.getString(2))) r[m][0] += c.getLong(4);
                if ("out".equals(c.getString(1)) && c.getInt(3) == 1) r[m][1] += c.getLong(4);
            }
        }
        return r;
    }

    /** 부업 수입·경비 기록 (한 해) */
    public List<Tx> sideRecords(int year) {
        return query("SELECT * FROM tx WHERE substr(date,1,4)=? AND ((type='in' AND cat='부업') OR (type='out' AND side=1)) ORDER BY date, time, id",
                new String[]{String.valueOf(year)});
    }

    /** 기록이 있는 해 (최근 순) */
    public List<Integer> years() {
        List<Integer> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT DISTINCT CAST(substr(date,1,4) AS INTEGER) y FROM tx ORDER BY y DESC", null)) {
            while (c.moveToNext()) l.add(c.getInt(0));
        }
        return l;
    }

    /** 여러 달의 지출 합계 (yyyy-MM → 합계) */
    public Map<String, Long> outByMonth(String fromYm, String toYm) {
        Map<String, Long> m = new HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT substr(date,1,7) ym, SUM(amt) FROM tx WHERE type='out' AND substr(date,1,7) BETWEEN ? AND ? GROUP BY ym",
                new String[]{fromYm, toYm})) {
            while (c.moveToNext()) m.put(c.getString(0), c.getLong(1));
        }
        return m;
    }

    /** 한 달의 분류별 지출 */
    public Map<String, Long> spentByCat(String ym) {
        Map<String, Long> m = new HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT cat, SUM(amt) FROM tx WHERE type='out' AND substr(date,1,7)=? GROUP BY cat", new String[]{ym})) {
            while (c.moveToNext()) m.put(c.getString(0), c.getLong(1));
        }
        return m;
    }

    // ---------- 분류 규칙 (학습) ----------

    public static String ruleKey(String type, String memo) {
        return type + "|" + (memo == null ? "" : memo.trim());
    }

    public Rule getRule(String type, String memo) {
        if (memo == null || memo.trim().isEmpty()) return null;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT k, type, memo, cat, side, fixed FROM rules WHERE k=?", new String[]{ruleKey(type, memo)})) {
            return c.moveToFirst() ? rule(c) : null;
        }
    }

    /** 사장님이 저장한 분류를 기억해요. 다음에 같은 가맹점·보낸 사람이면 자동으로 이 분류로 적어요. */
    public void putRule(String type, String memo, String cat, boolean side, boolean fixed) {
        if (memo == null || memo.trim().isEmpty() || cat == null) return;
        ContentValues v = new ContentValues();
        v.put("k", ruleKey(type, memo));
        v.put("type", type);
        v.put("memo", memo.trim());
        v.put("cat", cat);
        v.put("side", side ? 1 : 0);
        v.put("fixed", fixed ? 1 : 0);
        getWritableDatabase().insertWithOnConflict("rules", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public List<Rule> rules() {
        List<Rule> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT k, type, memo, cat, side, fixed FROM rules ORDER BY memo", null)) {
            while (c.moveToNext()) l.add(rule(c));
        }
        return l;
    }

    public void deleteRule(String key) {
        getWritableDatabase().delete("rules", "k=?", new String[]{key});
    }

    private static Rule rule(Cursor c) {
        Rule r = new Rule();
        r.key = c.getString(0); r.type = c.getString(1); r.memo = c.getString(2); r.cat = c.getString(3);
        r.side = c.getInt(4) == 1; r.fixed = c.getInt(5) == 1;
        return r;
    }

    // ---------- 예산 ----------

    public Map<String, Long> budgets() {
        Map<String, Long> m = new LinkedHashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT cat, amt FROM budgets", null)) {
            while (c.moveToNext()) m.put(c.getString(0), c.getLong(1));
        }
        return m;
    }

    public void setBudget(String cat, long amt) {
        if (amt <= 0) {
            getWritableDatabase().delete("budgets", "cat=?", new String[]{cat});
            return;
        }
        ContentValues v = new ContentValues();
        v.put("cat", cat);
        v.put("amt", amt);
        getWritableDatabase().insertWithOnConflict("budgets", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    // ---------- 내부 ----------

    private List<Tx> query(String sql, String[] args) {
        List<Tx> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(sql, args)) {
            int iFixed = c.getColumnIndex("fixed");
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
                t.fixed = iFixed >= 0 && c.getInt(iFixed) == 1;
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
        v.put("fixed", t.fixed ? 1 : 0);
        return v;
    }
}
