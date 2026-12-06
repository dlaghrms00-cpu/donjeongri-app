import com.donjeongri.app.Parser;

/** 알림 인식 규칙 테스트. GitHub 빌드 때마다 먼저 돌아가요. */
public class ParserTest {
    static int fail = 0;

    static void check(String text, String type, long amt, String memo, String cat) {
        Parser.Result r = Parser.parse(text);
        String got = r == null ? "null" : r.type + "|" + r.amt + "|" + r.memo + "|" + r.cat;
        String want = type == null ? "null" : type + "|" + amt + "|" + memo + "|" + cat;
        report(got.equals(want), text, got, want);
    }

    static void source(String pkg, String title, boolean want) {
        boolean got = Parser.isFinancialSource(pkg, title);
        report(got == want, pkg + " / " + title, String.valueOf(got), String.valueOf(want));
    }

    static void report(boolean ok, String input, String got, String want) {
        if (!ok) fail++;
        System.out.println((ok ? "OK   " : "FAIL ") + input.replace('\n', ' ') + "  ->  " + got + (ok ? "" : "   (expected: " + want + ")"));
    }

    public static void main(String[] a) {
        // 기존 예시
        check("[Web발신]\n신한카드(1234)승인 홍*동 12,500원(일시불)12/06 11:40 스타벅스 누적1,234,000원", "out", 12500, "스타벅스", "카페·간식");
        check("KB국민카드1234승인 홍*동 45,000원 일시불 12/06 13:02 이마트 누적 300,000원", "out", 45000, "이마트", "식비");
        check("[카카오뱅크] 입금 1,500,000원 홍길동 잔액 2,300,000원", "in", 1500000, "홍길동", "용돈·기타");
        check("토스뱅크 출금 30,000원 김철수 잔액 1,000,000원", "out", 30000, "김철수", "기타");
        check("김민수님이 50,000원을 보냈어요", "in", 50000, "김민수", "용돈·기타");
        check("우리은행 급여 입금 3,200,000원 잔액 3,500,000원", "in", 3200000, "", "월급");
        check("(광고) 지금 가입하면 10,000원 할인쿠폰", null, 0, null, null);
        check("12월 카드 결제 예정 금액 532,000원", null, 0, null, null);
        check("삼성카드 승인 8,900원 12/06 21:15 GS25 역삼점", "out", 8900, "GS25 역삼점", "식비");
        check("오늘 날씨가 맑아요", null, 0, null, null);

        // 2번: 잔여한도가 함께 오는 승인 알림은 기록, 한도 안내는 건너뛰기
        check("롯데카드 승인 23,000원 12/06 19:20 교촌치킨 잔여한도 1,977,000원", "out", 23000, "교촌치킨", "기타");
        check("고객님의 카드 한도 상향 안내 5,000,000원 사용 가능", null, 0, null, null);
        // 할인: 할인 금액이 아니라 실제 결제 금액을 읽기
        check("하나카드 승인 3,000원 할인 적용 17,000원 12/06 12:10 김밥천국", "out", 17000, "김밥천국", "기타");

        // 3번: 승인취소
        check("현대카드 승인취소 12,000원 12/06 10:00 스타벅스", "cancel", 12000, "스타벅스", "기타");
        check("[신한카드] 결제취소 45,000원 이마트", "cancel", 45000, "이마트", "기타");
        check("병원 예약이 취소되었습니다", null, 0, null, null);
        check("결제 실패 12,000원", null, 0, null, null);

        // 1번: 알림 출처
        source("com.samsung.android.messaging", "1588-8100", true);
        source("com.kakao.talk", "신한카드", true);
        source("com.kakao.talk", "KB국민카드", true);
        source("com.kakao.talk", "김철수", false);
        source("com.kakao.talk", "대학 동기방", false);
        source("viva.republica.toss", "토스", true);
        source("com.kbstar.kbbank", "KB스타뱅킹", true);
        source("com.shcard.smartpay", "신한SOL페이", true);
        source("org.telegram.messenger", "신한카드", false);
        source("com.instagram.android", "Instagram", false);
        source("com.netflix.mediaclient", "Netflix", false);
        source("com.example.unknown", "우리은행", true);

        System.out.println(fail == 0 ? "ALL PASS" : fail + " FAILED");
        if (fail > 0) System.exit(1);
    }
}
