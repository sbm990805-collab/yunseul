import java.nio.file.*;import java.time.*;import java.util.*;
/** No live accounts or sockets: calendar event validation in memory. */
public class MeetingUnitTest{
 static void check(boolean value){if(!value)throw new AssertionError();}
 static FeatureApiTest.Exchange event(Map<String,Object> body)throws Exception{return FeatureApiTest.call("/api/event","session=meeting-user",body);}
 public static void main(String[] args)throws Exception{
  check(!Main.DATA.equals(Path.of("data")));Files.createDirectories(Main.DATA.resolve("reports"));Main.store=new Main.Store();var c=new Main.Calendar();c.id="meeting-fixture";c.name="검증";Main.ensureInviteCode(c,Instant.now());Features.initialize(c);Main.store.calendars.put(c.id,c);var me=new Main.Member("owner","가상 작성자","","fixture",false,"APPROVED",false);c.members.put(me.id(),me);Main.sessions.put("meeting-user",new Main.Session(c.id,me.id(),Instant.now().plusSeconds(600)));
  Map<String,Object> body=new HashMap<>(Map.of("category","OTHER","title","부대명 없는 회의","startDate","2026-11-03","endDate","2026-11-03","useTimes",true,"startTime","09:00","endTime","10:00","location","회의실"));
  check(event(body).status==200);var created=c.events.values().iterator().next();check(created.unitName().isEmpty()&&created.location().equals("회의실")&&!created.allDay());
  body.put("id",created.id());body.put("version",Features.version(created));body.put("unitName","기존 부대명");check(event(body).status==200);check(c.events.get(created.id()).unitName().isEmpty());
  body.remove("id");body.remove("version");body.remove("unitName");body.put("category","SHOOTING");body.put("rangeId",c.ranges.get(0).id());body.put("useTimes",false);check(event(body).status==400);
  body.put("unitName","검증 부대");check(event(body).status==200);var shooting=c.events.values().stream().filter(e->Main.eventCategory(e).equals("SHOOTING")).findFirst().orElseThrow();check(shooting.unitName().equals("검증 부대"));
  body.put("id",shooting.id());body.put("version",Features.version(shooting));body.put("category","OTHER");check(event(body).status==200);check(c.events.get(shooting.id()).unitName().isEmpty());
  System.out.println("PASS: OTHER create/update and SHOOTING-to-OTHER clear unit, meeting time/location preserved, new SHOOTING still requires unit");
 }
}
