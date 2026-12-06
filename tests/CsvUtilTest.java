import com.donjeongri.app.CsvUtil;

/** 백업 파일 읽기·쓰기 테스트. GitHub 빌드 때마다 먼저 돌아가요. */
public class CsvUtilTest {
    static int fail = 0;
    static final String[] OUT = {"식비", "카페·간식", "교통", "주거·관리비", "통신", "쇼핑", "문화·여가", "경조사", "업무·부업", "기타"};
    static final String[] IN = {"월급", "부업", "용돈·기타"};

    static void eq(String name, Object got, Object want) {
        boolean ok = String.valueOf(got).equals(String.valueOf(want));
        if (!ok) fail++;
        System.out.println((ok ? "OK   " : "FAIL ") + name + " -> " + got + (ok ? "" : "   (expected: " + want + ")"));
    }

    public static void main(String[] a) {
        // 1) 앱이 쓴 파일을 다시 읽기 (쉼표·따옴표가 든 내용 포함)
        String csv = "﻿" + CsvUtil.HEADER + "\n"
                + CsvUtil.line("2026-12-06", "out", "카페·간식", "스타벅스, 역삼점", 12500, false, false) + "\n"
                + CsvUtil.line("2026-12-06", "out", "업무·부업", "어도비 \"구독\"", 24000, true, true) + "\n"
                + CsvUtil.line("2026-12-07", "in", "부업", "홍길동", 300000, false, false) + "\n"
                + CsvUtil.budgetLine("식비", 300000) + "\n";
        CsvUtil.Backup b = CsvUtil.readBackup(csv, OUT, IN);
        eq("rows", b.rows.size(), 3);
        eq("memo with comma", b.rows.get(0).memo, "스타벅스, 역삼점");
        eq("memo with quote", b.rows.get(1).memo, "어도비 \"구독\"");
        eq("side flag", b.rows.get(1).side, true);
        eq("fixed flag", b.rows.get(1).fixed, true);
        eq("income type", b.rows.get(2).type, "in");
        eq("income cat", b.rows.get(2).cat, "부업");
        eq("budget", b.budgets.get("식비"), 300000);

        // 2) 웹 가계부 백업 (6칸, 예산 줄, CRLF)
        String web = "﻿날짜,종류,분류,내용,금액,부업경비\r\n2027-01-03,지출,식비,(예시) 주말 장보기,45000,\r\n2027-01-05,지출,없는분류,택시,8000,Y\r\n예산,,교통,,100000,\r\n";
        CsvUtil.Backup w = CsvUtil.readBackup(web, OUT, IN);
        eq("web rows", w.rows.size(), 2);
        eq("unknown cat -> 기타", w.rows.get(1).cat, "기타");
        eq("web side", w.rows.get(1).side, true);
        eq("web fixed default", w.rows.get(1).fixed, false);
        eq("web budget", w.budgets.get("교통"), 100000);

        // 3) 잘못된 줄은 건너뛰기
        String bad = "아무거나,1,2\n2027-13,지출,식비,,1000,\n2027-01-01,지출,식비,,0,\n2027-01-01,지출,식비,,1,000,\n";
        CsvUtil.Backup x = CsvUtil.readBackup(bad, OUT, IN);
        eq("bad rows skipped (amount 1)", x.rows.size(), 1);
        eq("toNum", CsvUtil.toNum("1,234원"), 1234);

        System.out.println(fail == 0 ? "ALL PASS" : fail + " FAILED");
        if (fail > 0) System.exit(1);
    }
}
