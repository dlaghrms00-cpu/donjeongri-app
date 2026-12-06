package com.donjeongri.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsetsController;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {

    private static final int REQ_EXPORT = 7, REQ_IMPORT = 8, REQ_NOTIF = 10;

    // 색 (밝은 테마 / 어두운 테마에 따라 onCreate에서 정해요)
    private boolean dark;
    private int brand, acc, bg, card, ink, muted, line, warn, bannerBg;

    private Db db;
    private YearMonth cur = YearMonth.now();
    private final List<Db.Tx> items = new ArrayList<>();
    private TextView monthLabel, leftTv, inTv, outTv, extraTv, sInTv, sOutTv, sNetTv, emptyTv, listTitle, undoText;
    private LinearLayout permBanner, batteryBanner, topBar, bottomBar, budgetBox, undoBar;
    private MonthChartView chart;
    private EditText search;
    private String filter = "all";
    private Button fAll, fOut, fIn;
    private TxAdapter adapter;
    private String pendingExport;
    private Db.Tx lastDeleted;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideUndo = () -> { if (undoBar != null) undoBar.setVisibility(View.GONE); };

    private final BroadcastReceiver changed = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { refresh(); }
    };

    @Override
    protected void onCreate(Bundle s) {
        super.onCreate(s);
        setupColors();
        db = Db.get(this);
        View root = buildUi();
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            // 화면을 끝까지 쓰고, 상태 표시줄·내비게이션 바만큼 위아래 여백을 줘요 (Android 15 대응).
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController ic = getWindow().getInsetsController();
            if (ic != null) {
                // 위는 초록 막대라 밝은 아이콘, 아래는 밝은 테마일 때 어두운 아이콘
                int lightNav = dark ? 0 : WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ic.setSystemBarsAppearance(lightNav, WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS | WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            }
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets i = insets.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.ime());
                topBar.setPadding(dp(8), dp(8) + i.top, dp(8), dp(8));
                bottomBar.setPadding(dp(12), dp(8), dp(12), dp(12) + i.bottom);
                return insets;
            });
        } else {
            getWindow().setStatusBarColor(brand);
        }
        if (Build.VERSION.SDK_INT >= 33 && Notifier.enabled(this)
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !Notifier.prefs(this).getBoolean("askedNotif", false)) {
            Notifier.prefs(this).edit().putBoolean("askedNotif", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    /** 알림을 눌러 들어오면 그 기록을 고치는 창을 열어요. */
    private void handleIntent(Intent i) {
        if (i == null) return;
        long id = i.getLongExtra(Notifier.EXTRA_TX, 0);
        if (id <= 0) return;
        i.removeExtra(Notifier.EXTRA_TX);
        Db.Tx t = db.byId(id);
        if (t == null) { toast("이 기록은 이미 지워졌어요."); return; }
        cur = YearMonth.from(LocalDate.parse(t.date));
        refresh();
        openEditor(t);
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(TxListenerService.ACTION_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(changed, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(changed, f);
        boolean listening = listenerEnabled();
        permBanner.setVisibility(listening ? View.GONE : View.VISIBLE);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean saving = pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName());
        boolean hidden = Notifier.prefs(this).getBoolean("hideBattery", false);
        batteryBanner.setVisibility(listening && saving && !hidden ? View.VISIBLE : View.GONE);
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try { unregisterReceiver(changed); } catch (Exception ignored) {}
    }

    private void setupColors() {
        dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        brand = Color.parseColor("#1F6B4F");
        acc = Color.parseColor(dark ? "#5CC49A" : "#1F6B4F");
        bg = Color.parseColor(dark ? "#111614" : "#F6F5F0");
        card = Color.parseColor(dark ? "#1A211E" : "#FFFFFF");
        ink = Color.parseColor(dark ? "#ECEFEA" : "#17212B");
        muted = Color.parseColor(dark ? "#A3ADA7" : "#5B6470");
        line = Color.parseColor(dark ? "#2A332F" : "#D5D2C8");
        warn = Color.parseColor(dark ? "#F08A64" : "#B4441F");
        bannerBg = Color.parseColor(dark ? "#3A2E1C" : "#FFF4E5");
    }

    // ---------- 화면 구성 ----------

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);

        // 상단: 월 이동
        LinearLayout top = row();
        topBar = top;
        top.setBackgroundColor(brand);
        top.setPadding(dp(8), dp(8), dp(8), dp(8));
        Button prev = flatButton("‹");
        Button next = flatButton("›");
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

        // 목록 + 머리말
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setPadding(dp(16), 0, dp(16), dp(16));
        list.setClipToPadding(false);
        list.addHeaderView(buildHeader(), null, false);
        adapter = new TxAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> {
            int i = pos - list.getHeaderViewsCount();
            if (i >= 0 && i < items.size()) openEditor(items.get(i).copy());
        });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // 되돌리기 막대 (지운 직후 5초)
        undoBar = row();
        undoBar.setPadding(dp(16), dp(4), dp(8), dp(4));
        undoBar.setBackgroundColor(Color.parseColor("#17212B"));
        undoText = text("", 14, Color.WHITE, false);
        undoBar.addView(undoText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button undo = flatButton("되돌리기");
        undo.setTextSize(15);
        undo.setTextColor(Color.parseColor("#7FE0B5"));
        undo.setOnClickListener(v -> undoDelete());
        undoBar.addView(undo, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        undoBar.setVisibility(View.GONE);
        root.addView(undoBar);

        // 하단 버튼
        LinearLayout bottom = row();
        bottomBar = bottom;
        bottom.setPadding(dp(12), dp(8), dp(12), dp(12));
        bottom.setBackgroundColor(card);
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
        permBanner = banner("자동 기록을 켜 주세요",
                "카드·은행 알림을 읽어 결제와 입출금을 자동으로 적으려면 '알림 접근' 권한이 필요해요. 알림 내용은 휴대폰 밖으로 나가지 않아요.",
                "권한 설정 열기", v -> openListenerSettings(), null);
        h.addView(permBanner, marginBottom(12));

        // 절전 안내
        batteryBanner = banner("자동 기록이 멈추지 않게 해 주세요",
                "휴대폰 절전 기능이 이 앱을 멈추면 알림을 놓칠 수 있어요. 배터리 최적화 목록에서 '돈정리 가계부'를 '최적화 안 함'으로 바꿔 주세요. 삼성은 설정 → 배터리 → 백그라운드 사용 제한에서 '절전 예외 앱'에 넣어 주세요.",
                "배터리 설정 열기", v -> openBatterySettings(),
                v -> { Notifier.prefs(this).edit().putBoolean("hideBattery", true).apply(); batteryBanner.setVisibility(View.GONE); });
        h.addView(batteryBanner, marginBottom(12));

        // 이번 달 요약
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(20), dp(18), dp(20), dp(18));
        hero.setBackground(round(brand, 20));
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
        extraTv = text("", 13, Color.parseColor("#D8EBE2"), false);
        extraTv.setPadding(0, dp(10), 0, 0);
        hero.addView(extraTv);
        h.addView(hero, marginBottom(12));

        // 최근 6개월 지출
        LinearLayout chartCard = cardBox();
        chartCard.addView(text("최근 6개월 지출", 15, ink, true));
        chart = new MonthChartView(this);
        chart.setColors(dark ? Color.parseColor("#2E4A3F") : Color.parseColor("#CFE6DA"), acc, ink, muted);
        chartCard.addView(chart, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        h.addView(chartCard, marginBottom(12));

        // 분류별 예산
        LinearLayout bCard = cardBox();
        LinearLayout bHead = row();
        bHead.addView(text("분류별 예산", 15, ink, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button setB = flatButton("예산 정하기");
        setB.setTextSize(14);
        setB.setTextColor(acc);
        setB.setOnClickListener(v -> openBudgets());
        bHead.addView(setB, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        bCard.addView(bHead);
        budgetBox = new LinearLayout(this);
        budgetBox.setOrientation(LinearLayout.VERTICAL);
        bCard.addView(budgetBox);
        h.addView(bCard, marginBottom(12));

        // 부업 정리
        LinearLayout side = cardBox();
        side.addView(text("부업 정리 (올해 1월~이번 달)", 15, ink, true));
        LinearLayout three = row();
        three.setPadding(0, dp(8), 0, 0);
        sInTv = miniStat(three, "부업 수입");
        sOutTv = miniStat(three, "부업 경비");
        sNetTv = miniStat(three, "순수익");
        side.addView(three);
        TextView hint = text("부업 수입은 분류를 '부업'으로, 경비는 '부업 경비'에 체크하면 모여요. 한 번 정하면 같은 가맹점·보낸 사람은 다음부터 자동으로 분류돼요. 세무 자문은 아니에요.", 12, muted, false);
        hint.setPadding(0, dp(8), 0, 0);
        side.addView(hint);
        Button tax = outlineButton("종합소득세 준비 화면");
        tax.setOnClickListener(v -> openTax());
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        tlp.setMargins(0, dp(10), 0, 0);
        side.addView(tax, tlp);
        h.addView(side, marginBottom(16));

        // 내역: 검색과 필터
        listTitle = text("내역", 16, ink, true);
        h.addView(listTitle);
        search = new EditText(this);
        search.setHint("가맹점·분류로 찾기 (모든 달)");
        search.setSingleLine(true);
        search.setTextColor(ink);
        search.setHintTextColor(muted);
        search.setTextSize(15);
        search.setPadding(dp(14), 0, dp(14), 0);
        GradientDrawable sb = round(card, 12);
        sb.setStroke(dp(1), line);
        search.setBackground(sb);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) { refreshList(); }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        slp.setMargins(0, dp(8), 0, dp(8));
        h.addView(search, slp);
        LinearLayout fr = row();
        fAll = chip("전체", "all");
        fOut = chip("지출만", "out");
        fIn = chip("수입만", "in");
        for (Button b : new Button[]{fAll, fOut, fIn}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
            p.setMargins(0, 0, dp(8), 0);
            fr.addView(b, p);
        }
        h.addView(fr);
        emptyTv = text("", 14, muted, false);
        emptyTv.setPadding(0, dp(12), 0, dp(12));
        h.addView(emptyTv);
        return h;
    }

    // ---------- 데이터 ----------

    private void refresh() {
        monthLabel.setText(cur.getYear() + "년 " + cur.getMonthValue() + "월");
        String ym = cur.toString();
        List<Db.Tx> month = db.month(ym);
        long in = 0, out = 0, fixed = 0;
        for (Db.Tx t : month) {
            if ("in".equals(t.type)) in += t.amt;
            else { out += t.amt; if (t.fixed) fixed += t.amt; }
        }
        leftTv.setText(won(in - out));
        inTv.setText(won(in));
        outTv.setText(won(out));

        // 6개월 막대 + 지난달 비교
        YearMonth from = cur.minusMonths(5);
        Map<String, Long> byM = db.outByMonth(from.toString(), ym);
        String[] labels = new String[6];
        long[] vals = new long[6];
        for (int i = 0; i < 6; i++) {
            YearMonth m = from.plusMonths(i);
            labels[i] = m.getMonthValue() + "월";
            Long v = byM.get(m.toString());
            vals[i] = v == null ? 0 : v;
        }
        chart.setData(labels, vals);
        long diff = vals[5] - vals[4];
        String cmp = vals[4] == 0 ? "" : " · 지난달보다 지출 " + (diff >= 0 ? "+" : "-") + won(Math.abs(diff));
        extraTv.setText("고정지출 " + won(fixed) + cmp);

        // 예산
        budgetBox.removeAllViews();
        Map<String, Long> budgets = db.budgets();
        Map<String, Long> spent = db.spentByCat(ym);
        boolean anyBudget = false;
        for (String c : Db.OUT_CATS) {
            Long b = budgets.get(c);
            if (b == null || b <= 0) continue;
            anyBudget = true;
            long s = spent.containsKey(c) ? spent.get(c) : 0;
            int pct = (int) Math.min(100, s * 100 / b);
            LinearLayout r = row();
            r.addView(text(c, 14, ink, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            r.addView(text(won(s) + " / " + won(b), 13, s > b ? warn : muted, s > b));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rp.setMargins(0, dp(8), 0, dp(4));
            budgetBox.addView(r, rp);
            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(100);
            pb.setProgress(pct);
            pb.setProgressTintList(ColorStateList.valueOf(s > b ? warn : (pct >= 80 ? Color.parseColor("#D9902B") : acc)));
            pb.setProgressBackgroundTintList(ColorStateList.valueOf(line));
            pb.setContentDescription(c + " 예산 " + pct + "퍼센트 사용");
            budgetBox.addView(pb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)));
        }
        if (!anyBudget) {
            TextView t = text("예산을 정하면 분류별로 얼마나 썼는지 막대로 보여 주고, 80%와 100%를 넘을 때 알려 줘요.", 13, muted, false);
            t.setPadding(0, dp(4), 0, 0);
            budgetBox.addView(t);
        }

        long[] sideT = db.sideTotals(ym);
        sInTv.setText(won(sideT[0]));
        sOutTv.setText(won(sideT[1]));
        sNetTv.setText(won(sideT[0] - sideT[1]));
        refreshList();
    }

    private void refreshList() {
        String q = search == null ? "" : search.getText().toString().trim();
        List<Db.Tx> src = q.isEmpty() ? db.month(cur.toString()) : db.search(q);
        items.clear();
        for (Db.Tx t : src) if ("all".equals(filter) || filter.equals(t.type)) items.add(t);
        listTitle.setText(q.isEmpty() ? "내역" : "검색 결과 " + items.size() + "개");
        if (items.isEmpty()) {
            emptyTv.setText(q.isEmpty()
                    ? "아직 이 달의 기록이 없어요. 카드를 쓰면 알림을 읽어 자동으로 적히고, 아래 버튼으로 직접 적을 수도 있어요."
                    : "찾는 기록이 없어요.");
            emptyTv.setVisibility(View.VISIBLE);
        } else emptyTv.setVisibility(View.GONE);
        for (Button b : new Button[]{fAll, fOut, fIn}) styleChip(b, filter.equals(b.getTag()));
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
                    .setPositiveButton("지우기", (q, w) -> deleteWithUndo(target))
                    .setNegativeButton("취소", null).show();
            return;
        }
        Db.Tx t = new Db.Tx();
        t.id = 0;
        t.type = r.type; t.amt = r.amt; t.memo = r.memo; t.cat = r.cat;
        Db.Rule rule = db.getRule(r.type, r.memo);
        if (rule != null) { t.cat = rule.cat; t.side = rule.side; t.fixed = rule.fixed; }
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

        ScrollView sv = new ScrollView(this);
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setPadding(dp(20), dp(8), dp(20), 0);
        sv.addView(f);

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

        // 날짜: 눌러서 달력에서 골라요
        final String[] date = {t.date};
        Button dateBtn = outlineButton(dateLabel(date[0]));
        dateBtn.setContentDescription("날짜 고르기");
        dateBtn.setOnClickListener(v -> {
            LocalDate d = LocalDate.parse(date[0]);
            new DatePickerDialog(this, (dp, y, m, dd) -> {
                date[0] = LocalDate.of(y, m + 1, dd).toString();
                dateBtn.setText(dateLabel(date[0]));
            }, d.getYear(), d.getMonthValue() - 1, d.getDayOfMonth()).show();
        });
        f.addView(label("날짜"));
        f.addView(dateBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        CheckBox side = new CheckBox(this);
        side.setText("부업 경비로 표시");
        side.setChecked(t.side);
        f.addView(side);
        CheckBox fixed = new CheckBox(this);
        fixed.setText("매달 나가는 돈 (고정지출)");
        fixed.setChecked(t.fixed);
        f.addView(fixed);
        TextView learn = text("저장하면 같은 내용(가맹점·보낸 사람)은 다음부터 이 분류로 자동 기록돼요.", 12, muted, false);
        learn.setPadding(0, dp(6), 0, dp(8));
        f.addView(learn);

        Runnable setCats = () -> {
            boolean in = type.getCheckedRadioButtonId() == rIn.getId();
            String[] cats = in ? Db.IN_CATS : Db.OUT_CATS;
            ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, cats);
            cat.setAdapter(a);
            int idx = Arrays.asList(cats).indexOf(t.cat);
            cat.setSelection(Math.max(idx, 0));
            side.setVisibility(in ? View.GONE : View.VISIBLE);
            fixed.setVisibility(in ? View.GONE : View.VISIBLE);
        };
        type.check("in".equals(t.type) ? rIn.getId() : rOut.getId());
        setCats.run();
        type.setOnCheckedChangeListener((g, id) -> setCats.run());

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(isNew ? "새 기록" : "기록 고치기")
                .setView(sv)
                .setPositiveButton("저장", null)
                .setNegativeButton("취소", null);
        if (!isNew) b.setNeutralButton("삭제", null);
        AlertDialog d = b.create();
        d.setOnShowListener(x -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                long a = CsvUtil.toNum(amt.getText().toString());
                if (a <= 0) { amt.setError("금액을 넣어 주세요"); return; }
                boolean in = type.getCheckedRadioButtonId() == rIn.getId();
                t.type = in ? "in" : "out";
                t.amt = a;
                t.cat = String.valueOf(cat.getSelectedItem());
                t.memo = memo.getText().toString().trim();
                t.date = date[0];
                if (t.time == null) t.time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
                t.side = !in && side.isChecked();
                t.fixed = !in && fixed.isChecked();
                if (isNew) db.insert(t); else db.update(t);
                db.putRule(t.type, t.memo, t.cat, t.side, t.fixed);
                Notifier.checkBudget(this, db, t);
                cur = YearMonth.from(LocalDate.parse(t.date));
                d.dismiss();
                refresh();
                toast(isNew ? "저장했어요." : "고쳤어요.");
            });
            if (!isNew) d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                d.dismiss();
                deleteWithUndo(t);
            });
        });
        d.show();
    }

    private static String dateLabel(String iso) {
        LocalDate d = LocalDate.parse(iso);
        String[] w = {"월", "화", "수", "목", "금", "토", "일"};
        return d.getYear() + "년 " + d.getMonthValue() + "월 " + d.getDayOfMonth() + "일 (" + w[d.getDayOfWeek().getValue() - 1] + ")";
    }

    // ---------- 지우기와 되돌리기 ----------

    private void deleteWithUndo(Db.Tx t) {
        lastDeleted = t.copy();
        db.delete(t.id);
        refresh();
        String name = (t.memo == null || t.memo.isEmpty()) ? t.cat : t.memo;
        undoText.setText(name + " 기록을 지웠어요");
        undoBar.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideUndo);
        handler.postDelayed(hideUndo, 6000);
    }

    private void undoDelete() {
        if (lastDeleted == null) return;
        db.insert(lastDeleted);
        lastDeleted = null;
        handler.removeCallbacks(hideUndo);
        undoBar.setVisibility(View.GONE);
        refresh();
        toast("되돌렸어요.");
    }

    // ---------- 더보기 ----------

    private void showMore(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        Menu menu = m.getMenu();
        menu.add(0, 1, 0, "백업 파일 내보내기 (CSV)");
        menu.add(0, 2, 1, "백업 불러오기");
        menu.add(0, 3, 2, "예산 정하기");
        menu.add(0, 4, 3, "종합소득세 준비");
        menu.add(0, 5, 4, "자동 분류 규칙 보기");
        MenuItem notif = menu.add(0, 6, 5, "자동 기록 알림 받기");
        notif.setCheckable(true);
        notif.setChecked(Notifier.enabled(this));
        menu.add(0, 7, 6, "알림 접근 권한 설정");
        menu.add(0, 8, 7, "배터리 절전 예외 설정");
        menu.add(0, 9, 8, "모든 기록 지우기");
        String ver = "";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        menu.add(0, 10, 9, "버전 " + ver).setEnabled(false);
        m.setOnMenuItemClickListener(it -> {
            switch (it.getItemId()) {
                case 1: exportCsv(); break;
                case 2: importCsv(); break;
                case 3: openBudgets(); break;
                case 4: openTax(); break;
                case 5: openRules(); break;
                case 6: toggleNotify(); break;
                case 7: openListenerSettings(); break;
                case 8: openBatterySettings(); break;
                case 9: confirmWipe(); break;
                default: break;
            }
            return true;
        });
        m.show();
    }

    private void toggleNotify() {
        boolean on = !Notifier.enabled(this);
        Notifier.setEnabled(this, on);
        if (on && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
        toast(on ? "자동 기록·예산 알림을 켰어요." : "자동 기록·예산 알림을 껐어요.");
    }

    private void confirmWipe() {
        new AlertDialog.Builder(this)
                .setTitle("정말 모두 지울까요?")
                .setMessage("기록, 예산, 자동 분류 규칙이 모두 사라지고 되돌릴 수 없어요. 먼저 백업 파일을 내보내 두세요.")
                .setPositiveButton("모두 지우기", (q, w) -> { db.deleteAll(); refresh(); toast("모두 지웠어요."); })
                .setNegativeButton("취소", null).show();
    }

    private void openBudgets() {
        ScrollView sv = new ScrollView(this);
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setPadding(dp(20), dp(8), dp(20), 0);
        sv.addView(f);
        TextView info = text("한 달 예산을 적어 주세요. 비워 두면 그 분류는 예산 없이 지출만 세요. 매달 같은 예산을 써요.", 13, muted, false);
        info.setPadding(0, 0, 0, dp(8));
        f.addView(info);
        Map<String, Long> cur0 = db.budgets();
        List<EditText> fields = new ArrayList<>();
        for (String c : Db.OUT_CATS) {
            LinearLayout r = row();
            r.addView(text(c, 15, ink, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            EditText e = new EditText(this);
            e.setInputType(InputType.TYPE_CLASS_NUMBER);
            e.setHint("0");
            e.setGravity(Gravity.END);
            Long v = cur0.get(c);
            if (v != null && v > 0) e.setText(String.valueOf(v));
            e.setContentDescription(c + " 예산");
            r.addView(e, new LinearLayout.LayoutParams(dp(140), ViewGroup.LayoutParams.WRAP_CONTENT));
            r.addView(text("원", 15, muted, false));
            f.addView(r);
            fields.add(e);
        }
        new AlertDialog.Builder(this)
                .setTitle("분류별 한 달 예산")
                .setView(sv)
                .setPositiveButton("저장", (q, w) -> {
                    for (int i = 0; i < Db.OUT_CATS.length; i++) {
                        db.setBudget(Db.OUT_CATS[i], CsvUtil.toNum(fields.get(i).getText().toString()));
                    }
                    refresh();
                    toast("예산을 저장했어요.");
                })
                .setNegativeButton("취소", null).show();
    }

    private void openRules() {
        List<Db.Rule> rules = db.rules();
        ScrollView sv = new ScrollView(this);
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setPadding(dp(20), dp(8), dp(20), 0);
        sv.addView(f);
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("자동 분류 규칙 " + rules.size() + "개")
                .setView(sv)
                .setPositiveButton("닫기", null).create();
        if (rules.isEmpty()) {
            f.addView(text("아직 규칙이 없어요. 기록을 저장하면 그 내용(가맹점·보낸 사람)과 분류가 규칙으로 남고, 다음부터 자동 기록에 쓰여요.", 14, muted, false));
        }
        for (Db.Rule r : rules) {
            LinearLayout row = row();
            row.setPadding(0, dp(6), 0, dp(6));
            String flags = ("in".equals(r.type) ? "수입 · " : "지출 · ") + r.cat + (r.side ? " · 부업 경비" : "") + (r.fixed ? " · 고정지출" : "");
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(text(r.memo, 15, ink, false));
            col.addView(text(flags, 13, muted, false));
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            Button del = flatButton("삭제");
            del.setTextSize(14);
            del.setTextColor(warn);
            del.setContentDescription(r.memo + " 규칙 삭제");
            del.setOnClickListener(v -> { db.deleteRule(r.key); f.removeView(row); toast("규칙을 지웠어요."); });
            row.addView(del, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
            f.addView(row);
        }
        d.show();
    }

    // ---------- 종합소득세 준비 ----------

    private void openTax() {
        List<Integer> years = db.years();
        int defYear = LocalDate.now().getMonthValue() <= 6 ? LocalDate.now().getYear() - 1 : LocalDate.now().getYear();
        if (!years.contains(defYear)) years.add(0, defYear);
        showTax(years, defYear);
    }

    private void showTax(List<Integer> years, int year) {
        ScrollView sv = new ScrollView(this);
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setPadding(dp(20), dp(8), dp(20), dp(8));
        sv.addView(f);

        long[][] m = db.sideByMonth(year);
        long in = 0, out = 0;
        for (long[] r : m) { in += r[0]; out += r[1]; }

        f.addView(text(year + "년 부업 정리", 18, ink, true));
        f.addView(kv("부업 수입", won(in), true));
        f.addView(kv("부업 경비", won(out), false));
        f.addView(kv("순수익 (수입 − 경비)", won(in - out), true));

        // 3.3% 원천징수 추정
        long gross = Math.round(in / 0.967);
        long withheld = gross - in;
        TextView w = text("받은 부업 수입이 모두 3.3%를 떼고 들어온 돈이라면, 세전 금액은 약 " + won(gross)
                + ", 이미 떼인 세금(원천징수)은 약 " + won(withheld) + "이에요. 실제 금액은 홈택스의 지급명세서로 확인해 주세요.", 13, muted, false);
        w.setPadding(0, dp(10), 0, dp(10));
        f.addView(w);

        f.addView(text("월별", 15, ink, true));
        LinearLayout head = row();
        head.addView(cell("월", true), weight(1));
        head.addView(cell("부업 수입", true), weight(2));
        head.addView(cell("부업 경비", true), weight(2));
        f.addView(head);
        for (int i = 0; i < 12; i++) {
            if (m[i][0] == 0 && m[i][1] == 0) continue;
            LinearLayout r = row();
            r.addView(cell((i + 1) + "월", false), weight(1));
            r.addView(cell(won(m[i][0]), false), weight(2));
            r.addView(cell(won(m[i][1]), false), weight(2));
            f.addView(r);
        }
        if (in == 0 && out == 0) f.addView(text("이 해에는 부업 기록이 없어요.", 13, muted, false));

        TextView prep = text("신고 전에 챙길 것\n• 홈택스에서 지급명세서(3.3% 원천징수 내역) 조회\n• 부업 경비의 카드 내역·영수증 모으기\n• 신고 기간은 보통 다음 해 5월이에요. 정확한 일정은 국세청 안내를 확인하세요.\n• 경비 인정 범위는 사람마다 달라요. 애매하면 세무사와 상담하세요.\n\n이 화면은 정리용이며 세무 자문이 아니에요.", 13, ink, false);
        prep.setPadding(0, dp(14), 0, 0);
        f.addView(prep);

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("종합소득세 준비")
                .setView(sv)
                .setPositiveButton("닫기", null)
                .setNeutralButton("부업 내역 내보내기", (q, x) -> exportSide(year));
        if (years.size() > 1) {
            b.setNegativeButton("다른 해 보기", (q, x) -> {
                String[] labels = new String[years.size()];
                for (int i = 0; i < years.size(); i++) labels[i] = years.get(i) + "년";
                new AlertDialog.Builder(this).setTitle("해 고르기")
                        .setItems(labels, (q2, which) -> showTax(years, years.get(which))).show();
            });
        }
        b.show();
    }

    private void exportSide(int year) {
        StringBuilder sb = new StringBuilder("﻿" + CsvUtil.HEADER + "\n");
        for (Db.Tx t : db.sideRecords(year)) sb.append(CsvUtil.line(t.date, t.type, t.cat, t.memo, t.amt, t.side, t.fixed)).append('\n');
        saveCsv(sb.toString(), "돈정리 부업 내역 " + year + ".csv");
    }

    // ---------- 백업 ----------

    /** 웹 가계부와 같은 형식이라 웹 앱의 '백업 불러오기'로도 열 수 있어요. */
    private void exportCsv() {
        StringBuilder sb = new StringBuilder("﻿" + CsvUtil.HEADER + "\n");
        for (Db.Tx t : db.all()) sb.append(CsvUtil.line(t.date, t.type, t.cat, t.memo, t.amt, t.side, t.fixed)).append('\n');
        for (Map.Entry<String, Long> e : db.budgets().entrySet()) sb.append(CsvUtil.budgetLine(e.getKey(), e.getValue())).append('\n');
        saveCsv(sb.toString(), "돈정리 가계부 백업 " + LocalDate.now() + ".csv");
    }

    private void saveCsv(String content, String name) {
        pendingExport = content;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("text/csv");
        i.putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(i, REQ_EXPORT);
    }

    private void importCsv() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_IMPORT);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == REQ_EXPORT && pendingExport != null) {
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                os.write(pendingExport.getBytes(StandardCharsets.UTF_8));
                toast("파일을 저장했어요.");
            } catch (Exception e) {
                toast("저장하지 못했어요. 다른 폴더를 골라 주세요.");
            }
            pendingExport = null;
        } else if (req == REQ_IMPORT) {
            String text;
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                text = bo.toString("UTF-8");
            } catch (Exception e) {
                toast("파일을 읽지 못했어요.");
                return;
            }
            CsvUtil.Backup b = CsvUtil.readBackup(text, Db.OUT_CATS, Db.IN_CATS);
            if (b.rows.isEmpty() && b.budgets.isEmpty()) {
                toast("불러올 기록을 찾지 못했어요. 이 앱이나 웹 가계부에서 받은 백업 파일인지 확인해 주세요.");
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle("백업 불러오기")
                    .setMessage("기록 " + b.rows.size() + "개" + (b.budgets.isEmpty() ? "" : "와 예산 " + b.budgets.size() + "개")
                            + "를 추가할까요? 이미 있는 기록(날짜·종류·금액·내용이 같은 것)은 건너뛰어요. 지금 기록은 지워지지 않아요.")
                    .setPositiveButton("불러오기", (q, w) -> {
                        int added = 0;
                        for (CsvUtil.Row r : b.rows) {
                            if (db.exists(r.date, r.type, r.amt, r.memo)) continue;
                            Db.Tx t = new Db.Tx();
                            t.date = r.date; t.time = ""; t.type = r.type; t.cat = r.cat; t.memo = r.memo;
                            t.amt = r.amt; t.side = r.side; t.fixed = r.fixed;
                            db.insert(t);
                            added++;
                        }
                        for (Map.Entry<String, Long> e : b.budgets.entrySet()) db.setBudget(e.getKey(), e.getValue());
                        refresh();
                        toast("기록 " + added + "개를 불러왔어요.");
                    })
                    .setNegativeButton("취소", null).show();
        }
    }

    private boolean listenerEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(getPackageName());
    }

    private void openListenerSettings() {
        try { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); }
        catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
    }

    private void openBatterySettings() {
        try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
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
            r.setBackground(round(card, 14));
            r.setMinimumHeight(dp(64));

            LinearLayout mid = new LinearLayout(MainActivity.this);
            mid.setOrientation(LinearLayout.VERTICAL);
            String title = (t.memo == null || t.memo.isEmpty()) ? t.cat : t.memo;
            mid.addView(text(title, 16, ink, false));
            String day = t.date.length() >= 10 ? t.date.substring(5).replace('-', '/') : t.date;
            String sub = (search.getText().length() > 0 ? t.date.substring(0, 4) + "/" : "") + day
                    + (t.time != null && !t.time.isEmpty() ? " " + t.time : "") + " · " + t.cat
                    + (t.side || ("in".equals(t.type) && "부업".equals(t.cat)) ? " · 부업" : "")
                    + (t.fixed ? " · 고정" : "")
                    + (t.auto ? " · 자동" : "");
            mid.addView(text(sub, 13, muted, false));
            r.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            boolean in = "in".equals(t.type);
            r.addView(text((in ? "+" : "-") + won(t.amt), 16, in ? acc : ink, true));

            LinearLayout wrap = new LinearLayout(MainActivity.this);
            wrap.setPadding(0, dp(4), 0, dp(4));
            wrap.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return wrap;
        }
    }

    // ---------- 작은 도우미 ----------

    private static String won(long n) { return Notifier.won(n); }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout cardBox() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setBackground(round(card, 16));
        return c;
    }

    private LinearLayout banner(String title, String body, String action, View.OnClickListener onAction, View.OnClickListener onHide) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(16), dp(14), dp(16), dp(14));
        b.setBackground(round(bannerBg, 16));
        b.addView(text(title, 16, ink, true));
        TextView d = text(body, 14, muted, false);
        d.setPadding(0, dp(6), 0, dp(10));
        b.addView(d);
        LinearLayout r = row();
        Button go = solidButton(action);
        go.setOnClickListener(onAction);
        r.addView(go, new LinearLayout.LayoutParams(0, dp(48), 1));
        if (onHide != null) {
            Button hide = flatButton("다시 보지 않기");
            hide.setTextSize(14);
            hide.setTextColor(muted);
            hide.setOnClickListener(onHide);
            r.addView(hide, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        }
        b.addView(r);
        b.setVisibility(View.GONE);
        return b;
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
        TextView t = text(s, 13, muted, false);
        t.setPadding(0, dp(10), 0, 0);
        return t;
    }

    private LinearLayout kv(String k, String v, boolean bold) {
        LinearLayout r = row();
        r.setPadding(0, dp(6), 0, 0);
        r.addView(text(k, 15, muted, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        r.addView(text(v, 16, ink, bold));
        return r;
    }

    private TextView cell(String s, boolean head) {
        TextView t = text(s, 13, head ? muted : ink, head);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    private static LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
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
        b.addView(text(name, 12, muted, false));
        TextView v = text("0원", 15, ink, true);
        b.addView(v);
        parent.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return v;
    }

    private Button chip(String s, String key) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTag(key);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(16), 0, dp(16), 0);
        b.setOnClickListener(v -> { filter = key; refreshList(); });
        return b;
    }

    private void styleChip(Button b, boolean on) {
        GradientDrawable g = round(on ? brand : card, 22);
        if (!on) g.setStroke(dp(1), line);
        b.setBackground(g);
        b.setTextColor(on ? Color.WHITE : ink);
    }

    private Button solidButton(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(round(brand, 12));
        return b;
    }

    private Button outlineButton(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(ink);
        GradientDrawable g = round(card, 12);
        g.setStroke(dp(1), line);
        b.setBackground(g);
        return b;
    }

    private Button flatButton(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(26);
        b.setTextColor(Color.WHITE);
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
