import java.nio.file.*;
import java.time.*;
import java.util.*;

/** Only in-memory accounts and isolated CALENDAR_DATA; no network or real credentials. */
public class EnrollmentPinTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    interface Action{void run()throws Exception;}
    static void denied(Action action)throws Exception{try{action.run();throw new AssertionError("expected denial");}catch(IllegalArgumentException expected){}}
    public static void main(String[] args)throws Exception{
        Main.require(!Main.DATA.equals(Path.of("data")),"테스트 전용 데이터 경로가 필요합니다.");Files.createDirectories(Main.DATA.resolve("reports"));
        Main.store=new Main.Store();var c=new Main.Calendar();c.id="pin-fixture";c.name="일회용 PIN 검증";c.inviteCode="fixture-invite";c.inviteCodeExpiresAt=Instant.now().plusSeconds(3600).toString();Main.store.calendars.put(c.id,c);
        String salt=Main.id();var admin=new Main.Member("admin","검증 관리자",salt,Main.hash("fixture-admin-password",salt),true,"APPROVED",false);var peer=new Main.Member("peer","검증 담당자",Main.id(),"",false,"APPROVED",false);c.members.put(admin.id(),admin);c.members.put(peer.id(),peer);
        Instant now=Instant.now();Main.sessions.put("admin-token",new Main.Session(c.id,admin.id(),now.plusSeconds(600)));
        var first=FeatureApiTest.call("/api/pin/enrollment","session=admin-token",Map.of("id",peer.id()));check(first.status==200);var data=Json.parse(first.text());String code=(String)data.get("code");check(code.matches("[0-9]{6}"));check(data.get("expiresAt") instanceof String);check(Duration.between(now,Instant.parse((String)data.get("expiresAt"))).toSeconds()==1800);check(!c.pinEnrollments.get(peer.id()).hash().equals(code));
        String newer=(String)Features.issueEnrollment(c,admin,peer.id(),now).get("code");check(newer.matches("[0-9]{6}")&&!newer.equals(code));denied(()->Features.enroll(c,peer,code,"123456",now));
        // 선행 0을 포함하는 PIN도 문자열로 정확하게 처리한다.
        String enrollmentSalt=Main.id();c.pinEnrollments.put(peer.id(),new Features.Enrollment(Main.hash("000012",enrollmentSalt),enrollmentSalt,now.plusSeconds(1800).toString()));
        var body=new LinkedHashMap<String,Object>(Map.of("code",c.inviteCode,"name",peer.name(),"enrollmentCode","000012","pin","001234"));
        body.put("enrollmentCode","ABCDEF");check(FeatureApiTest.call("/api/pin/enroll",null,body).status==400);
        body.put("enrollmentCode","00012");check(FeatureApiTest.call("/api/pin/enroll",null,body).status==400);
        body.put("enrollmentCode","0000012");check(FeatureApiTest.call("/api/pin/enroll",null,body).status==400);
        body.put("enrollmentCode","000012");check(FeatureApiTest.call("/api/pin/enroll",null,body).status==200);check(!c.pinEnrollments.containsKey(peer.id()));Features.verifyPin(c,c.members.get(peer.id()),"001234",now);check(FeatureApiTest.call("/api/pin/enroll",null,body).status==400);
        var issued=Features.issueEnrollment(c,admin,peer.id(),now);denied(()->Features.enroll(c,peer,(String)issued.get("code"),"123456",now.plusSeconds(1800)));
        c.pinAttempts.clear();String current=(String)Features.issueEnrollment(c,admin,peer.id(),now).get("code");String wrong=(current.charAt(0)=='0'?"1":"0")+current.substring(1);for(int i=0;i<5;i++)denied(()->Features.enroll(c,peer,wrong,"123456",now));denied(()->Features.enroll(c,peer,current,"123456",now.plusSeconds(1)));Features.enroll(c,peer,current,"123456",now.plusSeconds(900));
        System.out.println("PASS: numeric six-digit issuance/API validation, leading zeros, salted storage, replacement, one-time use, 30-minute expiry and 5-attempt lockout");
    }
}
