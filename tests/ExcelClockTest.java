import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.zip.*;
import javax.xml.parsers.*;
import org.w3c.dom.*;

/** In-memory fixtures only: does not alter real users, permissions or schedules. */
public class ExcelClockTest {
    static void check(boolean condition){if(!condition)throw new AssertionError();}
    static Document sheet(byte[] file)throws Exception{try(var zip=new ZipInputStream(new ByteArrayInputStream(file))){for(ZipEntry entry;(entry=zip.getNextEntry())!=null;)if(entry.getName().equals("xl/worksheets/sheet1.xml")){var f=DocumentBuilderFactory.newInstance();f.setNamespaceAware(true);return f.newDocumentBuilder().parse(new ByteArrayInputStream(zip.readAllBytes()));}}throw new AssertionError();}
    static Element at(Document doc,String address){NodeList cells=doc.getElementsByTagNameNS(ExcelReport.NS,"c");for(int i=0;i<cells.getLength();i++){Element c=(Element)cells.item(i);if(c.getAttribute("r").equals(address))return c;}throw new AssertionError(address);}
    public static void main(String[] args)throws Exception{
        Main.store=new Main.Store();var c=new Main.Calendar();c.id="fixture-calendar";c.name="테스트 일정표";Main.store.calendars.put(c.id,c);
        var admin=new Main.Member("admin","검증 관리자","","",true,"APPROVED",false);var peer=new Main.Member("peer","검증 담당자","","fixture-hash",false,"APPROVED",false);c.members.put(admin.id(),admin);c.members.put(peer.id(),peer);
        c.contacts.put(admin.id(),Map.of(peer.id(),new Main.ContactNote("개인 별명","개인 메모 제외")));
        var range=c.ranges.get(0);
        c.events.put("shot",new Main.Event("shot",peer.id(),"=HYPERLINK(\"http://invalid\")","2026-10-31T00:00","2026-11-03T00:00","","첫 줄\n다음 줄","SHOOTING",range.id(),true,"검증 부대"));
        c.events.put("meeting",new Main.Event("meeting",admin.id(),"회의 & <조율>","2026-11-03T09:00","2026-11-03T10:30","회의실","메모","OTHER","",false,"검증 부대"));
        c.events.put("outside",new Main.Event("outside",admin.id(),"범위 밖","2026-12-01T00:00","2026-12-02T00:00","","","SHOOTING",range.id(),true,"부대"));
        byte[] generated=ExcelReport.generate(c,admin,YearMonth.of(2026,11),false);Document doc=sheet(generated);check(doc.getElementsByTagNameNS(ExcelReport.NS,"f").getLength()==0);check(at(doc,"B7").getAttribute("t").equals("inlineStr"));check(at(doc,"B7").getTextContent().startsWith("=HYPERLINK"));check(at(doc,"F7").getTextContent().equals(String.valueOf(ExcelReport.date(LocalDate.of(2026,10,31)))));check(at(doc,"G7").getTextContent().equals(String.valueOf(ExcelReport.date(LocalDate.of(2026,11,2)))));check(at(doc,"K7").getTextContent().equals("개인 별명"));check(!doc.getDocumentElement().getTextContent().contains("개인 메모 제외"));check(!doc.getDocumentElement().getTextContent().contains("회의 &"));
        Document all=sheet(ExcelReport.generate(c,admin,YearMonth.of(2026,11),true));check(at(all,"B8").getTextContent().equals("회의 & <조율>"));check(Double.parseDouble(at(all,"H8").getTextContent())==9/24.0);check(Double.parseDouble(at(all,"I8").getTextContent())==10.5/24.0);
        Document empty=sheet(ExcelReport.generate(c,admin,YearMonth.of(2027,1),true));check(empty.getDocumentElement().getTextContent().contains("등록된 일정이 없습니다."));
        try{ExcelReport.generate(c,peer,YearMonth.of(2026,11),true);throw new AssertionError();}catch(IllegalArgumentException expected){}
        Main.sessions.put("fixture-admin",new Main.Session(c.id,admin.id(),Instant.now().plusSeconds(60)));Main.sessions.put("fixture-peer",new Main.Session(c.id,peer.id(),Instant.now().plusSeconds(60)));
        var response=FeatureApiTest.call("/api/report/excel","session=fixture-admin",Map.of("month","2026-11","includeOther",true));check(response.status==200);check(response.response.getFirst("Content-Type").contains("spreadsheetml.sheet"));check(response.response.getFirst("Content-Disposition").contains(".xlsx"));check(sheet(response.output.toByteArray()).getDocumentElement().getTextContent().contains("회의 & <조율>"));
        check(FeatureApiTest.call("/api/report/excel","session=fixture-peer",Map.of("month","2026-11")).status==400);check(FeatureApiTest.call("/api/report/excel",null,Map.of("month","2026-11")).status==401);check(FeatureApiTest.call("/api/report/excel","session=fixture-admin",Map.of("month","1899-12")).status==400);
        var time=FeatureApiTest.call("/api/time",null,null);check(time.status==200);var parsed=Json.parse(time.text());check(parsed.get("zone").equals("Asia/Seoul"));check(Duration.between(Instant.parse((String)parsed.get("now")),Instant.now()).abs().toSeconds()<2);
        Files.write(Path.of("tmp/excel-report/fixture.xlsx"),ExcelReport.generate(c,admin,YearMonth.of(2026,11),true));
        System.out.println("PASS: month boundaries, inclusive dates, typed dates/times, literal text safety, aliases/privacy, empty export, admin-only API and public server clock");
    }
}
