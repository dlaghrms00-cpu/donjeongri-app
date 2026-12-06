package com.donjeongri.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 백업 파일(CSV) 읽고 쓰기. 웹 가계부와 같은 형식이에요.
 * 칸: 날짜, 종류, 분류, 내용, 금액, 부업경비, 고정지출 (마지막 칸은 앱에서만 써요)
 * 예산 줄: 예산,,분류,,금액,
 * 안드로이드 의존성이 없어 따로 테스트할 수 있어요.
 */
public final class CsvUtil {

    public static final String HEADER = "날짜,종류,분류,내용,금액,부업경비,고정지출";

    public static final class Row {
        public String date, type, cat, memo;
        public long amt;
        public boolean side, fixed;
    }

    public static final class Backup {
        public final List<Row> rows = new ArrayList<>();
        public final Map<String, Long> budgets = new LinkedHashMap<>();
    }

    private CsvUtil() {}

    public static String cell(String s) {
        if (s == null) return "";
        return (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r"))
                ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    /** 한 줄 쓰기 */
    public static String line(String date, String type, String cat, String memo, long amt, boolean side, boolean fixed) {
        return date + "," + ("in".equals(type) ? "수입" : "지출") + "," + cell(cat) + "," + cell(memo) + "," + amt + ","
                + (side ? "Y" : "") + "," + (fixed ? "Y" : "");
    }

    public static String budgetLine(String cat, long amt) {
        return "예산,," + cell(cat) + ",," + amt + ",";
    }

    /** 따옴표·줄바꿈을 지키며 CSV를 칸으로 나눠요. */
    public static List<String[]> parse(String text) {
        List<String[]> rows = new ArrayList<>();
        if (text == null) return rows;
        if (text.startsWith("﻿")) text = text.substring(1);
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (q) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') { cell.append('"'); i++; }
                    else q = false;
                } else cell.append(c);
            } else if (c == '"') q = true;
            else if (c == ',') { row.add(cell.toString()); cell.setLength(0); }
            else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                row.add(cell.toString()); cell.setLength(0);
                rows.add(row.toArray(new String[0])); row = new ArrayList<>();
            } else cell.append(c);
        }
        if (cell.length() > 0 || !row.isEmpty()) { row.add(cell.toString()); rows.add(row.toArray(new String[0])); }
        return rows;
    }

    /** 백업 파일 내용을 기록과 예산으로 바꿔요. 형식이 맞지 않는 줄은 건너뛰어요. */
    public static Backup readBackup(String text, String[] outCats, String[] inCats) {
        Backup b = new Backup();
        List<String> outs = Arrays.asList(outCats), ins = Arrays.asList(inCats);
        for (String[] r : parse(text)) {
            if (r.length < 5) continue;
            String first = r[0].trim();
            if (first.equals("예산")) {
                long v = toNum(r[4]);
                String cat = r[2].trim();
                if (v > 0 && outs.contains(cat)) b.budgets.put(cat, v);
                continue;
            }
            if (!first.matches("\\d{4}-\\d{2}-\\d{2}")) continue;
            long amt = toNum(r[4]);
            if (amt <= 0) continue;
            Row row = new Row();
            row.date = first;
            row.type = r[1].trim().equals("수입") ? "in" : "out";
            String cat = r[2].trim();
            List<String> cats = "in".equals(row.type) ? ins : outs;
            row.cat = cats.contains(cat) ? cat : ("in".equals(row.type) ? "용돈·기타" : "기타");
            String memo = r[3].trim();
            row.memo = memo.length() > 40 ? memo.substring(0, 40) : memo;
            row.amt = amt;
            row.side = "out".equals(row.type) && r.length > 5 && r[5].trim().equals("Y");
            row.fixed = "out".equals(row.type) && r.length > 6 && r[6].trim().equals("Y");
            b.rows.add(row);
        }
        return b;
    }

    public static long toNum(String s) {
        if (s == null) return 0;
        String d = s.replaceAll("[^0-9]", "");
        if (d.isEmpty() || d.length() > 11) return 0;
        try { return Long.parseLong(d); } catch (NumberFormatException e) { return 0; }
    }
}
