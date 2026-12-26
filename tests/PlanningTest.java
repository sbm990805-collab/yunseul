import java.nio.file.*;
import java.time.*;
import java.util.*;

/** Isolated, in-memory authorization and storage checks; no sockets or live accounts. */
public class PlanningTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    static void denied(Runnable f){try{f.run();throw new AssertionError("Expected rejection");}catch(IllegalArgumentException expected){}}
    static FeatureApiTest.Exchange call(String path,String token,Map<String,Object> body)throws Exception{return FeatureApiTest.call(path,token==null?null:"session="+token,body);}
    static Main.Member member(String id,boolean admin){return new Main.Member(id,id,"salt","fixture",admin,"APPROVED",false);}
    public static void main(String[] args)throws Exception{
        check(!Main.DATA.equals(Path.of("data")));Files.createDirectories(Main.DATA.resolve("reports"));Main.store=new Main.Store();Main.Calendar c=new Main.Calendar();c.id="planning-real-fixture";c.name="isolated";c.autoPdfNextSourceMonth=YearMonth.now(Main.ZONE).toString();c.autoPdfStartedSourceMonth=c.autoPdfNextSourceMonth;Main.ensureInviteCode(c,Instant.now());Features.initialize(c);Main.store.calendars.put(c.id,c);
        var admin=member("admin",true);var admin2=member("admin2",true);var user=member("member",false);for(var m:List.of(admin,admin2,user)){c.members.put(m.id(),m);Main.sessions.put(m.id(),new Main.Session(c.id,m.id(),Instant.now().plusSeconds(600)));}
        LocalDate today=LocalDate.now(Main.ZONE);String first=today.plusDays(2).toString(),second=today.plusDays(3).toString();Map<String,Object> poll=Map.of("title","날짜 조율","closesOn",today.plusDays(1).toString(),"options",List.of(first,second));
        check(call("/api/polls/create",null,poll).status==401);check(call("/api/polls/create",user.id(),poll).status==200);String id=c.polls.keySet().iterator().next();
        check(call("/api/polls/vote",user.id(),Map.of("id",id,"dates",List.of(first,second))).status==200);check(c.polls.get(id).votes().get(user.id()).size()==2);
        check(call("/api/polls/vote",admin.id(),Map.of("id",id,"dates",List.of(second))).status==200);check(call("/api/polls/vote",user.id(),Map.of("id",id,"dates",List.of(first))).status==200);check(c.polls.get(id).votes().size()==2);
        check(call("/api/polls/vote",user.id(),Map.of("id",id,"dates",List.of(first,first))).status==400);check(call("/api/polls/vote",user.id(),Map.of("id",id,"dates",List.of(today.toString()))).status==400);
        check(call("/api/polls/vote",user.id(),Map.of("id",id,"dates",List.of())).status==200);check(!c.polls.get(id).votes().containsKey(user.id()));
        Main.Calendar other=new Main.Calendar();other.id="other-fixture";Features.initialize(other);denied(()->Planning.vote(other,user,Map.of("id",id,"dates",List.of(first))));
        denied(()->Planning.createPoll(c,user,Map.of("title","duplicate","closesOn",today.toString(),"options",List.of(first,first))));
        check(call("/api/polls/close",user.id(),Map.of("id",id)).status==200);check(call("/api/polls/vote",admin.id(),Map.of("id",id,"dates",List.of(first))).status==400);
        var foreign=member("foreign",false);denied(()->Planning.closePoll(c,foreign,id));var expired=new Planning.Poll("expired",user.id(),"expired",List.of(first,second),today.minusDays(1).toString(),false,Map.of());c.polls.put(expired.id(),expired);denied(()->Planning.vote(c,user,Map.of("id",expired.id(),"dates",List.of(first))));
        Map<String,Object> leave=Map.of("start",today.toString(),"end",today.plusDays(2).toString(),"owner",admin2.id());check(call("/api/admin-leave/add",user.id(),leave).status==400);check(call("/api/admin-leave/add",admin.id(),leave).status==200);String leaveId=c.leaves.keySet().iterator().next();check(c.leaves.get(leaveId).owner().equals(admin.id()));check(Planning.away(c,admin.id(),today)&&Planning.away(c,admin.id(),today.plusDays(2))&&!Planning.away(c,admin.id(),today.minusDays(1))&&!Planning.away(c,admin.id(),today.plusDays(3)));check(!Planning.away(c,admin2.id(),today));
        check(call("/api/admin-leave/remove",admin2.id(),Map.of("id",leaveId)).status==400);check(call("/api/admin-leave/add",admin.id(),leave).status==400);
        var visible=call("/api/planning",user.id(),null);check(visible.status==200&&!visible.text().contains("\"leaves\":"));check(call("/api/planning",admin.id(),null).text().contains("\"leaves\":"));
        check(call("/api/chat/send",user.id(),Map.of("peerId",admin.id(),"message","vacation blocked","clientId","message1")).status==400);check(c.chatMessages.isEmpty());check(call("/api/chat/send",user.id(),Map.of("peerId",admin2.id(),"message","available manager","clientId","message2")).status==200);
        int before=c.alerts.size();Operations.notify(c,admin.id(),user.id(),"CREATE","","suppressed");check(c.alerts.size()==before);Operations.notify(c,admin2.id(),user.id(),"CREATE","","delivered");check(c.alerts.size()==before+1);
        check(call("/api/admin-leave/remove",admin.id(),Map.of("id",leaveId)).status==200);check(call("/api/chat/send",user.id(),Map.of("peerId",admin.id(),"message","returned","clientId","message3")).status==200);
        var cloned=Backups.deserialize(Backups.serialize(c));check(cloned.polls.size()==2&&cloned.leaves.isEmpty());
        check(call("/api/demo/start",admin.id(),Map.of("role","admin")).status==400);
        Main.save();byte[] snapshot=Files.readAllBytes(Main.DATA.resolve("store.bin"));var entry=call("/api/demo/start",null,Map.of("role","member"));check(entry.status==200);String demoToken=entry.cookie().substring("session=".length());var session=Main.sessions.get(demoToken);Main.Calendar demo=Planning.resolve(session.calendar());check(demo!=null&&demo!=c&&!Main.store.calendars.containsKey(demo.id));
        check(call("/api/state",demoToken,null).text().contains("\"demo\":true"));check(call("/api/backups",demoToken,null).status==403);check(call("/api/member-approval",demoToken,Map.of("id",admin.id(),"action","approve")).status==403);
        check(call("/api/polls/create",demoToken,poll).status==200);check(demo.polls.size()==1&&c.polls.size()==2);check(call("/api/chat/send",demoToken,Map.of("peerId",admin.id(),"message","no real access","clientId","message4")).status==400);
        check(call("/api/report/excel",demoToken,Map.of("month",YearMonth.now(Main.ZONE).toString())).status==400);check(call("/api/report/pdf",demoToken,Map.of("month",YearMonth.now(Main.ZONE).toString())).status==400);
        check(call("/api/demo/role",demoToken,Map.of("role","admin")).status==200);check(Main.sessions.get(demoToken).member().equals("demo-admin"));check(!Main.store.calendars.get(c.id).members.containsKey("demo-admin"));
        var export=call("/api/report/excel",demoToken,Map.of("month",YearMonth.now(Main.ZONE).toString()));check(export.status==200);var demoPdf=call("/api/report/pdf",demoToken,Map.of("month",YearMonth.now(Main.ZONE).toString()));check(demoPdf.status==200&&demoPdf.text().startsWith("%PDF-"));check(call("/api/report/saved",demoToken,null).status==403);check(Arrays.equals(snapshot,Files.readAllBytes(Main.DATA.resolve("store.bin"))));
        // Even old handlers that call Main.save() must never persist demo activity.
        check(call("/api/chat/send",demoToken,Map.of("peerId","demo-member","message","sample","clientId","sample1")).status==200);check(Arrays.equals(snapshot,Files.readAllBytes(Main.DATA.resolve("store.bin"))));check(Planning.current.get()==null);
        Main.Calendar japanese=Planning.newDemo("member",true);
        check(japanese.name.contains("体験用") && japanese.ranges.getFirst().name().equals("A射撃場"));
        check(japanese.events.values().stream().allMatch(event->event.title().startsWith("訓練予定")));
        check(demo.name.startsWith("체험용"));
        Main.Calendar demo2=Planning.newDemo("admin");check(!demo.id.equals(demo2.id)&&demo2.polls.isEmpty());Planning.demos.put(demo.id,new Planning.Demo(demo,Instant.now().minusSeconds(1)));check(call("/api/state",demoToken,null).status==401);
        System.out.println("PASS: date poll validation/vote replacement/withdrawal/expiry/ownership/isolation, private administrator leave boundaries and contact/notification suppression, serialization, disposable demo roles/data isolation/no real saves/expiry");
    }
}
