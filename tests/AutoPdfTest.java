import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/** 실제 계정/서버 권한을 변경하지 않는 자동 보고서 검증. */
public class AutoPdfTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    static void denied(Checked action)throws Exception{try{action.run();throw new AssertionError("expected denial");}catch(IllegalArgumentException expected){}}
    interface Checked{void run()throws Exception;}
    public static void main(String[] args)throws Exception{
        check(Main.autoPdfDueDate(YearMonth.of(2026,10)).equals(LocalDate.of(2026,10,30)));
        check(Main.autoPdfDueDate(YearMonth.of(2026,11)).equals(LocalDate.of(2026,11,29)));
        check(Main.autoPdfDueDate(YearMonth.of(2026,2)).equals(LocalDate.of(2026,2,27)));
        check(Main.autoPdfDueDate(YearMonth.of(2028,2)).equals(LocalDate.of(2028,2,28)));
        check(Main.autoPdfDueDate(YearMonth.of(2026,12)).equals(LocalDate.of(2026,12,30)));
        Path root=Files.createTempDirectory("calendar-auto-pdf-test-");
        Main.Calendar c=new Main.Calendar();c.id="offline-test";c.name="자동 보고 검증";
        Main.Member admin=new Main.Member("admin","검증 관리자","","",true,"APPROVED",false);
        Main.Member peer=new Main.Member("peer","검증 담당자","","",false,"APPROVED",false);
        c.members.put(admin.id(),admin);c.members.put(peer.id(),peer);
        c.contacts.put(admin.id(),Map.of(peer.id(),new Main.ContactNote("개인 별명","PDF에 포함하면 안 되는 개인 메모")));
        c.events.put("one",new Main.Event("one",peer.id(),"11월 사격","2026-11-02T00:00","2026-11-07T00:00","","사격장 확인","SHOOTING",c.ranges.get(0).id(),true,"검증부대"));
        c.events.put("meeting",new Main.Event("meeting",peer.id(),"회의 제외 확인","2026-11-03T09:00","2026-11-03T10:00","회의실","","OTHER","",false,"검증부대"));
        check(Main.runAutoPdfReports(c,LocalDateTime.of(2026,10,19,12,0),root));
        check(c.autoPdfNextSourceMonth.equals("2026-10"));
        check(!Main.runAutoPdfReports(c,LocalDateTime.of(2026,10,29,23,59),root));
        check(Main.savedPdfFiles(c,root).isEmpty());
        check(Main.runAutoPdfReports(c,LocalDateTime.of(2026,10,30,0,0),root));
        Path november=Main.latestSavedPdf(c,admin,root);check(november.getFileName().toString().equals("2026-11.pdf"));
        byte[] snapshot=Files.readAllBytes(november);check(snapshot.length>1000);
        check(!Main.reportReminderData(c,admin,LocalDate.of(2026,10,29),root).get("pending").equals(true));
        var reminder=Main.reportReminderData(c,admin,LocalDate.of(2026,10,30),root);
        check(reminder.get("pending").equals(true)&&reminder.get("ready").equals(true)&&reminder.get("month").equals("2026-11"));
        check(Main.reportReminderData(c,admin,LocalDate.of(2026,11,1),root).get("pending").equals(true));
        check(Main.selectedSavedPdf(c,admin,root,"2026-11").equals(november));
        Main.Calendar reminderCalendar=c;
        denied(()->Main.selectedSavedPdf(reminderCalendar,peer,root,"2026-11"));
        denied(()->Main.selectedSavedPdf(reminderCalendar,admin,root,"../2026-11"));
        denied(()->Main.recordReportDownload(reminderCalendar,peer,"2026-11"));
        Main.recordReportDownload(c,admin,"2026-11");
        check(Main.reportReminderData(c,admin,LocalDate.of(2026,11,1),root).get("pending").equals(false));
        c.events.clear();check(!Main.runAutoPdfReports(c,LocalDateTime.of(2026,10,30,0,1),root));
        check(Arrays.equals(snapshot,Files.readAllBytes(november)));
        check(!Main.runAutoPdfReports(c,LocalDateTime.of(2026,11,1,0,0),root));
        var serialized=new ByteArrayOutputStream();try(var out=new ObjectOutputStream(serialized)){out.writeObject(c);}
        try(var in=new ObjectInputStream(new ByteArrayInputStream(serialized.toByteArray()))){c=(Main.Calendar)in.readObject();}
        check(c.autoPdfNextSourceMonth.equals("2026-11"));
        check(c.autoPdfDownloads.get(admin.id()).equals("2026-11"));
        // 11월 29일 중단 후 12월 1일 재시작: 누락된 12월 보고서 생성.
        check(Main.runAutoPdfReports(c,LocalDateTime.of(2026,12,1,9,0),root));
        check(Main.savedPdfFiles(c,root).size()==2);
        check(Main.latestSavedPdf(c,admin,root).getFileName().toString().equals("2026-12.pdf"));
        check(c.autoPdfNextSourceMonth.equals("2026-12"));
        check(Main.autoPdfStatus(c,root).get("nextDate").equals("2026-12-30"));
        Main.Calendar stable=c;denied(()->Main.latestSavedPdf(stable,peer,root));
        Main.Calendar isolated=new Main.Calendar();isolated.id="another-calendar";check(Main.savedPdfFiles(isolated,root).isEmpty());
        c.autoPdfNextSourceMonth="2026-12";
        check(Main.runAutoPdfReports(c,LocalDateTime.of(2026,12,30,0,0),root));
        check(Main.latestSavedPdf(c,admin,root).getFileName().toString().equals("2027-01.pdf"));
        check(Main.reportReminderDate(YearMonth.of(2026,2)).equals(LocalDate.of(2026,2,28)));
        check(Main.reportReminderDate(YearMonth.of(2028,2)).equals(LocalDate.of(2028,2,29)));
        check(Main.reportReminderData(c,admin,LocalDate.of(2026,11,29),root).get("pending").equals(false));
        check(Main.reportReminderData(c,admin,LocalDate.of(2026,11,30),root).get("pending").equals(true));
        check(Main.reportReminderData(c,admin,LocalDate.of(2026,11,30),root).get("month").equals("2026-12"));
        // 파일 저장 실패 시 커서를 넘기지 않고 다음 실행에서 재시도.
        Main.Calendar failed=new Main.Calendar();failed.id="failure";failed.name="실패 검증";failed.members.put(admin.id(),admin);failed.autoPdfNextSourceMonth="2026-10";
        Path blocked=Files.createTempFile("calendar-blocked-", ".tmp");
        try{Main.runAutoPdfReports(failed,LocalDateTime.of(2026,10,30,0,0),blocked);throw new AssertionError();}catch(IOException expected){}
        check(failed.autoPdfNextSourceMonth.equals("2026-10"));
        check(Main.runAutoPdfReports(failed,LocalDateTime.of(2026,10,30,0,1),root));
        Files.createDirectories(Path.of("tmp/pdfs"));Files.write(Path.of("tmp/pdfs/auto-report-test.pdf"),snapshot);
        System.out.println("PASS: penultimate day, leap/year boundary, no early generation, immutable snapshot, restart catch-up, empty month, retry, calendar isolation, admin download, monthly reminders, persistent download acknowledgment, February fallback");
    }
}
