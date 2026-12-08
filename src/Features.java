import com.sun.net.httpserver.HttpExchange;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;

/** 일정 기록, 월별 확정, 참여 부대와 PIN. 모든 변경은 Main의 캘린더 잠금 안에서 실행한다. */
final class Features {
    private static final SecureRandom PIN_RANDOM=new SecureRandom();
    record Change(String id,String actor,String at,String action,Main.Event before,Main.Event after,String reason) implements Serializable {}
    record Request(String id,String requester,String at,String action,Main.Event before,Main.Event after,String reason,String status,String reviewer,String reviewedAt) implements Serializable {}
    record Report(String month,boolean includeOther,String actor,String at,String file,String status) implements Serializable {}
    record Enrollment(String hash,String salt,String expires) implements Serializable {}
    record Attempt(int failures,String lockedUntil) implements Serializable {}
    static boolean initialize(Main.Calendar c){
        boolean changed=Operations.initialize(c)|Planning.initialize(c);
        if(c.creationReceipts==null){c.creationReceipts=new LinkedHashMap<>();changed=true;}
        if(c.history==null){c.history=new ArrayList<>();for(Main.Event event:c.events.values())c.history.add(new Change(Main.id(),event.owner(),Instant.now().toString(),"BASELINE",null,event,"기능 추가 시점의 기존 일정"));changed=true;}
        if(c.changeRequests==null){c.changeRequests=new LinkedHashMap<>();changed=true;}
        if(c.monthReports==null){c.monthReports=new LinkedHashMap<>();changed=true;}
        if(c.unitRoster==null){c.unitRoster=new ArrayList<>();changed=true;}
        if(c.pinEnrollments==null){c.pinEnrollments=new HashMap<>();changed=true;}
        if(c.pinAttempts==null){c.pinAttempts=new HashMap<>();changed=true;}
        return changed;
    }
    static String digest(byte[] bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(Exception e){throw new IllegalStateException(e);}}
    static String version(Main.Event event){return event==null?"":digest(event.toString().getBytes(StandardCharsets.UTF_8));}
    static void checkVersion(Main.Event old,String supplied){Main.require(version(old).equals(supplied),"다른 사용자가 일정을 변경했습니다. 새로고침한 뒤 다시 확인해 주세요.");}
    static void audit(Main.Calendar c,Main.Member actor,String action,Main.Event before,Main.Event after,String reason){
        c.history.add(0,new Change(Main.id(),actor.id(),Instant.now().toString(),action,before,after,reason));
        Operations.onAudit(c,actor,action,before,after,reason);
    }
    static boolean overlaps(Main.Event event,YearMonth month){return event!=null&&LocalDateTime.parse(event.start()).isBefore(month.plusMonths(1).atDay(1).atStartOfDay())&&LocalDateTime.parse(event.end()).isAfter(month.atDay(1).atStartOfDay());}
    static List<String> lockedMonths(Main.Calendar c,Main.Event event){
        if(event==null)return List.of();
        return c.monthReports.values().stream().filter(r->Set.of("CONFIRMED","CHANGED").contains(r.status())&&(r.includeOther()||Main.eventCategory(event).equals("SHOOTING"))&&overlaps(event,YearMonth.parse(r.month()))).map(Report::month).sorted().toList();
    }
    static boolean locked(Main.Calendar c,Main.Event before,Main.Event after){return !lockedMonths(c,before).isEmpty()||!lockedMonths(c,after).isEmpty();}
    static void validateCandidate(Main.Calendar c,Main.Event event){
        Main.require(event!=null&&Operations.PHASES.contains(Operations.phase(event)),"일정 상태를 확인해 주세요.");
        Main.require(event!=null&&Main.approved(c.members.get(event.owner())),"일정 작성자의 참여 상태를 확인해 주세요.");
        Main.require(LocalDateTime.parse(event.end()).isAfter(LocalDateTime.parse(event.start())),"일정의 종료 날짜를 확인해 주세요.");
        if(Main.eventCategory(event).equals("SHOOTING"))Main.require(Main.rangeFor(c,event)!=null,"해당 사격장이 없어 복구·승인할 수 없습니다. 먼저 사격장을 확인해 주세요.");
    }
    static Map<String,Object> mutate(Main.Calendar c,Main.Member actor,String action,Main.Event before,Main.Event after,boolean request,String reason){
        Main.require(!Main.closed(c),"입력이 마감되었습니다.");
        Main.require(before!=null?Main.canDeleteEvent(actor,before):(after!=null&&(after.owner().equals(actor.id())||actor.admin()&&action.equals("RESTORE"))),"이 일정을 변경할 권한이 없습니다.");
        if(after!=null)validateCandidate(c,after);
        if(locked(c,before,after)){
            Main.require(request,"확정된 일정입니다. 관리자에게 변경 승인을 요청해 주세요.");
            Main.require(!reason.isBlank(),"변경 요청 사유를 입력해 주세요.");Main.require(reason.length()<=1000,"요청 사유는 1000자 이내로 입력해 주세요.");
            String eventId=before!=null?before.id():after.id();
            Main.require(c.changeRequests.values().stream().noneMatch(r->r.status().equals("PENDING")&&(r.before()!=null?r.before().id():r.after().id()).equals(eventId)),"이 일정은 이미 변경 승인 대기 중입니다.");
            String id=Main.id();c.changeRequests.put(id,new Request(id,actor.id(),Instant.now().toString(),action,before,after,reason,"PENDING","",""));
            audit(c,actor,"REQUEST_"+action,before,after,reason);return Map.of("ok",true,"pendingChange",true);
        }
        if(after==null)c.events.remove(before.id());else c.events.put(after.id(),after);
        c.report="";audit(c,actor,action,before,after,reason);return Map.of("ok",true,"pendingChange",false);
    }
    static void decide(Main.Calendar c,Main.Member admin,String requestId,boolean approve,String reason){
        Main.require(admin.admin(),"관리자만 변경 요청을 처리할 수 있습니다.");
        Request r=c.changeRequests.get(requestId);Main.require(r!=null&&r.status().equals("PENDING"),"이미 처리되었거나 없는 요청입니다.");
        if(approve){
            Main.require(!Main.closed(c),"입력이 마감되었습니다. 마감을 해제한 뒤 승인해 주세요.");
            Main.require(Main.approved(c.members.get(r.requester())),"요청자의 참여 상태를 확인해 주세요.");
            String eventId=r.before()!=null?r.before().id():r.after().id();checkVersion(c.events.get(eventId),version(r.before()));
            if(r.after()!=null)validateCandidate(c,r.after());
            // 승인 후 기존 보고는 변경됨 상태로 돌리고 새 보고가 필요하다는 기록을 유지한다.
            Set<String> months=new LinkedHashSet<>(lockedMonths(c,r.before()));months.addAll(lockedMonths(c,r.after()));
            for(String month:months){Report report=c.monthReports.get(month);c.monthReports.put(month,new Report(month,report.includeOther(),report.actor(),report.at(),report.file(),"CHANGED"));}
            if(r.after()==null)c.events.remove(eventId);else c.events.put(eventId,r.after());
            c.report="";audit(c,admin,r.action(),r.before(),r.after(),"승인: "+r.reason());
        }
        c.changeRequests.put(r.id(),new Request(r.id(),r.requester(),r.at(),r.action(),r.before(),r.after(),r.reason(),approve?"APPROVED":"REJECTED",admin.id(),Instant.now().toString()));
        audit(c,admin,approve?"REQUEST_APPROVED":"REQUEST_REJECTED",null,null,r.id()+(reason.isBlank()?"":" · "+reason));
    }
    static Map<String,Object> snapshot(Main.Calendar c,Main.Member viewer,Main.Event event){return event==null?Map.of():Main.eventData(c,viewer,event);}
    static List<Object> reportData(Main.Calendar c,Main.Member viewer){
        return c.monthReports.values().stream().sorted(Comparator.comparing(Report::month).reversed()).map(r->(Object)Map.of("month",r.month(),"includeOther",r.includeOther(),"status",r.status(),"at",r.at(),"actor",Main.displayName(c,viewer,r.actor(),"이전 관리자"))).toList();
    }
    static Map<String,Object> history(Main.Calendar c,Main.Member viewer,String eventId,String before){
        List<Change> filtered=c.history.stream().filter(h->viewer.admin()||h.before()!=null||h.after()!=null).filter(h->eventId.isBlank()||(h.before()!=null&&h.before().id().equals(eventId))||(h.after()!=null&&h.after().id().equals(eventId))).toList();
        int start=0;if(!before.isBlank()){start=-1;for(int i=0;i<filtered.size();i++)if(filtered.get(i).id().equals(before)){start=i+1;break;}Main.require(start>=0,"이력 목록이 바뀌었습니다. 다시 열어 주세요.");}
        int end=Math.min(filtered.size(),start+50);List<Object> result=new ArrayList<>();
        for(Change h:filtered.subList(start,end)){
            Main.Event deleted=h.action().equals("DELETE")?h.before():null;
            result.add(Map.of("id",h.id(),"actor",Main.displayName(c,viewer,h.actor(),"이전 참여자"),"at",h.at(),"action",h.action(),"before",snapshot(c,viewer,h.before()),"after",snapshot(c,viewer,h.after()),"reason",h.reason(),"canRestore",deleted!=null&&!c.events.containsKey(deleted.id())&&Main.canDeleteEvent(viewer,deleted)&&!Main.closed(c)));
        }
        return Map.of("items",result,"hasMore",end<filtered.size(),"cursor",end>start?filtered.get(end-1).id():"");
    }
    static List<Object> requests(Main.Calendar c,Main.Member viewer){
        return c.changeRequests.values().stream().filter(r->viewer.admin()||r.requester().equals(viewer.id())).sorted(Comparator.comparing(Request::at).reversed()).map(r->(Object)Map.of("id",r.id(),"requester",Main.displayName(c,viewer,r.requester(),"이전 참여자"),"at",r.at(),"action",r.action(),"before",snapshot(c,viewer,r.before()),"after",snapshot(c,viewer,r.after()),"reason",r.reason(),"status",r.status())).toList();
    }
    static Report confirm(Main.Calendar c,Main.Member admin,YearMonth month,boolean includeOther,Path root)throws Exception{
        Main.require(admin.admin(),"관리자만 보고 완료를 등록할 수 있습니다.");
        Main.require(!c.changeRequests.values().stream().anyMatch(r->r.status().equals("PENDING")&&(overlaps(r.before(),month)||overlaps(r.after(),month))),"해당 월의 변경 승인 요청을 먼저 처리해 주세요.");
        Report existing=c.monthReports.get(month.toString());Main.require(existing==null||!existing.status().equals("CONFIRMED"),"이미 보고 완료·확정된 월입니다.");
        Map<String,Object> data=new LinkedHashMap<>(Main.pdfReportData(c,admin,month,includeOther,Main.reportHolidays(month)));
        List<Map<String,Object>> events=c.events.values().stream().filter(e->Operations.active(e)&&(includeOther||Main.eventCategory(e).equals("SHOOTING"))&&overlaps(e,month)).sorted(Comparator.comparing(Main.Event::start)).map(e->Main.eventData(c,null,e)).toList();data.put("events",events);
        byte[] pdf=Main.generatePdf(data);String file=Main.id()+".pdf";Path directory=root.resolve("reports/final").resolve(c.id);Files.createDirectories(directory);Path temporary=Files.createTempFile(directory,"report-",".tmp");
        try{Files.write(temporary,pdf);Files.move(temporary,directory.resolve(file),StandardCopyOption.ATOMIC_MOVE);}finally{Files.deleteIfExists(temporary);}
        Report report=new Report(month.toString(),includeOther,admin.id(),Instant.now().toString(),file,"CONFIRMED");c.monthReports.put(report.month(),report);audit(c,admin,"REPORT_CONFIRMED",null,null,month.toString());return report;
    }
    static void reopen(Main.Calendar c,Main.Member admin,String month,String reason){
        Main.require(admin.admin(),"관리자만 확정을 해제할 수 있습니다.");Main.require(!reason.isBlank(),"확정 해제 사유를 입력해 주세요.");
        Report report=c.monthReports.get(month);Main.require(report!=null&&Set.of("CONFIRMED","CHANGED").contains(report.status()),"확정된 월을 선택해 주세요.");
        c.monthReports.put(month,new Report(month,report.includeOther(),report.actor(),report.at(),report.file(),"REOPENED"));audit(c,admin,"REPORT_REOPENED",null,null,month+" · "+reason);
    }
    static Map<String,Object> units(Main.Calendar c,Main.Member admin,YearMonth month){
        Main.require(admin.admin(),"관리자만 부대 작성 현황을 볼 수 있습니다.");
        return Operations.units(c,admin,month);
    }
    static String eventUnitKey(String value){return value==null?"":value.strip().replaceAll("\\s+","").toLowerCase(Locale.ROOT);}
    static void roster(Main.Calendar c,Main.Member admin,List<?> input){
        Main.require(admin.admin(),"관리자만 참여 부대를 설정할 수 있습니다.");Main.require(input.size()<=100,"참여 부대는 최대 100개입니다.");
        List<String> next=new ArrayList<>();Set<String> seen=new HashSet<>();for(Object item:input){Main.require(item instanceof String,"부대명을 확인해 주세요.");String name=((String)item).strip();Main.require(!name.isBlank()&&name.length()<=80,"부대명은 1~80자로 입력해 주세요.");Main.require(seen.add(eventUnitKey(name)),"중복된 부대명입니다: "+name);next.add(name);}c.unitRoster=next;audit(c,admin,"ROSTER_UPDATED",null,null,String.join(", ",next));
    }
    static void pinFormat(String pin){Main.require(pin.matches("[0-9]{6}"),"개인 PIN은 숫자 6자리로 입력해 주세요.");}
    static void guardAttempt(Main.Calendar c,String memberId,Instant now){Attempt attempt=c.pinAttempts.get(memberId);Main.require(attempt==null||attempt.lockedUntil().isBlank()||!now.isBefore(Instant.parse(attempt.lockedUntil())),"PIN 입력을 여러 번 실패했습니다. 15분 후 다시 시도해 주세요.");}
    static void failed(Main.Calendar c,String id,Instant now){Attempt old=c.pinAttempts.get(id);int count=old==null||(!old.lockedUntil().isBlank()&&!now.isBefore(Instant.parse(old.lockedUntil())))?1:old.failures()+1;c.pinAttempts.put(id,new Attempt(count,count>=5?now.plusSeconds(900).toString():""));}
    static void verifyPin(Main.Calendar c,Main.Member member,String pin,Instant now)throws Exception{
        Main.require(!member.admin(),"관리자는 관리자 비밀번호로 로그인해 주세요.");guardAttempt(c,member.id(),now);
        Main.require(!member.hash().isBlank(),"개인 PIN 등록이 필요합니다. 관리자에게 숫자 6자리 일회용 설정 PIN을 받아 먼저 등록해 주세요.");
        if(!pin.matches("[0-9]{6}")||!MessageDigest.isEqual(Main.hash(pin,member.salt()).getBytes(StandardCharsets.US_ASCII),member.hash().getBytes(StandardCharsets.US_ASCII))){failed(c,member.id(),now);throw new IllegalArgumentException("이름 또는 PIN을 확인해 주세요.");}c.pinAttempts.remove(member.id());
    }
    static Map<String,Object> issueEnrollment(Main.Calendar c,Main.Member admin,String memberId,Instant now)throws Exception{
        Main.require(admin.admin(),"관리자만 일회용 설정 PIN을 발급할 수 있습니다.");Main.Member member=c.members.get(memberId);Main.require(member!=null&&!member.admin(),"일반 참여자를 선택해 주세요.");
        Enrollment previous=c.pinEnrollments.get(memberId);String code;
        // 앞자리가 0이어도 여섯 자리를 보존하고, 재발급 시 직전 PIN과 겹치지 않는다.
        do{code=String.format(Locale.ROOT,"%06d",PIN_RANDOM.nextInt(1_000_000));}
        while(previous!=null&&MessageDigest.isEqual(Main.hash(code,previous.salt()).getBytes(StandardCharsets.US_ASCII),previous.hash().getBytes(StandardCharsets.US_ASCII)));
        String salt=Main.id(),expires=now.plusSeconds(1800).toString();c.pinEnrollments.put(memberId,new Enrollment(Main.hash(code,salt),salt,expires));audit(c,admin,"PIN_CODE_ISSUED",null,null,member.id());return Map.of("code",code,"expiresAt",expires);
    }
    static void enroll(Main.Calendar c,Main.Member member,String code,String pin,Instant now)throws Exception{
        Main.require(!member.admin(),"관리자 계정에는 참여자 PIN을 등록할 수 없습니다.");pinFormat(pin);guardAttempt(c,member.id(),now);Enrollment enrollment=c.pinEnrollments.get(member.id());
        if(!code.matches("[0-9]{6}")||enrollment==null||!now.isBefore(Instant.parse(enrollment.expires()))||!MessageDigest.isEqual(Main.hash(code,enrollment.salt()).getBytes(StandardCharsets.US_ASCII),enrollment.hash().getBytes(StandardCharsets.US_ASCII))){failed(c,member.id(),now);throw new IllegalArgumentException("일회용 설정 PIN이 올바르지 않거나 만료되었습니다. 관리자에게 숫자 6자리 PIN을 다시 발급받아 주세요.");}
        String salt=Main.id();c.members.put(member.id(),new Main.Member(member.id(),member.name(),salt,Main.hash(pin,salt),false,member.status(),member.noticeWriter()));c.pinEnrollments.remove(member.id());c.pinAttempts.remove(member.id());
        Main.sessions.entrySet().removeIf(e->e.getValue().calendar().equals(c.id)&&e.getValue().member().equals(member.id()));audit(c,member,"PIN_ENROLLED",null,null,"");
    }
    static String query(HttpExchange x,String key){String raw=x.getRequestURI().getRawQuery();if(raw==null)return "";for(String part:raw.split("&")){String[] pair=part.split("=",2);if(pair[0].equals(key))return java.net.URLDecoder.decode(pair.length==2?pair[1]:"",StandardCharsets.UTF_8);}return "";}
    static boolean handle(HttpExchange x,Main.Calendar c,Main.Member me,String path,boolean post,Map<String,Object> body)throws Exception{
        if(path.equals("/api/event/history")&&post){Main.reply(x,200,history(c,me,Main.field(body,"eventId",64),Main.field(body,"before",64)));return true;}
        if(path.equals("/api/event/restore")&&post){Change h=c.history.stream().filter(item->item.id().equals(Main.needed(body,"historyId",64))&&item.action().equals("DELETE")).findFirst().orElse(null);Main.require(h!=null&&h.before()!=null,"삭제 이력을 찾을 수 없습니다.");Main.require(!c.events.containsKey(h.before().id()),"이미 복구된 일정입니다.");Main.require(Main.canDeleteEvent(me,h.before()),"관리자 또는 원래 작성자만 복구할 수 있습니다.");
            Map<String,Object> result=mutate(c,me,"RESTORE",null,h.before(),Main.flag(body,"requestChange",false),Main.field(body,"reason",1000));Main.save();Main.reply(x,200,result);return true;}
        if(path.equals("/api/change-requests")&&!post){Main.reply(x,200,Map.of("items",requests(c,me)));return true;}
        if(path.equals("/api/change-requests/decide")&&post){String action=Main.needed(body,"action",16);Main.require(Set.of("approve","reject").contains(action),"처리 방법을 확인해 주세요.");decide(c,me,Main.needed(body,"id",64),action.equals("approve"),Main.field(body,"reason",1000));Main.save();Main.reply(x,200,Map.of("ok",true));return true;}
        if(path.equals("/api/units/status")&&post){Main.reply(x,200,units(c,me,YearMonth.parse(Main.needed(body,"month",7))));return true;}
        if(path.equals("/api/units")&&post){Main.require(body.get("units") instanceof List<?>,"참여 부대 목록을 확인해 주세요.");roster(c,me,(List<?>)body.get("units"));Main.save();Main.reply(x,200,Map.of("ok",true));return true;}
        if(path.equals("/api/report/confirm")&&post){Main.require(Main.flag(body,"reported",false),"실제 보고 완료 여부를 확인해 주세요.");confirm(c,me,YearMonth.parse(Main.needed(body,"month",7)),Main.flag(body,"includeOther",false),Main.DATA);Main.save();Main.reply(x,200,Map.of("ok",true));return true;}
        if(path.equals("/api/report/reopen")&&post){reopen(c,me,Main.needed(body,"month",7),Main.needed(body,"reason",1000));Main.save();Main.reply(x,200,Map.of("ok",true));return true;}
        if(path.equals("/api/report/final")&&!post){Main.require(me.admin(),"관리자만 확정 보고서를 내려받을 수 있습니다.");String month=query(x,"month");Report report=c.monthReports.get(month);Main.require(report!=null,"저장된 확정 보고서가 없습니다.");Main.sendPdf(x,Files.readAllBytes(Main.DATA.resolve("reports/final").resolve(c.id).resolve(report.file())),month+"_확정보고.pdf");return true;}
        if(path.equals("/api/pin/enrollment")&&post){Map<String,Object> result=issueEnrollment(c,me,Main.needed(body,"id",64),Instant.now());Main.save();Main.reply(x,200,result);return true;}
        if(path.equals("/api/pin/change")&&post){Main.require(!me.admin(),"참여자 PIN 변경 기능입니다.");String next=Main.needed(body,"pin",6);pinFormat(next);try{verifyPin(c,me,Main.field(body,"currentPin",6),Instant.now());}catch(Exception e){Main.save();throw e;}String salt=Main.id();c.members.put(me.id(),new Main.Member(me.id(),me.name(),salt,Main.hash(next,salt),false,me.status(),me.noticeWriter()));Main.sessions.entrySet().removeIf(e->e.getValue().calendar().equals(c.id)&&e.getValue().member().equals(me.id())&&!e.getKey().equals(Main.token(x)));audit(c,me,"PIN_CHANGED",null,null,"");Main.save();Main.reply(x,200,Map.of("ok",true));return true;}
        return Backups.handle(x,c,me,path,post,body);
    }
}
