package com.donjeongri.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int GREEN = Color.parseColor("#1F6B4F");
    private static final int BG = Color.parseColor("#F6F5F0");
    private static final int INK = Color.parseColor("#17212B");
    private static final int MUTED = Color.parseColor("#5B6470");
    private static final int WARN = Color.parseColor("#B4441F");
    private static final int REQ_EXPORT = 7;

    private Db db;
    private YearMonth cur = YearMonth.now();
    private final List<Db.Tx> items = new ArrayList<>();
    private TextView monthLabel, leftTv, inTv, outTv, sInTv, sOutTv, sNetTv, emptyTv;
    private LinearLayout permBanner, topBar, bottomBar;
    private TxAdapter adapter;
    private String pendingCsv;

    private final BroadcastReceiver changed = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { refresh(); }
    };

    @Override
    protected void onCreate(Bundle s) {
        super.onCreate(s);
        db = Db.get(this);
        View root = buildUi();
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            // 화면을 끝까지 쓰고, 상태 표시줄·내비게이션 바만큼 위아래 여백을 줘요 (Android 15 대응).
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets i = insets.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.ime());
                topBar.setPadding(dp(8), dp(8) + i.top, dp(8), dp(8));
                bottomBar.setPadding(dp(12), dp(8), dp(12), dp(12) + i.bottom);
                return insets;
            });
        } else {
            getWindow().setStatusBarColor(GREEN);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(TxListenerService.ACTION_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(changed, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(changed, f);
        permBanner.setVisibility(listenerEnabled() ? View.GONE : View.VISIBLE);
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try { unregisterReceiver(changed); } catch (Exception ignored) {}
    }

    // ---------- 화면 구성 ----------

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // 상단: 월 이동
        LinearLayout top = row();
        topBar = top;
        top.setBackgroundColor(GREEN);
        top.setPadding(dp(8), dp(8), dp(8), dp(8));
        Button prev = flatButton("‹", Color.WHITE);
        Button next = flatButton("›", Color.WHITE);
        prev.setContentDescription("이전 달");
        next.setContentDescription("다음 달");
        monthLabel = text("", 18, Color.WHITE, true);
        monthLabel.setGravity(Gravity.CENTER);
        top.addView(prev, new LinearLayout.LayoutParams(dp(56), dp(48)));
        top.addView(monthLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        top.addView(next, new LinearLayout.LayoutParams(dp(56), dp(48)));
        prev.setOnClickListener(v -> { cur = cur.minusMonths(1); refresh(); });
        next.setOnClickListener(v -> { cur = cur.plusMonths(1); refresh(); });
        root.addView(top);

        // 목록 + 머리말(요약)
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setPadding(dp(16), 0, dp(16), dp(16));
        list.setClipToPadding(false);
        list.addHeaderView(buildHeader(), null, false);
        adapter = new TxAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> {
            int i = pos - list.getHeaderViewsCount();
            if (i >= 0 && i < items.size()) openEditor(items.get(i));
        });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // 하단 버튼
        LinearLayout bottom = row();
        bottomBar = bottom;
        bottom.setPadding(dp(12), dp(8), dp(12), dp(12));
        bottom.setBackgroundColor(Color.WHITE);
        Button add = solidButton("+ 직접 기록");
        Button paste = outlineButton("알림 붙여넣기");
        Button more = outlineButton("더보기");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(52), 1);
        lp.setMargins(dp(4), 0, dp(4), 0);
        bottom.addView(add, lp);
        bottom.addView(paste, new LinearLayout.LayoutParams(lp));
        bottom.addView(more, new LinearLayout.LayoutParams(lp));
        add.setOnClickListener(v -> openEditor(null));
        paste.setOnClickListener(v -> pasteFromClipboard());
        more.setOnClickListener(this::showMore);
        root.addView(bottom);
        return root;
    }

    private View buildHeader() {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.VERTICAL);
        h.setPadding(0, dp(12), 0, dp(4));

        // 권한 안내
        permBanner = new LinearLayout(this);
        permBanner.setOrientation(LinearLayout.VERTICAL);
        permBanner.setPadding(dp(16), dp(14), dp(16), dp(14));
        permBanner.setBackground(round(Color.parseColor("#FFF4E5"), 16));
        permBanner.addView(text("자동 기록을 켜 주세요", 16, INK, true));
        TextView pd = text("카드·은행 알림을 읽어 결제와 입출금을 자동으로 적으려면 '알림 접근' 권한이 필요해요. 알림 내용은 휴대폰 밖으로 나가지 않아요.", 14, MUTED, false);
        pd.setPadding(0, dp(6), 0, dp(10));
        permBanner.addView(pd);
        Button grant = solidButton("권한 설정 열기");
        grant.setOnClickListener(v -> openListenerSettings());
        permBanner.addView(grant, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        h.addView(permBanner, marginBottom(12));

        // 이번 달 요약
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(20), dp(18), dp(20), dp(18));
        hero.setBackground(round(GREEN, 20));
        hero.addView(text("이번 달 남은 돈", 14, Color.parseColor("#D8EBE2"), false));
        leftTv = text("0원", 34, Color.WHITE, true);
        hero.addView(leftTv);
        LinearLayout duo = row();
        duo.setPadding(0, dp(10), 0, 0);
        LinearLayout inBox = statBox("수입"); inTv = (TextView) inBox.getChildAt(1);
        LinearLayout outBox = statBox("지출"); outTv = (TextView) outBox.getChildAt(1);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        half.setMargins(0, 0, dp(8), 0);
        duo.addView(inBox, half);
        duo.addView(outBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        hero.addView(duo);
        h.addView(hero, marginBottom(12));

        // 부업 정리
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setPadding(dp(16), dp(14), dp(16), dp(14));
        side.setBackground(round(Color.WHITE, 16));
        side.addView(text("부업 정리 (올해 1월~이번 달)", 15, INK, true));
        LinearLayout three = row();
        three.setPadding(0, dp(8), 0, 0);
        sInTv = miniStat(three, "부업 수입");
        sOutTv = miniStat(three, "부업 경비");
        sNetTv = miniStat(three, "순수익");
        side.addView(three);
        TextView hint = text("부업 수입은 분류를 '부업'으로, 경비는 '부업 경비'에 체크하면 모여요. 세무 자문은 아니에요.", 12, MUTED, false);
        hint.setPadding(0, dp(8), 0, 0);
        side.addView(hint);
        h.addView(side, marginBottom(16));

        h.addView(text("내역", 16, INK, true));
        emptyTv = text("아직 이 달의 기록이 없어요. 카드를 쓰면 알림을 읽어 자동으로 적히고, 아래 버튼으로 직접 적을 수도 있어요.", 14, MUTED, false);
        emptyTv.setPadding(0, dp(12), 0, dp(12));
        h.addView(emptyTv);
        return h;
    }

    // ---------- 데이터 ----------

    private void refresh() {
        monthLabel.setText(cur.getYear() + "년 " + cur.getMonthValue() + "월");
        String ym = cur.toString();
        items.clear();
        items.addAll(db.month(ym));
        long in = 0, out = 0;
        for (Db.Tx t : items) { if ("in".equals(t.type)) in += t.amt; else out += t.amt; }
        leftTv.setText(won(in - out));
        inTv.setText(won(in));
        outTv.setText(won(out));
        long[] s = db.sideTotals(ym);
        sInTv.setText(won(s[0]));
        sOutTv.setText(won(s[1]));
        sNetTv.setText(won(s[0] - s[1]));
        emptyTv.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }

    private void pasteFromClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        ClipData clip = cm == null ? null : cm.getPrimaryClip();
        CharSequence txt = (clip != null && clip.getItemCount() > 0) ? clip.getItemAt(0).coerceToText(this) : null;
        if (txt == null || txt.length() == 0) { toast("먼저 알림이나 문자를 길게 눌러 복사해 주세요."); return; }
        Parser.Result r = Parser.parse(txt.toString());
        if (r == null) { toast("금액이나 결제·입금 내용을 찾지 못했어요. 직접 적어 주세요."); openEditor(null); return; }
        if ("cancel".equals(r.type)) {
            Db.Tx target = db.findCancelTarget(r.amt, r.memo);
            if (target == null) { toast("승인취소 알림이에요. 지울 원래 기록을 찾지 못했어요."); return; }
            String name = (target.memo == null || target.memo.isEmpty()) ? target.cat : target.memo;
            new AlertDialog.Builder(this)
                    .setTitle("승인취소 알림이에요")
                    .setMessage(target.date + " " + name + " -" + won(target.amt) + " 기록을 지울까요?")
                    .setPositiveButton("지우기", (q, w) -> { db.delete(target.id); refresh(); toast("지웠어요."); })
                    .setNegativeButton("취소", null).show();
            return;
        }
        Db.Tx t = new Db.Tx();
        t.id = 0;
        t.type = r.type; t.amt = r.amt; t.memo = r.memo; t.cat = r.cat;
        t.date = LocalDate.now().toString();
        t.time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
        openEditor(t);
        toast("알림 내용을 읽었어요. 확인하고 저장해 주세요.");
    }

    private void openEditor(Db.Tx existing) {
        final boolean isNew = existing == null || existing.id == 0;
        final Db.Tx t = existing != null ? existing : new Db.Tx();
        if (t.type == null) t.type = "out";
        if (t.date == null) t.date = (cur.equals(YearMonth.now()) ? LocalDate.now() : cur.atDay(1)).toString();

        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setPadding(dp(20), dp(8), dp(20), 0);

        RadioGroup type = new RadioGroup(this);
        type.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton rOut = new RadioButton(this); rOut.setText("지출"); rOut.setId(View.generateViewId());
        RadioButton rIn = new RadioButton(this); rIn.setText("수입"); rIn.setId(View.generateViewId());
        type.addView(rOut); type.addView(rIn);
        f.addView(type);

        EditText amt = new EditText(this);
        amt.setHint("금액 (원)");
        amt.setInputType(InputType.TYPE_CLASS_NUMBER);
        amt.setTextSize(24);
        if (t.amt > 0) amt.setText(String.valueOf(t.amt));
        f.addView(amt);

        Spinner cat = new Spinner(this);
        f.addView(label("분류"));
        f.addView(cat);

        EditText memo = new EditText(this);
        memo.setHint("내용 (가맹점, 보낸 사람 등)");
        memo.setSingleLine(true);
        if (t.memo != null) memo.setText(t.memo);
        f.addView(memo);

        EditText date = new EditText(this);
        date.setHint("날짜 (예: 2027-01-05)");
        date.setInputType(InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_DATE);
        date.setText(t.date);
        f.addView(label("날짜"));
        f.addView(date);

        CheckBox side = new CheckBox(this);
        side.setText("부업 경비로 표시");
        side.setChecked(t.side);
        f.addView(side);

        Runnable setCats = () -> {
            boolean in = type.getCheckedRadioButtonId() == rIn.getId();
            String[] cats = in ? Db.IN_CATS : Db.OUT_CATS;
            ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, cats);
            cat.setAdapter(a);
            int idx = Arrays.asList(cats).indexOf(t.cat);
            cat.setSelection(Math.max(idx, 0));
            side.setVisibility(in ? View.GONE : View.VISIBLE);
        };
        type.check("in".equals(t.type) ? rIn.getId() : rOut.getId());
        setCats.run();
        type.setOnCheckedChangeListener((g, id) -> setCats.run());

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(isNew ? "새 기록" : "기록 고치기")
                .setView(f)
                .setPositiveButton("저장", null)
                .setNegativeButton("취소", null);
        if (!isNew) b.setNeutralButton("삭제", null);
        AlertDialog d = b.create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                long a;
                try { a = Long.parseLong(amt.getText().toString().replaceAll("[^0-9]", "")); } catch (Exception e) { a = 0; }
                if (a <= 0) { amt.setError("금액을 넣어 주세요"); return; }
                String ds = date.getText().toString().trim();
                try { LocalDate.parse(ds); } catch (Exception e) { date.setError("2027-01-05 처럼 적어 주세요"); return; }
                boolean in = type.getCheckedRadioButtonId() == rIn.getId();
                t.type = in ? "in" : "out";
                t.amt = a;
                t.cat = String.valueOf(cat.getSelectedItem());
                t.memo = memo.getText().toString().trim();
                t.date = ds;
                if (t.time == null) t.time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
                t.side = !in && side.isChecked();
                if (isNew) db.insert(t); else db.update(t);
                cur = YearMonth.from(LocalDate.parse(ds));
                d.dismiss();
                refresh();
                toast(isNew ? "저장했어요." : "고쳤어요.");
            });
            if (!isNew) d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v ->
                    new AlertDialog.Builder(this).setMessage("이 기록을 지울까요?")
                            .setPositiveButton("지우기", (q, w) -> { db.delete(t.id); d.dismiss(); refresh(); toast("지웠어요."); })
                            .setNegativeButton("취소", null).show());
        });
        d.show();
    }

    private void showMore(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 0, "백업 파일 내보내기 (CSV)");
        m.getMenu().add(0, 2, 1, "알림 접근 권한 설정");
        m.getMenu().add(0, 3, 2, "모든 기록 지우기");
        String ver = "";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        m.getMenu().add(0, 4, 3, "버전 " + ver).setEnabled(false);
        m.setOnMenuItemClickListener(it -> {
            if (it.getItemId() == 1) exportCsv();
            if (it.getItemId() == 2) openListenerSettings();
            if (it.getItemId() == 3) new AlertDialog.Builder(this)
                    .setTitle("정말 모두 지울까요?")
                    .setMessage("되돌릴 수 없어요. 먼저 백업 파일을 내보내 두세요.")
                    .setPositiveButton("모두 지우기", (q, w) -> { db.deleteAll(); refresh(); toast("모두 지웠어요."); })
                    .setNegativeButton("취소", null).show();
            return true;
        });
        m.show();
    }

    /** 웹 가계부와 같은 형식이라 웹 앱의 '백업 불러오기'로도 열 수 있어요. */
    private void exportCsv() {
        StringBuilder sb = new StringBuilder("﻿날짜,종류,분류,내용,금액,부업경비\n");
        for (Db.Tx t : db.all()) {
            sb.append(t.date).append(',').append("in".equals(t.type) ? "수입" : "지출").append(',')
              .append(csv(t.cat)).append(',').append(csv(t.memo)).append(',').append(t.amt).append(',')
              .append(t.side ? "Y" : "").append('\n');
        }
        pendingCsv = sb.toString();
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("text/csv");
        i.putExtra(Intent.EXTRA_TITLE, "돈정리 가계부 백업 " + LocalDate.now() + ".csv");
        startActivityForResult(i, REQ_EXPORT);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_EXPORT || res != RESULT_OK || data == null || pendingCsv == null) return;
        Uri uri = data.getData();
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
            os.write(pendingCsv.getBytes(StandardCharsets.UTF_8));
            toast("백업 파일을 저장했어요.");
        } catch (Exception e) {
            toast("저장하지 못했어요. 다른 폴더를 골라 주세요.");
        }
        pendingCsv = null;
    }

    private boolean listenerEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(getPackageName());
    }

    private void openListenerSettings() {
        try { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); }
        catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }

    // ---------- 목록 ----------

    private final class TxAdapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return items.get(i).id; }

        @Override
        public View getView(int i, View cv, ViewGroup parent) {
            Db.Tx t = items.get(i);
            LinearLayout r = row();
            r.setPadding(dp(14), dp(12), dp(14), dp(12));
            r.setBackground(round(Color.WHITE, 14));
            r.setMinimumHeight(dp(64));
            r.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout mid = new LinearLayout(MainActivity.this);
            mid.setOrientation(LinearLayout.VERTICAL);
            String title = (t.memo == null || t.memo.isEmpty()) ? t.cat : t.memo;
            mid.addView(text(title, 16, INK, false));
            String sub = t.date.substring(5).replace('-', '/') + (t.time != null ? " " + t.time : "") + " · " + t.cat
                    + (t.side || ("in".equals(t.type) && "부업".equals(t.cat)) ? " · 부업" : "")
                    + (t.auto ? " · 자동" : "");
            mid.addView(text(sub, 13, MUTED, false));
            r.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            boolean in = "in".equals(t.type);
            TextView a = text((in ? "+" : "-") + won(t.amt), 16, in ? GREEN : INK, true);
            r.addView(a);

            LinearLayout wrap = new LinearLayout(MainActivity.this);
            wrap.setPadding(0, dp(4), 0, dp(4));
            wrap.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return wrap;
        }
    }

    // ---------- 작은 도우미 ----------

    private static String won(long n) {
        return (n < 0 ? "-" : "") + NumberFormat.getInstance(Locale.KOREA).format(Math.abs(n)) + "원";
    }

    private static String csv(String s) {
        if (s == null) return "";
        return (s.contains(",") || s.contains("\"") || s.contains("\n")) ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView label(String s) {
        TextView t = text(s, 13, MUTED, false);
        t.setPadding(0, dp(10), 0, 0);
        return t;
    }

    private LinearLayout statBox(String name) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        b.setBackground(round(Color.parseColor("#2B7A5D"), 12));
        b.addView(text(name, 13, Color.parseColor("#D8EBE2"), false));
        b.addView(text("0원", 17, Color.WHITE, true));
        return b;
    }

    private TextView miniStat(LinearLayout parent, String name) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER_HORIZONTAL);
        b.addView(text(name, 12, MUTED, false));
        TextView v = text("0원", 15, INK, true);
        b.addView(v);
        parent.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return v;
    }

    private Button solidButton(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(round(GREEN, 12));
        return b;
    }

    private Button outlineButton(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(INK);
        GradientDrawable g = round(Color.WHITE, 12);
        g.setStroke(dp(1), Color.parseColor("#D5D2C8"));
        b.setBackground(g);
        return b;
    }

    private Button flatButton(String s, int color) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(26);
        b.setTextColor(color);
        b.setBackgroundColor(Color.TRANSPARENT);
        return b;
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private LinearLayout.LayoutParams marginBottom(int dpv) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(0, 0, 0, dp(dpv));
        return p;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
