import java.time.*;
import java.util.*;
import java.io.*;
/** Pure in-memory search tests: no server, accounts, credentials or permission changes. */
public class UnitSearchTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    static Map<String,Object> find(Main.Calendar c,Main.Member viewer,String query,String first,String last){return Main.unitSearch(c,viewer,Map.of("query",query,"startDate",first,"endDate",last));}
    static void denied(Runnable action){try{action.run();throw new AssertionError("Expected rejection");}catch(IllegalArgumentException expected){}}
    public static void main(String[] args)throws Exception{
        Main.Calendar c=new Main.Calendar();c.id="synthetic";c.name="In-memory test";
        Main.Member viewer=new Main.Member("viewer","관리자","","",true,"APPROVED",false);
        Main.Member a=new Main.Member("a","담당자A","","",false,"APPROVED",false);
        Main.Member b=new Main.Member("b","담당자B","","",false,"APPROVED",false);
        Main.Member legacy=new Main.Member("legacy","00부대 담당관","","",false,"APPROVED",false);
        Main.Member empty=new Main.Member("empty","미등록부대 담당관","","",false,"APPROVED",false);
        for(var member:List.of(viewer,a,b,legacy,empty))c.members.put(member.id(),member);
        c.contacts.put(viewer.id(),new HashMap<>(Map.of(b.id(),new Main.ContactNote("박격포(2대대 담당관)",""))));
        String range=c.ranges.get(0).id();
        c.events.put("one",new Main.Event("one",a.id(),"사격1","2026-10-20T00:00","2026-10-22T00:00","","","SHOOTING",range,true,"1대대"));
        c.events.put("two",new Main.Event("two",b.id(),"사격2","2026-11-01T09:00","2026-11-01T10:00","","","SHOOTING",range,false,"2대대"));
        c.events.put("meeting",new Main.Event("meeting",empty.id(),"회의","2026-10-20T09:00","2026-10-20T10:00","","","OTHER","",false,"미등록부대"));
        c.events.put("old",new Main.Event("old",legacy.id(),"이전 사격","2026-10-21T09:00","2026-10-21T10:00","","","SHOOTING",range,false,null));
        check(find(c,viewer,"1 대 대","","").get("count").equals(1));
        check(find(c,viewer,"1대대","2026-10-21","2026-10-21").get("count").equals(1));
        check(find(c,viewer,"1대대","2026-10-22","2026-10-22").get("count").equals(0));
        var alias=Main.unitSearch(c,viewer,Map.of("query","박격포","mode","PERSON"));check(alias.get("count").equals(1));
        check(((Map<?,?>)((List<?>)alias.get("events")).get(0)).get("ownerName").equals("박격포(2대대 담당관)"));
        check(Main.unitSearch(c,viewer,Map.of("query","담당자B","mode","PERSON")).get("count").equals(1));
        check(find(c,viewer,"박격포","","").get("count").equals(0));
        check(find(c,viewer,"00부대","","").get("count").equals(1));
        var none=find(c,viewer,"미등록부대","","");check(none.get("count").equals(0));
        check(((Map<?,?>)((List<?>)none.get("members")).get(0)).get("count").equals(0L));
        check(find(c,viewer,"없는부대","","").get("count").equals(0));
        denied(()->find(c,a,"1대대","",""));
        check(find(c,viewer,"  ","","").get("count").equals(3));
        denied(()->find(c,viewer,"1대대","2026-11-01","2026-10-01"));
        c.history.add(new Features.Change("created",a.id(),"2026-10-18T01:02:03Z","CREATE",null,c.events.get("one"),""));
        c.history.add(new Features.Change("updated",a.id(),"2026-10-19T02:03:04Z","UPDATE",c.events.get("one"),c.events.get("one"),""));
        var registration=(Map<?,?>)((List<?>)find(c,viewer,"1대대","","").get("events")).get(0);
        check(registration.get("registeredAt").equals("2026-10-18T01:02:03Z"));check(registration.get("lastChangedAt").equals("2026-10-19T02:03:04Z"));
        c.history.add(new Features.Change("baseline",legacy.id(),"2026-10-19T03:00:00Z","BASELINE",null,c.events.get("old"),""));
        check(((Map<?,?>)((List<?>)find(c,viewer,"00부대","","").get("events")).get(0)).get("registeredAt").equals(""));
        var out=new ByteArrayOutputStream();try(var stream=new ObjectOutputStream(out)){stream.writeObject(c);}
        Main.Calendar restored;try(var stream=new ObjectInputStream(new ByteArrayInputStream(out.toByteArray()))){restored=(Main.Calendar)stream.readObject();}
        check(restored.events.get("one").unitName().equals("1대대"));
        check(((Map<?,?>)((List<?>)find(restored,viewer,"1대대","","").get("events")).get(0)).get("registeredAt").equals("2026-10-18T01:02:03Z"));
        check(find(restored,viewer,"1대대","","").get("count").equals(1));
        check(Main.csv(c,viewer).contains("부대")&&Main.csv(c,viewer).contains("1대대"));
        check(Main.canDeleteEvent(viewer,c.events.get("one")));
        check(Main.canDeleteEvent(a,c.events.get("one")));
        check(!Main.canDeleteEvent(b,c.events.get("one")));
        check(!Main.canDeleteEvent(viewer,null));
        c.events.put("cross",new Main.Event("cross",legacy.id(),"월 경계 사격","2026-10-31T00:00","2026-11-03T00:00","","","SHOOTING",range,true,"경계부대"));
        c.events.put("nov-meeting",new Main.Event("nov-meeting",a.id(),"11월 회의","2026-11-12T09:00","2026-11-12T10:00","회의실 B","","OTHER","",false,"회의부대"));
        var pdfData=Main.pdfReportData(c,viewer,java.time.YearMonth.of(2026,11),false,Map.of());
        check(((List<?>)pdfData.get("events")).size()==2);
        check(((List<?>)Main.pdfReportData(c,viewer,java.time.YearMonth.of(2026,11),true,Map.of()).get("events")).size()==3);
        denied(()->Main.pdfReportData(c,a,java.time.YearMonth.of(2026,11),false,Map.of()));
        byte[] pdf=Main.generatePdf(pdfData);
        check(pdf.length>1000&&new String(pdf,0,5,java.nio.charset.StandardCharsets.US_ASCII).equals("%PDF-"));
        java.nio.file.Files.write(java.nio.file.Path.of("tmp/pdfs/java-report-smoke.pdf"),pdf);
        System.out.println("PASS: unit/owner/alias search, date boundaries, unregistered status, admin restriction, unit persistence, CSV");
    }
}
