import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.zip.*;

/** Pure local fixtures. Never reads or changes production accounts, permissions, or calendars. */
public class FeaturesTest {
    interface Action {void run()throws Exception;}
    static void check(boolean value){if(!value)throw new AssertionError();}
    static void denied(Action action)throws Exception{try{action.run();throw new AssertionError("expected denial");}catch(IllegalArgumentException expected){}}
    static Main.Member member(String id,String name,boolean admin,String secret)throws Exception{String salt=Main.id();return new Main.Member(id,name,salt,secret.isEmpty()?"":Main.hash(secret,salt),admin,"APPROVED",false);}
    static Main.Event event(Main.Calendar c,String id,String owner,String title,String first,String end,String category,String unit){return new Main.Event(id,owner,title,first+"T00:00",end+"T00:00","","메모",category,category.equals("SHOOTING")?c.ranges.get(0).id():"",true,unit);}
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("yunseul-feature-test-");Main.Calendar c=new Main.Calendar();c.id="offline-calendar";c.name="검증 일정";c.autoPdfNextSourceMonth="2026-10";c.autoPdfStartedSourceMonth="2026-10";
        Main.Member admin=member("admin","검증 관리자",true,"test-admin-only"),one=member("one","담당자 1",false,"246810"),two=member("two","담당자 2",false,"135790"),legacy=member("legacy","기존 참여자",false,"");for(Main.Member m:List.of(admin,one,two,legacy))c.members.put(m.id(),m);
        Main.Event original=event(c,"event-1",one.id(),"11월 사격","2026-11-02","2026-11-07","SHOOTING","1대대");
        Features.mutate(c,one,"CREATE",null,original,false,"");check(c.history.size()==1&&c.events.containsKey(original.id()));
        Main.Event changed=event(c,original.id(),one.id(),"변경 사격","2026-11-03","2026-11-07","SHOOTING","1대대");
        Features.checkVersion(original,Features.version(original));denied(()->Features.checkVersion(changed,Features.version(original)));
        Features.mutate(c,one,"UPDATE",original,changed,false,"");check(c.events.get(original.id()).title().equals("변경 사격"));
        denied(()->Features.mutate(c,two,"DELETE",changed,null,false,""));Features.mutate(c,admin,"DELETE",changed,null,false,"");check(c.events.isEmpty());
        var history=Features.history(c,one,"event-1","");check(((List<?>)history.get("items")).size()==3);check(((Map<?,?>)((List<?>)history.get("items")).get(0)).get("canRestore").equals(true));
        Features.mutate(c,admin,"RESTORE",null,changed,false,"");check(c.events.get(original.id()).equals(changed));
        Features.roster(c,admin,List.of("1대대","2대대"));var units=Features.units(c,admin,YearMonth.of(2026,11));check(units.get("complete").equals(1L));check(units.get("missing").equals(1L));denied(()->Features.roster(c,one,List.of("3대대")));denied(()->Features.roster(c,admin,List.of("1대대","1 대대")));check(Features.units(c,admin,YearMonth.of(2026,12)).get("missing").equals(2L));
        Features.Report report=Features.confirm(c,admin,YearMonth.of(2026,11),false,root);check(Files.size(root.resolve("reports/final").resolve(c.id).resolve(report.file()))>1000);check(Features.lockedMonths(c,changed).equals(List.of("2026-11")));
        denied(()->Features.mutate(c,one,"UPDATE",changed,original,false,""));
        check(Features.mutate(c,one,"UPDATE",changed,original,true,"일정 조율").get("pendingChange").equals(true));check(c.events.get(original.id()).equals(changed));
        String request=c.changeRequests.values().stream().filter(r->r.status().equals("PENDING")).findFirst().orElseThrow().id();denied(()->Features.decide(c,two,request,true,""));Features.decide(c,admin,request,true,"");check(c.events.get(original.id()).equals(original));check(c.monthReports.get("2026-11").status().equals("CHANGED"));check(!Features.lockedMonths(c,original).isEmpty());
        denied(()->Features.decide(c,admin,request,true,""));
        Features.mutate(c,one,"DELETE",original,null,true,"취소 요청");String rejection=c.changeRequests.values().stream().filter(r->r.status().equals("PENDING")).findFirst().orElseThrow().id();Features.decide(c,admin,rejection,false,"일정 유지");check(c.events.containsKey(original.id()));
        // Stale requests cannot overwrite a newer change.
        Features.mutate(c,one,"UPDATE",original,changed,true,"재조율");String stale=c.changeRequests.values().stream().filter(r->r.status().equals("PENDING")).findFirst().orElseThrow().id();c.events.put(original.id(),changed);denied(()->Features.decide(c,admin,stale,true,""));Features.decide(c,admin,stale,false,"");
        Features.reopen(c,admin,"2026-11","추가 조율");check(Features.lockedMonths(c,changed).isEmpty());
        Instant now=Instant.parse("2026-10-19T00:00:00Z");Features.verifyPin(c,one,"246810",now);denied(()->Features.verifyPin(c,legacy,"123456",now));
        for(int i=0;i<5;i++)denied(()->Features.verifyPin(c,two,"000000",now));denied(()->Features.verifyPin(c,two,"135790",now.plusSeconds(899)));Features.verifyPin(c,two,"135790",now.plusSeconds(900));
        denied(()->Features.issueEnrollment(c,one,legacy.id(),now));var enrollment=Features.issueEnrollment(c,admin,legacy.id(),now);String code=(String)enrollment.get("code");check(code.matches("[0-9]{6}"));check(!c.pinEnrollments.get(legacy.id()).hash().contains(code));denied(()->Features.enroll(c,legacy,"ABCDEF","987654",now));Features.enroll(c,legacy,code,"987654",now);Main.Member enrolled=c.members.get(legacy.id());check(!enrolled.hash().equals("987654"));check(enrolled.salt().length()==32);Features.verifyPin(c,enrolled,"987654",now);denied(()->Features.enroll(c,enrolled,code,"123456",now));var expired=Features.issueEnrollment(c,admin,legacy.id(),now);denied(()->Features.enroll(c,enrolled,(String)expired.get("code"),"123456",now.plusSeconds(1800)));
        // Backup includes schedule + PDF and keeps current security state on restore.
        String backup=Backups.create(c,root,"manual",now);check(Backups.read(c,root,backup).calendar().events.size()==1);
        c.changeRequests.put("pending-on-restore",new Features.Request("pending-on-restore",one.id(),now.toString(),"UPDATE",changed,original,"검증","PENDING","",""));
        c.events.clear();c.notice="백업 후 변경";c.members.put(legacy.id(),member(legacy.id(),legacy.name(),false,"112233"));String currentPin=c.members.get(legacy.id()).hash();c.inviteCode="keep-current-invite";
        Main.Calendar restored=Backups.restore(c,admin,root,backup);check(restored.events.size()==1);check(restored.members.get(legacy.id()).hash().equals(currentPin));check(restored.inviteCode.equals("keep-current-invite"));check(restored.changeRequests.get("pending-on-restore").status().equals("CANCELLED"));check(restored.history.stream().anyMatch(h->h.action().equals("BACKUP_RESTORED")));check(Backups.list(c,root).size()==2);
        denied(()->Backups.restore(c,one,root,backup));denied(()->Backups.selected(c,root,"../../store.bin"));Main.Calendar other=new Main.Calendar();other.id="other-calendar";Path otherDir=Backups.directory(other,root);Files.createDirectories(otherDir);Files.copy(Backups.selected(c,root,backup),otherDir.resolve(backup));denied(()->Backups.read(other,root,backup));
        Backups.daily(c,root,now);long size=Backups.list(c,root).size();Backups.daily(c,root,now.plusSeconds(3600));check(Backups.list(c,root).size()==size);Backups.daily(c,root,now.plusSeconds(86400));check(Backups.list(c,root).size()==size+1);
        String corrupt="20261019-000000-manual-"+Main.id()+".zip";
        try(var input=new ZipInputStream(Files.newInputStream(Backups.selected(c,root,backup)));var output=new ZipOutputStream(Files.newOutputStream(Backups.selected(c,root,corrupt)))){
            ZipEntry entry;while((entry=input.getNextEntry())!=null){byte[] bytes=input.readAllBytes();if(entry.getName().equals("calendar.bin"))bytes[bytes.length-1]^=1;output.putNextEntry(new ZipEntry(entry.getName()));output.write(bytes);output.closeEntry();}
        }
        denied(()->Backups.read(c,root,corrupt));
        // A restored snapshot cannot erase later history or revoke account permissions.
        check(restored.members.size()==c.members.size());check(restored.history.size()>=c.history.size());
        System.out.println("PASS: schedule audit, soft deletion/restore, optimistic versions, report confirmation, locked change approval/rejection, stale request, unit roster/status, salted PIN, lockout/enrollment/expiry, isolated ZIP backup, daily idempotency, safe restore/security preservation");
    }
}
