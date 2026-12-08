import java.time.Instant;

/** 실제로 기다리지 않고 접속 유효기간 경계를 검증한다. */
class PresenceTest {
    public static void main(String[] args) {
        Main.Calendar c = new Main.Calendar(); c.id = "calendar";
        c.members.put("member", new Main.Member("member", "참여자", "", "", false,"APPROVED",false));
        Main.sessions.put("session", new Main.Session(c.id, "member", Instant.now().plusSeconds(100)));
        Main.presence.put("session:tab", new Main.Presence("session", Instant.now().minusSeconds(46)));
        if (!Main.onlineMembers(c).isEmpty()) throw new AssertionError("오래된 접속이 표시됨");
        Main.presence.put("session:tab", new Main.Presence("session", Instant.now().minusSeconds(20)));
        if (Main.onlineMembers(c).size() != 1) throw new AssertionError("접속 중인 참여자가 누락됨");
        Main.sessions.put("session", new Main.Session(c.id, "member", Instant.now().minusSeconds(1)));
        if (!Main.onlineMembers(c).isEmpty()) throw new AssertionError("만료된 세션이 표시됨");
        System.out.println("PASS: 접속 시간 초과·접속 유지·로그인 만료");
    }
}
