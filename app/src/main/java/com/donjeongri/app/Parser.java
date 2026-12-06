package com.donjeongri.app;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 카드·은행 알림 문구에서 금액, 종류, 가맹점, 분류를 읽어 냅니다. 안드로이드 의존성이 없어 따로 테스트할 수 있어요. */
public final class Parser {

    public static final class Result {
        public String type;   // "out" 지출, "in" 수입
        public long amt;
        public String memo;
        public String cat;
    }

    private static final Pattern AMT = Pattern.compile("([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)\\s*원");
    private static final Pattern TIME = Pattern.compile("\\b\\d{1,2}:\\d{2}\\b");
    private static final Pattern SKIP = Pattern.compile("\\(광고\\)|쿠폰|할인|적립|이벤트|혜택|예정|한도|취소|거절|실패|미납|연체");
    private static final Pattern IN_WORDS = Pattern.compile("입금|받으셨|받았|급여|님이\\s*[0-9,]+\\s*원을?\\s*보냈");
    private static final Pattern OUT_WORDS = Pattern.compile("출금|승인|결제|사용|이체|송금|자동납부|보냈");
    private static final Pattern STOP = Pattern.compile("누적|잔액|남은|일시불|할부|\\(|\\[");

    private Parser() {}

    public static Result parse(String text) {
        if (text == null) return null;
        String t = text.replace('\n', ' ').replaceAll("\\s+", " ").trim();
        if (t.isEmpty() || SKIP.matcher(t).find()) return null;

        String type;
        if (IN_WORDS.matcher(t).find()) type = "in";
        else if (OUT_WORDS.matcher(t).find()) type = "out";
        else return null;

        Matcher m = AMT.matcher(t);
        long amt = 0;
        int amtEnd = -1;
        while (m.find()) {
            String before = t.substring(Math.max(0, m.start() - 6), m.start());
            if (before.contains("잔액") || before.contains("누적") || before.contains("한도") || before.contains("남은")) continue;
            try { amt = Long.parseLong(m.group(1).replace(",", "")); } catch (NumberFormatException e) { continue; }
            amtEnd = m.end();
            break;
        }
        if (amt <= 0 || amt > 9_999_999_999L) return null;

        Result r = new Result();
        r.type = type;
        r.amt = amt;
        r.memo = findMemo(t, amtEnd);
        r.cat = guessCat(type, t);
        return r;
    }

    private static String findMemo(String t, int amtEnd) {
        // 토스 송금: "김민수님이 50,000원을 보냈어요" / "김민수님에게 보냈어요"
        Matcher who = Pattern.compile("([가-힣A-Za-z*]{2,10})님(?:이|에게|께)").matcher(t);
        if (who.find()) return who.group(1);
        // 카드 승인: 시간 뒤에 가맹점이 오는 경우가 많아요
        Matcher tm = TIME.matcher(t);
        String tail = null;
        if (tm.find()) tail = t.substring(tm.end());
        else if (amtEnd > 0) tail = t.substring(amtEnd);
        if (tail == null) return "";
        tail = tail.replaceFirst("^[\\s)을를]+", "");
        Matcher stop = STOP.matcher(tail);
        if (stop.find()) tail = tail.substring(0, stop.start());
        tail = AMT.matcher(tail).replaceAll("").trim();
        if (tail.length() > 20) tail = tail.substring(0, 20).trim();
        return tail;
    }

    private static String guessCat(String type, String t) {
        if ("in".equals(type)) {
            if (t.contains("급여") || t.contains("월급")) return "월급";
            return "용돈·기타";
        }
        String s = t.toUpperCase();
        if (has(s, "스타벅스", "커피", "카페", "이디야", "메가", "투썸", "빽다방", "베이커리", "파리바게뜨", "배스킨")) return "카페·간식";
        if (has(s, "택시", "버스", "지하철", "교통", "코레일", "SRT", "주유", "에너지", "주차", "티머니")) return "교통";
        if (has(s, "마트", "편의점", "GS25", "CU", "세븐일레븐", "이마트", "홈플러스", "식당", "배달", "쿠팡이츠", "요기요")) return "식비";
        if (has(s, "SKT", "KT ", "LG U+", "LGU", "통신", "알뜰폰")) return "통신";
        if (has(s, "관리비", "월세", "전기", "가스", "수도")) return "주거·관리비";
        if (has(s, "쿠팡", "네이버페이", "11번가", "G마켓", "무신사", "올리브영")) return "쇼핑";
        if (has(s, "CGV", "메가박스", "롯데시네마", "넷플릭스", "유튜브", "멜론")) return "문화·여가";
        return "기타";
    }

    private static boolean has(String s, String... words) {
        for (String w : words) if (s.contains(w)) return true;
        return false;
    }
}
