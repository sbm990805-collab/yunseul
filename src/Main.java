import com.sun.net.httpserver.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Java 21 표준 라이브러리만 사용하는 공유 캘린더 서버. */
public class Main {
    static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    static final Path DATA = Path.of(System.getenv().getOrDefault("CALENDAR_DATA", "data"));
    static final Map<String, Session> sessions = new HashMap<>();
    static Store store;
    // 탭별 접속 신호를 저장한다. 로그인 유지와 현재 접속 여부는 별도로 판단한다.
    static final Map<String, Presence> presence = new HashMap<>();
    static final Duration PRESENCE_TTL = Duration.ofSeconds(45);
    record Presence(String token, Instant seen) {}
    static List<Object> onlineMembers(Calendar calendar) {
        Instant now = Instant.now();
        presence.entrySet().removeIf(entry -> entry.getValue().seen().plus(PRESENCE_TTL).isBefore(now)
            || !sessions.containsKey(entry.getValue().token())
            || sessions.get(entry.getValue().token()).expires().isBefore(now));
        Set<String> ids = new LinkedHashSet<>();
        for (Presence p : presence.values()) {
            Session session = sessions.get(p.token());
            if (session.calendar().equals(calendar.id)) ids.add(session.member());
        }
        List<Object> result = new ArrayList<>();
        calendar.members.values().stream().filter(member -> ids.contains(member.id())).forEach(member ->
            result.add(Map.of("id", member.id(), "name", member.name(), "admin", member.admin())));
        return result;
    }
    static class Store implements Serializable { Map<String, Calendar> calendars = new LinkedHashMap<>(); }
    static class Calendar implements Serializable {
        private static final long serialVersionUID = -1702722273466653410L;
        String id, name, notice = "", deadline = "", report = "";
        String unitName="", selectedDate="", selectedEndDate="", selectedRangeId="";
        String inviteCode, inviteCodeExpiresAt;
        String autoPdfNextSourceMonth, autoPdfStartedSourceMonth;
        Map<String,String> autoPdfDownloads=new HashMap<>();
        Map<String,CreationReceipt> creationReceipts=new LinkedHashMap<>();
        Map<String,Planning.Poll> polls=new LinkedHashMap<>();
        Map<String,Planning.Leave> leaves=new LinkedHashMap<>();
        List<Operations.Alert> alerts=new ArrayList<>();
        Map<String,Operations.Submission> submissions=new LinkedHashMap<>();
        Map<String,Operations.Handover> handovers=new LinkedHashMap<>();
        List<Features.Change> history=new ArrayList<>();
        Map<String,Features.Request> changeRequests=new LinkedHashMap<>();
        Map<String,Features.Report> monthReports=new LinkedHashMap<>();
        List<String> unitRoster=new ArrayList<>();
        Map<String,Features.Enrollment> pinEnrollments=new HashMap<>();
        Map<String,Features.Attempt> pinAttempts=new HashMap<>();
        Map<String, Member> members = new LinkedHashMap<>();
        Map<String, Event> events = new LinkedHashMap<>();
        List<ShootingRange> ranges = defaultRanges();
        List<Notice> notices = new ArrayList<>();
        List<ChatMessage> chatMessages = new ArrayList<>();
        Map<String,Map<String,ContactNote>> contacts = new HashMap<>();
    }
    static boolean ensureInviteCode(Calendar c, Instant now) {
        if(c.inviteCode==null || c.inviteCodeExpiresAt==null || !now.isBefore(Instant.parse(c.inviteCodeExpiresAt))) {
            c.inviteCode=id(); c.inviteCodeExpiresAt=now.plusSeconds(3600).toString(); return true;
        }
        return false;
    }
    static void rotateInviteCodes() throws Exception {
        boolean changed=false;
        for(Calendar c:store.calendars.values())changed=ensureInviteCode(c,Instant.now())||changed;
        if(changed)save();
    }
    record ContactNote(String alias,String memo) implements Serializable {}
    record ChatMessage(String id, String sender, String recipient, String body, String createdAt, String clientId, boolean read) implements Serializable {}
    static boolean inThread(ChatMessage message,String me,String peer) {
        return (message.sender().equals(me)&&message.recipient().equals(peer))||(message.sender().equals(peer)&&message.recipient().equals(me));
    }
    static Map<String,Object> chatData(ChatMessage m) {
        return Map.of("id",m.id(),"senderId",m.sender(),"recipientId",m.recipient(),"body",m.body(),"createdAt",m.createdAt(),"read",m.read());
    }
    static String displayName(Calendar c,Member viewer,String targetId,String fallback) {
        Member target=c.members.get(targetId);if(target==null)return fallback;
        if(viewer!=null){ContactNote note=c.contacts.getOrDefault(viewer.id(),Map.of()).get(targetId);if(note!=null&&!note.alias().isBlank())return note.alias();}
        return target.name();
    }
    static String noticePersonName(Calendar c,Member viewer,String personId,String storedName,Notice notice) {
        if(personId!=null&&c.members.containsKey(personId))return displayName(c,viewer,personId,storedName);
        Set<String> candidates=new HashSet<>();
        for(Member member:c.members.values())if(member.name().equals(storedName))candidates.add(member.id());
        if(storedName.equals(notice.authorName())&&c.members.containsKey(notice.authorId()))candidates.add(notice.authorId());
        return candidates.size()==1?displayName(c,viewer,candidates.iterator().next(),storedName):storedName;
    }
    static List<Object> visibleOnlineMembers(Calendar c,Member viewer) {
        List<Object> result=new ArrayList<>();
        for(Object item:onlineMembers(c)){
            Map<?,?> member=(Map<?,?>)item;String id=(String)member.get("id");
            result.add(Map.of("id",id,"name",displayName(c,viewer,id,(String)member.get("name")),"admin",member.get("admin")));
        }
        return result;
    }
    record NoticeRevision(String body, String replacedBy, String replacedAt, boolean urgent, String replacedById) implements Serializable {}
    record Notice(String id, String authorId, String authorName, String body, String createdAt, String updatedAt, String updatedBy, List<NoticeRevision> revisions, boolean urgent, String updatedById) implements Serializable {}
    static String noticeVersion(Notice n) { return n.updatedAt()!=null && !n.updatedAt().isEmpty() ? n.updatedAt() : n.id(); }
    static void publishNotice(Calendar c, Member author, String body, boolean urgent) {
        c.notice=body;
        if(!body.isBlank()) c.notices.add(0,new Notice(id(),author.id(),author.name(),body,Instant.now().toString(),"","",new ArrayList<>(),urgent,""));
    }
    static List<Object> noticeData(Calendar c,Member viewer) {
        return c.notices.stream().map(n->(Object)Map.of("id",n.id(),"authorId",n.authorId(),"authorName",displayName(c,viewer,n.authorId(),n.authorName()),"body",n.body(),"createdAt",n.createdAt(),"updatedAt",n.updatedAt()==null?"":n.updatedAt(),"updatedBy",noticePersonName(c,viewer,n.updatedById(),n.updatedBy()==null?"":n.updatedBy(),n),"version",noticeVersion(n),"revisions",n.revisions()==null?List.of():n.revisions().stream().map(r->Map.of("body",r.body(),"replacedBy",noticePersonName(c,viewer,r.replacedById(),r.replacedBy(),n),"replacedAt",r.replacedAt(),"urgent",r.urgent())).toList(),"urgent",n.urgent())).toList();
    }
    record ShootingRange(String id, String code, String name) implements Serializable {}
    static void localizeNewRanges(Calendar calendar, boolean japanese) {
        if (japanese) calendar.ranges.replaceAll(r -> new ShootingRange(r.id(), r.code(), r.code()+"射撃場"));
    }
    static List<ShootingRange> defaultRanges() {
        return new ArrayList<>(List.of(new ShootingRange(id(),"A","A 사격장"),new ShootingRange(id(),"B","B 사격장"),new ShootingRange(id(),"C","C 사격장")));
    }
    static ShootingRange rangeFor(Calendar c, Event e) {
        return c.ranges.stream().filter(r->r.id().equals(e.rangeId())).findFirst().orElse(null);
    }
    static List<Object> rangeData(Calendar c) {
        return c.ranges.stream().map(r->(Object)Map.of("id",r.id(),"code",r.code(),"name",r.name())).toList();
    }
    record Member(String id, String name, String salt, String hash, boolean admin, String status, boolean noticeWriter) implements Serializable {}
    static boolean canPostNotice(Member member) { return member.admin() || member.noticeWriter(); }
    static boolean approved(Member member) { return member!=null && !"PENDING".equals(member.status()); }
    record Event(String id, String owner, String title, String start, String end, String location, String memo, String category, String rangeId, boolean allDay, String unitName, String phase) implements Serializable {
        Event(String id,String owner,String title,String start,String end,String location,String memo,String category,String rangeId,boolean allDay,String unitName){this(id,owner,title,start,end,location,memo,category,rangeId,allDay,unitName,null);}
    }
    static String eventEndDate(Event e) {
        LocalDate date=LocalDateTime.parse(e.end()).toLocalDate();return (e.allDay()?date.minusDays(1):date).toString();
    }
    static String eventUnit(Event e) { return e.unitName()==null?"":e.unitName(); }
    static Map<String,Object> eventData(Calendar c,Member viewer,Event e) {
        Map<String,Object> item=new LinkedHashMap<>(Map.of("id",e.id(),"owner",e.owner(),"ownerName",displayName(c,viewer,e.owner(),(c.members.get(e.owner())==null?"이전 참여자":c.members.get(e.owner()).name())),"title",e.title(),"start",e.start(),"end",e.end(),"location",e.location(),"memo",e.memo(),"category",eventCategory(e)));
        ShootingRange range=rangeFor(c,e);
        item.put("rangeId",range==null?"":range.id());item.put("rangeCode",range==null?"":range.code());item.put("rangeName",range==null?"":range.name());
        item.put("phase",Operations.phase(e));item.put("phaseLabel",Operations.phaseLabel(e));item.put("version",Features.version(e));item.put("lockedMonths",Features.lockedMonths(c,e));item.put("allDay",e.allDay());item.put("startDate",e.start().substring(0,10));item.put("endDate",eventEndDate(e));item.put("unitName",eventUnit(e));
        if(eventCategory(e).equals("SHOOTING"))item.put("location",range==null?"":range.name());return item;
    }
    static boolean canDeleteEvent(Member member,Event event){return member!=null&&event!=null&&(member.admin()||event.owner().equals(member.id()));}
    static Map<String,Object> pdfReportData(Calendar c,Member viewer,YearMonth month,boolean includeOther,Map<String,String> holidays){
        require(viewer.admin(),"관리자만 일정표 보고 PDF를 저장할 수 있습니다.");
        require(month.getYear()>=1900&&month.getYear()<=2200,"보고할 연도를 확인해 주세요.");
        LocalDateTime from=month.atDay(1).atStartOfDay(),until=month.plusMonths(1).atDay(1).atStartOfDay();
        List<Map<String,Object>> events=c.events.values().stream().filter(e->includeOther||eventCategory(e).equals("SHOOTING"))
            .filter(Operations::active).filter(e->LocalDateTime.parse(e.start()).isBefore(until)&&LocalDateTime.parse(e.end()).isAfter(from))
            .sorted(Comparator.comparing(Event::start)).map(e->eventData(c,viewer,e)).toList();
        return Map.of("calendarName",c.name,"month",month.toString(),"reporter",viewer.name(),"generatedAt",LocalDateTime.now(ZONE).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),"includeOther",includeOther,"events",events,"holidays",holidays);
    }
    static byte[] generatePdf(Map<String,Object> data)throws Exception{
        String python=System.getenv().getOrDefault("CALENDAR_PDF_PYTHON",Files.isExecutable(Path.of(".venv/bin/python"))?".venv/bin/python":"python3");
        Process process=new ProcessBuilder(python,"scripts/report_pdf.py").start();
        FutureTask<byte[]> output=new FutureTask<>(()->process.getInputStream().readNBytes(32*1024*1024+1));
        FutureTask<byte[]> errors=new FutureTask<>(()->process.getErrorStream().readAllBytes());
        Thread.startVirtualThread(output);Thread.startVirtualThread(errors);
        try{
            try(var input=process.getOutputStream()){input.write(Json.write(data).getBytes(StandardCharsets.UTF_8));}
            if(!process.waitFor(45,TimeUnit.SECONDS)){process.destroyForcibly();throw new IllegalArgumentException("PDF 생성 시간이 초과되었습니다. 다시 시도해 주세요.");}
            byte[] result=output.get();
            if(process.exitValue()!=0){String error=new String(errors.get(),StandardCharsets.UTF_8);System.err.println(error.substring(0,Math.min(error.length(),2000)));throw new IllegalArgumentException("PDF를 생성하지 못했습니다. PDF 환경 설정을 확인해 주세요.");}
            require(result.length<=32*1024*1024&&result.length>5&&new String(result,0,5,StandardCharsets.US_ASCII).equals("%PDF-"),"PDF 생성 결과를 확인해 주세요.");return result;
        }finally{if(process.isAlive())process.destroyForcibly();}
    }
    static LocalDate autoPdfDueDate(YearMonth source) { return source.atEndOfMonth().minusDays(1); }
    static Path autoPdfDirectory(Calendar c,Path root) { return root.resolve("reports").resolve("pdf").resolve(c.id); }
    static boolean validPdf(Path file)throws IOException {
        if(!Files.isRegularFile(file)||Files.size(file)<6)return false;
        try(var input=Files.newInputStream(file)){return Arrays.equals(input.readNBytes(5),"%PDF-".getBytes(StandardCharsets.US_ASCII));}
    }
    static Map<String,String> reportHolidays(YearMonth month)throws IOException {
        Map<String,Object> all=Json.parse(Files.readString(Path.of("scripts/holidays.json")));
        Map<String,String> result=new LinkedHashMap<>();
        if(all.get(String.valueOf(month.getYear())) instanceof Map<?,?> year)for(var entry:year.entrySet())result.put(month.getYear()+"-"+entry.getKey(),String.valueOf(entry.getValue()));
        return result;
    }
    static boolean saveAutoPdf(Calendar c,YearMonth source,LocalDateTime now,Path root)throws Exception {
        YearMonth target=source.plusMonths(1);Path directory=autoPdfDirectory(c,root),file=directory.resolve(target+".pdf");
        if(validPdf(file))return false;
        Member admin=c.members.values().stream().filter(m->m.admin()&&approved(m)).findFirst().orElseThrow(()->new IllegalArgumentException("보고서를 생성할 관리자가 없습니다."));
        Map<String,Object> data=new LinkedHashMap<>(pdfReportData(c,admin,target,false,reportHolidays(target)));
        // 자동 보고서는 특정 관리자의 개인 별칭 대신 원래 계정 이름을 사용한다.
        List<Map<String,Object>> events=new ArrayList<>();
        for(Event event:c.events.values())if(Operations.active(event)&&eventCategory(event).equals("SHOOTING")&&LocalDateTime.parse(event.start()).isBefore(target.plusMonths(1).atDay(1).atStartOfDay())&&LocalDateTime.parse(event.end()).isAfter(target.atDay(1).atStartOfDay()))events.add(eventData(c,null,event));
        events.sort(Comparator.comparing(e->(String)e.get("start")));data.put("events",events);
        data.put("generatedAt",now.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
        byte[] bytes=generatePdf(data);Files.createDirectories(directory);Path temp=Files.createTempFile(directory,"report-",".tmp");
        try{Files.write(temp,bytes);Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE);}finally{Files.deleteIfExists(temp);}
        return true;
    }
    static boolean runAutoPdfReports(Calendar c,LocalDateTime now,Path root)throws Exception {
        boolean changed=false;
        if(c.autoPdfNextSourceMonth==null){c.autoPdfNextSourceMonth=YearMonth.from(now).toString();changed=true;}
        if(c.autoPdfStartedSourceMonth==null){c.autoPdfStartedSourceMonth=c.autoPdfNextSourceMonth;changed=true;}
        YearMonth source=YearMonth.parse(c.autoPdfNextSourceMonth);
        while(!now.toLocalDate().isBefore(autoPdfDueDate(source))) {
            saveAutoPdf(c,source,now,root);
            source=source.plusMonths(1);c.autoPdfNextSourceMonth=source.toString();changed=true;
        }
        return changed;
    }
    static List<Path> savedPdfFiles(Calendar c,Path root)throws IOException {
        Path directory=autoPdfDirectory(c,root);if(!Files.isDirectory(directory))return List.of();
        try(var files=Files.list(directory)){return files.filter(p->p.getFileName().toString().matches("[0-9]{4}-[0-9]{2}\\.pdf")).filter(p->{try{return validPdf(p);}catch(IOException e){return false;}}).sorted(Comparator.reverseOrder()).toList();}
    }
    static Map<String,Object> autoPdfStatus(Calendar c,Path root)throws IOException {
        List<Path> files=savedPdfFiles(c,root);YearMonth source=c.autoPdfNextSourceMonth==null?YearMonth.now(ZONE):YearMonth.parse(c.autoPdfNextSourceMonth);
        Map<String,Object> result=new LinkedHashMap<>();result.put("ready",!files.isEmpty());result.put("nextDate",autoPdfDueDate(source).toString());result.put("nextMonth",source.plusMonths(1).toString());
        result.put("month",files.isEmpty()?"":files.get(0).getFileName().toString().substring(0,7));
        result.put("savedAt",files.isEmpty()?"":Files.getLastModifiedTime(files.get(0)).toInstant().toString());return result;
    }
    static Path latestSavedPdf(Calendar c,Member viewer,Path root)throws IOException {
        require(viewer.admin(),"관리자만 저장된 일정표 보고 PDF를 내려받을 수 있습니다.");
        List<Path> files=savedPdfFiles(c,root);require(!files.isEmpty(),"아직 자동 저장된 보고서가 없습니다.");return files.get(0);
    }
    static LocalDate reportReminderDate(YearMonth source){return source.atDay(Math.min(30,source.lengthOfMonth()));}
    static Map<String,Object> reportReminderData(Calendar c,Member viewer,LocalDate today,Path root)throws IOException {
        require(viewer.admin(),"관리자만 보고 알림을 확인할 수 있습니다.");
        YearMonth current=YearMonth.from(today),source=today.isBefore(reportReminderDate(current))?current.minusMonths(1):current;
        YearMonth started=c.autoPdfStartedSourceMonth==null?current:YearMonth.parse(c.autoPdfStartedSourceMonth);
        String target=source.plusMonths(1).toString(),downloaded=c.autoPdfDownloads==null?"":c.autoPdfDownloads.getOrDefault(viewer.id(),"");
        boolean pending=!source.isBefore(started)&&downloaded.compareTo(target)<0;
        Features.Report confirmed=c.monthReports.get(target);if(confirmed!=null&&confirmed.status().equals("CONFIRMED"))pending=false;
        YearMonth next=today.isBefore(reportReminderDate(current))?current:current.plusMonths(1);
        return Map.of("pending",pending,"month",target,"date",reportReminderDate(source).toString(),"ready",validPdf(autoPdfDirectory(c,root).resolve(target+".pdf")),"nextDate",reportReminderDate(next).toString());
    }
    static Path selectedSavedPdf(Calendar c,Member viewer,Path root,String month)throws IOException {
        require(viewer.admin(),"관리자만 저장된 일정표 보고 PDF를 내려받을 수 있습니다.");
        if(month.isBlank())return latestSavedPdf(c,viewer,root);
        require(month.matches("[0-9]{4}-[0-9]{2}"),"보고할 월을 확인해 주세요.");YearMonth.parse(month);
        Path file=autoPdfDirectory(c,root).resolve(month+".pdf");require(validPdf(file),"해당 월의 자동 저장 PDF를 준비하고 있습니다.");return file;
    }
    static void recordReportDownload(Calendar c,Member viewer,String month){
        require(viewer.admin(),"관리자만 보고서를 다운로드할 수 있습니다.");YearMonth.parse(month);
        if(c.autoPdfDownloads==null)c.autoPdfDownloads=new HashMap<>();
        if(c.autoPdfDownloads.getOrDefault(viewer.id(),"").compareTo(month)<0)c.autoPdfDownloads.put(viewer.id(),month);
    }
    static void sendPdf(HttpExchange x,byte[] pdf,String filename)throws IOException {
        x.getResponseHeaders().set("Content-Disposition","attachment; filename=\"schedule.pdf\"; filename*=UTF-8''"+URLEncoder.encode(filename,StandardCharsets.UTF_8).replace("+","%20"));
        send(x,200,"application/pdf",pdf);
    }
    static boolean searchMatches(String value,String query) { return value.toLowerCase(Locale.ROOT).replaceAll("\\s+","").contains(query); }
    static Map<String,Object> unitSearch(Calendar c,Member viewer,Map<String,Object> body) {
        require(viewer.admin(),"관리자만 부대별 사격 일정을 조회할 수 있습니다.");
        String query=field(body,"query",80).toLowerCase(Locale.ROOT).replaceAll("\\s+","");
        String mode=body.containsKey("mode")?needed(body,"mode",16):"UNIT";require(Set.of("UNIT","PERSON").contains(mode),"검색 대상을 확인해 주세요.");
        String first=field(body,"startDate",10),last=field(body,"endDate",10);
        LocalDateTime from=first.isBlank()?null:LocalDate.parse(first).atStartOfDay(),until=last.isBlank()?null:LocalDate.parse(last).plusDays(1).atStartOfDay();
        require(from==null||until==null||from.isBefore(until),"검색 종료 날짜는 시작 날짜와 같거나 이후여야 합니다.");
        Set<String> matchingMembers=new LinkedHashSet<>();
        for(Member member:c.members.values())if(approved(member)&&(searchMatches(member.name(),query)||searchMatches(displayName(c,viewer,member.id(),member.name()),query)))matchingMembers.add(member.id());
        List<Event> found=c.events.values().stream().filter(e->eventCategory(e).equals("SHOOTING"))
            .filter(e->mode.equals("PERSON")?matchingMembers.contains(e.owner()):searchMatches(eventUnit(e),query)||(eventUnit(e).isBlank()&&matchingMembers.contains(e.owner())))
            .filter(e->(from==null||LocalDateTime.parse(e.end()).isAfter(from))&&(until==null||LocalDateTime.parse(e.start()).isBefore(until)))
            .sorted(Comparator.comparing(Event::start)).toList();
        Set<String> owners=new LinkedHashSet<>(matchingMembers);for(Event e:found)owners.add(e.owner());
        List<Object> members=new ArrayList<>();for(String owner:owners){Member member=c.members.get(owner);long count=found.stream().filter(e->e.owner().equals(owner)).count();members.add(Map.of("name",displayName(c,viewer,owner,member.name()),"count",count));}
        Map<String,String> registered=new HashMap<>(),updated=new HashMap<>();
        for(Features.Change change:c.history){
            Event event=change.after()!=null?change.after():change.before();if(event==null)continue;
            if(change.action().equals("CREATE"))registered.merge(event.id(),change.at(),(a,b)->Instant.parse(a).isBefore(Instant.parse(b))?a:b);
            if(Set.of("UPDATE","RESTORE","HANDOVER").contains(change.action()))updated.merge(event.id(),change.at(),(a,b)->Instant.parse(a).isAfter(Instant.parse(b))?a:b);
        }
        List<Object> rows=new ArrayList<>();for(Event event:found){Map<String,Object> row=eventData(c,viewer,event);row.put("registeredAt",registered.getOrDefault(event.id(),""));row.put("lastChangedAt",updated.getOrDefault(event.id(),""));rows.add(row);}
        return Map.of("events",rows,"members",members,"count",found.size());
    }
    record CreationReceipt(String fingerprint,Map<String,Object> result,String at) implements Serializable {}
    static String creationFingerprint(Map<String,Object> body){Map<String,Object> sorted=new TreeMap<>(body);sorted.remove("clientId");return Features.digest(Json.write(sorted).getBytes(StandardCharsets.UTF_8));}
    static CreationReceipt creationReceipt(Calendar c,Member me,Map<String,Object> body){
        String key=field(body,"clientId",64);if(key.isBlank()||!field(body,"id",64).isBlank())return null;
        require(key.replace("-","").matches("[a-f0-9]{32}"),"저장 요청 식별자를 확인해 주세요.");CreationReceipt receipt=c.creationReceipts.get(me.id()+":"+key);
        if(receipt!=null)require(receipt.fingerprint().equals(creationFingerprint(body)),"저장 요청 내용이 바뀌었습니다. 입력 내용을 확인해 다시 저장해 주세요.");return receipt;
    }
    static Map<String,Object> persistEvent(Calendar c,Member me,Event old,Event candidate,Map<String,Object> body)throws Exception{
        {
            Map<String,Object> result=Features.mutate(c,me,old==null?"CREATE":"UPDATE",old,candidate,flag(body,"requestChange",false),field(body,"reason",1000));
            String clientId=field(body,"clientId",64);if(old==null&&!clientId.isBlank()){
                require(c.creationReceipts.size()<20000,"저장 요청 보관 한도에 도달했습니다. 관리자에게 문의해 주세요.");
                c.creationReceipts.put(me.id()+":"+clientId,new CreationReceipt(creationFingerprint(body),new LinkedHashMap<>(result),Instant.now().toString()));
            }
            save();return result;
        }
    }
    static String eventCategory(Event e) {
        if(e.category()!=null) return e.category();
        // 최초 체험용 회의는 기타 일정으로 복원하고, 기존 일정은 사격으로 유지한다.
        return e.title().equals("예시 · 일정 조율 회의") ? "OTHER" : "SHOOTING";
    }
    record Session(String calendar, String member, Instant expires) {}
    static String id() { return UUID.randomUUID().toString().replace("-", ""); }
    static String hash(String password, String salt) throws Exception {
        var spec = new PBEKeySpec(password.toCharArray(), HexFormat.of().parseHex(salt), 120000, 256);
        try { return HexFormat.of().formatHex(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded()); }
        finally { spec.clearPassword(); }
    }
    static void save() throws Exception {
        if(Planning.current.get()!=null&&Planning.isDemo(Planning.current.get()))return;
        Files.createDirectories(DATA);Backups.privatePath(DATA,true);Path tmp = DATA.resolve("store.tmp");
        try(var out = new ObjectOutputStream(Files.newOutputStream(tmp))) { Backups.privatePath(tmp,false);out.writeObject(store); }
        Files.move(tmp, DATA.resolve("store.bin"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        if(calendarWrite.get()!=null)calendarWrite.get().saved=true;
    }
    static boolean closed(Calendar c) { return !c.deadline.isEmpty() && !LocalDateTime.now(ZONE).isBefore(LocalDateTime.parse(c.deadline)); }
    static void require(boolean ok, String message) { if (!ok) throw new IllegalArgumentException(message); }
    static String field(Map<String,Object> m, String key, int max) {
        Object value = m.getOrDefault(key, "");
        require(value instanceof String, "입력 형식이 올바르지 않습니다.");
        String s = ((String)value).trim(); require(s.length() <= max, "입력 내용이 너무 깁니다."); return s;
    }
    static boolean flag(Map<String,Object> body,String key,boolean fallback) {
        if(!body.containsKey(key))return fallback;require(body.get(key) instanceof Boolean,"선택 항목을 확인해 주세요.");return (Boolean)body.get(key);
    }
    static String needed(Map<String,Object> m, String key, int max) { String s=field(m,key,max); require(!s.isBlank(), "필수 항목을 입력해 주세요: "+key); return s; }
    static void reply(HttpExchange x, int status, Object value) throws IOException { send(x,status,"application/json; charset=utf-8",Json.write(value).getBytes(StandardCharsets.UTF_8)); }
    static void send(HttpExchange x,int status,String type,byte[] bytes) throws IOException {
        x.getResponseHeaders().set("Content-Type",type); x.getResponseHeaders().set("Cache-Control","no-store");
        x.getResponseHeaders().set("X-Content-Type-Options","nosniff");x.getResponseHeaders().set("Referrer-Policy","same-origin");if(Hosting.SETTINGS.production())x.getResponseHeaders().set("Strict-Transport-Security","max-age=31536000");
        x.getResponseHeaders().set("Content-Security-Policy","default-src 'self'; style-src 'self'; script-src 'self'; frame-ancestors 'none'; base-uri 'none'");
        x.sendResponseHeaders(status,bytes.length); try(var out=x.getResponseBody()){out.write(bytes);}
    }
    static void login(HttpExchange x,Calendar c,Member member) {
        sessions.entrySet().removeIf(e -> e.getValue().expires().isBefore(Instant.now()));
        String token=id()+id(); sessions.put(token,new Session(c.id,member.id(),Instant.now().plusSeconds(43200)));
        x.getResponseHeaders().add("Set-Cookie","session="+token+"; HttpOnly; SameSite=Strict; Path=/; Max-Age=43200"+Hosting.cookieSecurity(Hosting.SETTINGS));
    }
    static String token(HttpExchange x) { for(String part:x.getRequestHeaders().getFirst("Cookie")==null?new String[0]:x.getRequestHeaders().getFirst("Cookie").split(";")) if(part.trim().startsWith("session="))return part.trim().substring(8); return ""; }
    static final class CalendarWrite { final String id;final byte[] checkpoint;boolean saved;CalendarWrite(Calendar c)throws IOException{id=c.id;checkpoint=Backups.serialize(c);} }
    static final ThreadLocal<CalendarWrite> calendarWrite=new ThreadLocal<>();
    static boolean writesCalendar(String path,boolean post,Map<String,Object> body){
        if(!post)return false;
        if(path.equals("/api/chat/thread"))return flag(body,"markRead",false);
        return !Set.of("/api/presence","/api/leave","/api/logout","/api/unit-search","/api/conflicts","/api/unit-completions","/api/notifications","/api/event/history","/api/units/status","/api/report/pdf","/api/report/excel").contains(path);
    }
    static synchronized void api(HttpExchange x) throws Exception {
        try{apiRequest(x);}catch(Exception failure){CalendarWrite write=calendarWrite.get();if(write!=null&&!write.saved&&!Arrays.equals(write.checkpoint,Backups.serialize(store.calendars.get(write.id))))store.calendars.put(write.id,Backups.deserialize(write.checkpoint));throw failure;}finally{calendarWrite.remove();Planning.current.remove();}
    }
    static void apiRequest(HttpExchange x) throws Exception {
        String path=x.getRequestURI().getPath(); boolean post=x.getRequestMethod().equals("POST");
        require(post || x.getRequestMethod().equals("GET"),"지원하지 않는 요청입니다.");
        Map<String,Object> body = new HashMap<>();
        if(post) {
            String origin=x.getRequestHeaders().getFirst("Origin");
            require(Hosting.allowedOrigin(x,Hosting.SETTINGS),"허용되지 않는 사이트 출처입니다. 올바른 HTTPS 주소로 접속해 주세요.");
            byte[] bytes=x.getRequestBody().readNBytes(32769); require(bytes.length<=32768,"요청이 너무 큽니다.");
            body=Json.parse(new String(bytes,StandardCharsets.UTF_8));
        }
        if(post&&!Hosting.allowAuthentication(x,path,body)){x.getResponseHeaders().set("Retry-After","900");reply(x,429,Map.of("error","로그인 요청이 너무 많습니다. 15분 후 다시 시도해 주세요."));return;}
        if(Planning.publicHandle(x,path,post,body))return;
        if(!post && path.equals("/api/time")){reply(x,200,Map.of("now",Instant.now().toString(),"zone","Asia/Seoul"));return;}
        if(post && path.equals("/api/admin-login")) {
            String name=needed(body,"name",40), password=needed(body,"password",128);
            List<Calendar> matches=new ArrayList<>();
            for(Calendar calendar:store.calendars.values())for(Member admin:calendar.members.values())
                if(admin.admin() && admin.name().equals(name) && MessageDigest.isEqual(hash(password,admin.salt()).getBytes(StandardCharsets.UTF_8),admin.hash().getBytes(StandardCharsets.UTF_8)))matches.add(calendar);
            String code=field(body,"code",64);
            if(matches.size()>1){rotateInviteCodes();matches.removeIf(calendar->!code.equals(calendar.inviteCode));}
            require(matches.size()==1,"관리자 이름 또는 비밀번호를 확인해 주세요. 같은 정보로 여러 캘린더를 만든 경우 최신 초대 코드도 입력해 주세요.");
            Calendar calendar=matches.get(0);
            Member admin=calendar.members.values().stream().filter(m->m.admin()&&m.name().equals(name)).findFirst().orElseThrow();
            login(x,calendar,admin);reply(x,200,Map.of("ok",true));return;
        }
        if(post&&path.equals("/api/pin/enroll")){
            rotateInviteCodes();String code=needed(body,"code",64),name=needed(body,"name",40);
            Calendar calendar=store.calendars.values().stream().filter(item->code.equals(item.inviteCode)).findFirst().orElse(null);require(calendar!=null,"최신 초대 코드를 확인해 주세요.");
            Member target=calendar.members.values().stream().filter(item->item.name().equals(name)&&!item.admin()).findFirst().orElse(null);require(target!=null,"이름과 일회용 설정 PIN을 확인해 주세요.");
            try{Features.enroll(calendar,target,needed(body,"enrollmentCode",6),needed(body,"pin",6),Instant.now());}catch(Exception e){save();throw e;}save();reply(x,200,Map.of("ok",true));return;
        }
        if(post&&path.equals("/api/create")&&Hosting.SETTINGS.production()){reply(x,403,Map.of("error","공개 사이트에서는 새 캘린더를 만들 수 없습니다."));return;}
        if(post && Set.of("/api/create","/api/join","/api/login").contains(path)) {
            String name=needed(body,"name",40), password=field(body,"password",128);
            if(path.equals("/api/create")) require(password.length()>=8,"관리자 비밀번호는 8자 이상 입력해 주세요.");
            Calendar c; Member member;
            if(path.equals("/api/create")) {
                c=new Calendar(); localizeNewRanges(c,"ja".equals(body.get("language"))); c.autoPdfNextSourceMonth=YearMonth.now(ZONE).toString(); c.autoPdfStartedSourceMonth=c.autoPdfNextSourceMonth; c.id=id(); c.name=needed(body,"calendarName",80); ensureInviteCode(c,Instant.now());
            } else {
                rotateInviteCodes(); String code=needed(body,"code",64);
                c=store.calendars.values().stream().filter(calendar->code.equals(calendar.inviteCode)).findFirst().orElse(null);
                require(c!=null,"초대 코드가 만료되었거나 올바르지 않습니다. 최신 코드를 확인해 주세요.");
            }
            Member existing=c.members.values().stream().filter(m->m.name().equals(name)).findFirst().orElse(null);
            if(path.equals("/api/login") || (path.equals("/api/join")&&existing!=null)) {
                require(existing!=null,"등록된 이름을 확인해 주세요. 처음이라면 참여 신청을 해 주세요.");
                if(existing.admin()) {
                    require(!path.equals("/api/join"),"관리자는 관리자로 로그인을 선택하고 비밀번호로 접속해 주세요.");
                    require(!password.isBlank(),"관리자로 로그인을 선택하고 관리자 비밀번호를 입력해 주세요.");
                    require(MessageDigest.isEqual(hash(password,existing.salt()).getBytes(StandardCharsets.UTF_8),existing.hash().getBytes(StandardCharsets.UTF_8)),"관리자 이름 또는 비밀번호를 확인해 주세요.");
                }
                if(!existing.admin()){try{Features.verifyPin(c,existing,field(body,"pin",6),Instant.now());}catch(Exception e){save();throw e;}save();}
                require(approved(existing)||path.equals("/api/join"),"관리자 승인 대기 중입니다. 승인 후 로그인해 주세요."); member=existing;
            } else {
                require(existing==null,"이미 사용 중인 이름입니다. 로그인하거나 다른 이름을 입력해 주세요.");
                require(c.members.size()<100,"참여자는 관리자를 포함해 최대 100명입니다.");
                String pin=path.equals("/api/create")?"":needed(body,"pin",6);if(!path.equals("/api/create"))Features.pinFormat(pin);
                String salt=id(); member=new Member(id(),name,salt,hash(path.equals("/api/create")?password:pin,salt),path.equals("/api/create"),path.equals("/api/create")?"APPROVED":"PENDING",false);
                c.members.put(member.id(),member); store.calendars.put(c.id,c); save();
            }
            if(path.equals("/api/join")&&!approved(member)) {
                sessions.remove(token(x)); x.getResponseHeaders().add("Set-Cookie","session=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0"+Hosting.cookieSecurity(Hosting.SETTINGS));
                reply(x,200,Map.of("ok",true,"pending",true,"alreadyPending",existing!=null)); return;
            }
            login(x,c,member); reply(x,200,Map.of("ok",true,"rejoined",path.equals("/api/join")&&existing!=null)); return;
        }
        Session session=sessions.get(token(x));
        if(session==null || session.expires().isBefore(Instant.now())) { reply(x,401,Map.of("error","로그인이 필요합니다.")); return; }
        Calendar c=Planning.resolve(session.calendar());if(c==null){sessions.remove(token(x));reply(x,401,Map.of("error","체험 시간이 만료되었습니다. 다시 시작해 주세요."));return;} Member me=c.members.get(session.member());
        if(!approved(me)) { sessions.remove(token(x)); reply(x,403,Map.of("error","이 캘린더의 승인된 관계자만 접근할 수 있습니다.")); return; }
        if(!me.admin()&&me.hash().isBlank()){reply(x,401,Map.of("error","개인 PIN을 등록한 뒤 다시 입장해 주세요."));return;}
        Planning.current.set(c);
        final String requestPeer=path.equals("/api/chat/thread")?field(body,"peerId",64):"";
        if(!Planning.isDemo(c)&&writesCalendar(path,post,body)&&(!path.equals("/api/chat/thread")||c.chatMessages.stream().anyMatch(m->m.recipient().equals(me.id())&&!m.read()&&m.sender().equals(requestPeer))))calendarWrite.set(new CalendarWrite(c));
        if(Planning.isDemo(c)&&!Planning.DEMO_PATHS.contains(path)){reply(x,403,Map.of("error","실제 계정·자동 저장 보고서·백업 관리 기능은 체험 모드에서 사용할 수 없습니다."));return;}
        if(Planning.handle(x,c,me,path,post,body))return;
        if(Operations.handle(x,c,me,path,post,body))return;
        if(Features.handle(x,c,me,path,post,body))return;
        generateReport(c);
        if(post && (path.equals("/api/presence") || path.equals("/api/leave"))) {
            String tabId = needed(body,"tabId",64);
            require(tabId.matches("[a-zA-Z0-9-]{1,64}"),"탭 식별자가 올바르지 않습니다.");
            String key = token(x) + ":" + tabId;
            if(path.equals("/api/leave")) presence.remove(key);
            else presence.put(key,new Presence(token(x),Instant.now()));
            reply(x,200,Map.of("onlineMembers",visibleOnlineMembers(c,me))); return;
        }
        if(path.equals("/api/chat") && !post) {
            Set<String> online=new HashSet<>();for(Object item:onlineMembers(c))online.add((String)((Map<?,?>)item).get("id"));
            List<Object> peers=new ArrayList<>();
            for(Member peer:c.members.values())if(approved(peer)&&!peer.id().equals(me.id())) {
                List<ChatMessage> thread=c.chatMessages.stream().filter(m->inThread(m,me.id(),peer.id())).toList();
                ChatMessage last=thread.isEmpty()?null:thread.get(thread.size()-1);
                ContactNote contact=c.contacts.getOrDefault(me.id(),Map.of()).getOrDefault(peer.id(),new ContactNote("",""));
                Map<String,Object> item=new LinkedHashMap<>(Map.of("id",peer.id(),"name",peer.name(),"admin",peer.admin(),"online",online.contains(peer.id()),
                    "unread",thread.stream().filter(m->m.recipient().equals(me.id())&&!m.read()).count(),
                    "lastMessage",last==null?"":last.body().substring(0,Math.min(60,last.body().length())),"lastAt",last==null?"":last.createdAt()));
                item.put("away",Planning.away(c,peer.id(),LocalDate.now(ZONE)));item.put("alias",contact.alias());item.put("memo",contact.memo());peers.add(item);
            }
            reply(x,200,Map.of("peers",peers));return;
        }
        if(post && path.equals("/api/contact")) {
            String peerId=needed(body,"peerId",64);Member peer=c.members.get(peerId);
            require(approved(peer)&&!peerId.equals(me.id()),"같은 캘린더의 승인된 다른 관계자를 선택해 주세요.");
            String alias=field(body,"alias",40),memo=field(body,"memo",1000);
            c.contacts.computeIfAbsent(me.id(),key->new HashMap<>()).put(peerId,new ContactNote(alias,memo));
            save();reply(x,200,Map.of("ok",true));return;
        }
        if(post && Set.of("/api/chat/thread","/api/chat/send").contains(path)) {
            String peerId=needed(body,"peerId",64);Member peer=c.members.get(peerId);
            require(approved(peer)&&!peerId.equals(me.id()),"같은 캘린더의 승인된 다른 관계자를 선택해 주세요.");
            if(path.equals("/api/chat/send")) {
                Planning.mayContact(c,peer);
                String content=needed(body,"message",2000), clientId=needed(body,"clientId",64);
                ChatMessage duplicate=c.chatMessages.stream().filter(m->m.sender().equals(me.id())&&m.clientId().equals(clientId)).findFirst().orElse(null);
                if(duplicate!=null){require(duplicate.recipient().equals(peerId)&&duplicate.body().equals(content),"메시지 요청을 다시 확인해 주세요.");reply(x,200,chatData(duplicate));return;}
                require(c.chatMessages.size()<20000,"대화 저장 한도에 도달했습니다. 관리자에게 문의해 주세요.");
                ChatMessage message=new ChatMessage(id(),me.id(),peerId,content,Instant.now().toString(),clientId,false);
                c.chatMessages.add(message);save();reply(x,200,chatData(message));return;
            }
            String before=field(body,"before",64);
            List<ChatMessage> thread=c.chatMessages.stream().filter(m->inThread(m,me.id(),peerId)).toList();
            int end=thread.size();
            if(!before.isBlank()){end=-1;for(int i=0;i<thread.size();i++)if(thread.get(i).id().equals(before)){end=i;break;}require(end>=0,"이전 대화를 찾을 수 없습니다.");}
            int start=Math.max(0,end-100);
            if(flag(body,"markRead",false)) {
                boolean changed=false;
                for(int i=0;i<c.chatMessages.size();i++){
                    ChatMessage m=c.chatMessages.get(i);
                    if(m.sender().equals(peerId)&&m.recipient().equals(me.id())&&!m.read()){
                        c.chatMessages.set(i,new ChatMessage(m.id(),m.sender(),m.recipient(),m.body(),m.createdAt(),m.clientId(),true));changed=true;
                    }
                }
                if(changed)save();
                thread=c.chatMessages.stream().filter(m->inThread(m,me.id(),peerId)).toList();
            }
            reply(x,200,Map.of("messages",thread.subList(start,end).stream().map(Main::chatData).toList(),"hasMore",start>0));return;
        }
        if(path.equals("/api/report/saved")&&!post){
            String query=x.getRequestURI().getRawQuery(),selected="";
            if(query!=null){require(query.startsWith("month=")&&!query.contains("&"),"보고할 월을 확인해 주세요.");selected=URLDecoder.decode(query.substring(6),StandardCharsets.UTF_8);}
            Path file=selectedSavedPdf(c,me,DATA,selected);sendPdf(x,Files.readAllBytes(file),file.getFileName().toString().replace(".pdf","_일정표_자동보고.pdf"));
            recordReportDownload(c,me,file.getFileName().toString().substring(0,7));save();return;
        }
        if(path.equals("/api/report/excel")&&post){
            require(me.admin(),"관리자만 일정표 엑셀을 저장할 수 있습니다.");
            YearMonth target=YearMonth.parse(needed(body,"month",7));
            byte[] excel=ExcelReport.generate(c,me,target,flag(body,"includeOther",false));
            x.getResponseHeaders().set("Content-Disposition","attachment; filename=\"schedule-"+target+".xlsx\"; filename*=UTF-8''"+URLEncoder.encode(target+"_일정표.xlsx",StandardCharsets.UTF_8).replace("+","%20"));
            send(x,200,"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",excel);return;
        }
        if(path.equals("/api/report/pdf")&&post){
            require(me.admin(),"관리자만 일정표 보고 PDF를 저장할 수 있습니다.");
            YearMonth month=YearMonth.parse(needed(body,"month",7));boolean includeOther=flag(body,"includeOther",false);
            Map<String,String> holidays=new LinkedHashMap<>();
            if(body.get("holidays") instanceof Map<?,?> values){require(values.size()<=366,"공휴일 정보가 너무 많습니다.");for(var entry:values.entrySet()){
                require(entry.getKey() instanceof String&&entry.getValue() instanceof String,"공휴일 정보를 확인해 주세요.");String key=(String)entry.getKey(),label=(String)entry.getValue();
                require(key.length()==10&&label.length()<=50,"공휴일 정보를 확인해 주세요.");LocalDate.parse(key);holidays.put(key,label);
            }}
            byte[] pdf=generatePdf(pdfReportData(c,me,month,includeOther,holidays));
            String filename=month+"_일정표_보고.pdf";
            x.getResponseHeaders().set("Content-Disposition","attachment; filename=\"schedule-"+month+".pdf\"; filename*=UTF-8''"+URLEncoder.encode(filename,StandardCharsets.UTF_8).replace("+","%20"));
            send(x,200,"application/pdf",pdf);return;
        }
        if(path.equals("/api/unit-search")&&post){reply(x,200,unitSearch(c,me,body));return;}
        if(path.equals("/api/state") && !post) {
            rotateInviteCodes();
            var events=new ArrayList<Object>();
            for(Event e:c.events.values())events.add(eventData(c,me,e));
            Map<String,Object> result=new LinkedHashMap<>(Map.of("calendarName",c.name,"code",c.inviteCode,"notice",c.notice,"deadline",c.deadline,"closed",closed(c),"reportReady",!c.report.isEmpty(),"memberCount",c.members.values().stream().filter(Main::approved).count(),"me",Map.of("id",me.id(),"name",me.name(),"admin",me.admin(),"canPostNotice",canPostNotice(me)),"events",events,"onlineMembers",visibleOnlineMembers(c,me))); if(me.admin()){result.put("autoPdf",autoPdfStatus(c,DATA));result.put("reportReminder",reportReminderData(c,me,LocalDate.now(ZONE),DATA));} result.put("inviteCodeExpiresAt",c.inviteCodeExpiresAt); result.put("unitRoster",c.unitRoster);result.put("confirmedReports",Features.reportData(c,me));result.put("changeRequestCount",c.changeRequests.values().stream().filter(r->r.status().equals("PENDING")&&(me.admin()||r.requester().equals(me.id()))).count());result.put("ranges",rangeData(c)); result.put("notices",noticeData(c,me)); result.put("settings",Map.of("unitName",c.unitName==null?"":c.unitName,"date",c.selectedDate==null?"":c.selectedDate,"endDate",c.selectedEndDate==null?"":c.selectedEndDate,"rangeId",c.selectedRangeId==null?"":c.selectedRangeId));
            result.put("calendarId",c.id);result.put("demo",Planning.isDemo(c));result.put("adminAvailability",Planning.admins(c,me));result.put("operations",Operations.summary(c,me));result.put("pendingMembers",me.admin()?c.members.values().stream().filter(m->!approved(m)).map(m->Map.of("id",m.id(),"name",m.name(),"pinSet",!m.hash().isBlank())).toList():List.of()); result.put("managedMembers",me.admin()?c.members.values().stream().filter(m->approved(m)&&!m.admin()).map(m->Map.of("id",m.id(),"name",displayName(c,me,m.id(),m.name()),"noticeWriter",m.noticeWriter(),"accountName",m.name(),"pinSet",!m.hash().isBlank())).toList():List.of()); reply(x,200,result); return;
        }
        if(path.equals("/api/logout") && post) { sessions.remove(token(x)); presence.values().removeIf(p -> p.token().equals(token(x))); x.getResponseHeaders().add("Set-Cookie","session=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0"+Hosting.cookieSecurity(Hosting.SETTINGS)); reply(x,200,Map.of("ok",true)); return; }
        if(path.equals("/api/notice/delete") && post) {
            require(canPostNotice(me),"지정된 공지 작성자만 공지를 삭제할 수 있습니다.");
            String noticeId=needed(body,"id",64), version=needed(body,"version",128);
            Notice target=c.notices.stream().filter(n->n.id().equals(noticeId)).findFirst().orElse(null);
            require(target!=null,"공지를 찾을 수 없습니다. 새로고침해 주세요.");
            require(noticeVersion(target).equals(version),"다른 작성자가 공지를 수정했습니다. 새로고침 후 다시 확인해 주세요.");
            c.notices.remove(target);
            c.notice=c.notices.isEmpty()?"":c.notices.get(0).body();
            save();
        } else if(path.equals("/api/notice/edit") && post) {
            require(canPostNotice(me),"지정된 공지 작성자만 공지를 수정할 수 있습니다.");
            String noticeId=needed(body,"id",64), content=needed(body,"notice",2000), version=needed(body,"version",128);
            int index=-1; for(int i=0;i<c.notices.size();i++)if(c.notices.get(i).id().equals(noticeId)){index=i;break;}
            require(index>=0,"공지를 찾을 수 없습니다. 새로고침해 주세요."); Notice old=c.notices.get(index);
            require(noticeVersion(old).equals(version),"다른 작성자가 공지를 수정했습니다. 새로고침 후 다시 확인해 주세요.");
            boolean urgent=flag(body,"urgent",old.urgent());
            if(!old.body().equals(content) || old.urgent()!=urgent) {
                String now=Instant.now().toString(); List<NoticeRevision> revisions=new ArrayList<>(old.revisions()==null?List.of():old.revisions());
                revisions.add(0,new NoticeRevision(old.body(),me.name(),now,old.urgent(),me.id()));
                c.notices.set(index,new Notice(old.id(),old.authorId(),old.authorName(),content,old.createdAt(),now,me.name(),revisions,urgent,me.id()));
                if(index==0)c.notice=content; save();
            }
        } else if(path.equals("/api/notice") && post) {
            require(canPostNotice(me),"지정된 공지 작성자만 공지를 등록·수정할 수 있습니다.");
            publishNotice(c,me,needed(body,"notice",2000),flag(body,"urgent",false)); save();
        } else if(path.equals("/api/member-permissions") && post) {
            require(me.admin(),"관리자만 공지 작성자를 지정할 수 있습니다.");
            Member target=c.members.get(needed(body,"id",64)); require(approved(target) && !target.admin(),"승인된 일반 관계자를 선택해 주세요.");
            require(body.get("noticeWriter") instanceof Boolean,"공지 작성 권한을 확인해 주세요.");
            c.members.put(target.id(),new Member(target.id(),target.name(),target.salt(),target.hash(),false,target.status(),(Boolean)body.get("noticeWriter"))); save();
        } else if(path.equals("/api/member-approval") && post) {
            require(me.admin(),"관리자만 참여 신청을 승인할 수 있습니다.");
            Member applicant=c.members.get(needed(body,"id",64)); require(applicant!=null && !approved(applicant),"승인 대기 중인 신청을 찾을 수 없습니다.");
            String action=needed(body,"action",16); require(Set.of("approve","reject").contains(action),"처리 방법을 확인해 주세요.");
            if(action.equals("approve")) c.members.put(applicant.id(),new Member(applicant.id(),applicant.name(),applicant.salt(),applicant.hash(),false,"APPROVED",false));
            else c.members.remove(applicant.id());
            save();
        } else if(path.equals("/api/calendar-settings") && post) {
            require(me.admin(),"관리자만 캘린더 설정을 저장할 수 있습니다.");
            String unit=needed(body,"unitName",80), date=needed(body,"date",10), endDate=needed(body,"endDate",10), selectedCode=needed(body,"selectedRangeCode",8).toUpperCase(Locale.ROOT);
            require(!LocalDate.parse(endDate).isBefore(LocalDate.parse(date)),"종료 날짜는 시작 날짜와 같거나 이후여야 합니다.");
            List<ShootingRange> next=parseRanges(c,body);
            ShootingRange selected=next.stream().filter(r->r.code().equals(selectedCode)).findFirst().orElse(null);
            require(selected!=null,"사격장을 선택하세요.");
            c.unitName=unit; c.selectedDate=date; c.selectedEndDate=endDate; c.selectedRangeId=selected.id(); c.ranges=next;
            c.report="";save();generateReport(c);
        } else if(path.equals("/api/ranges") && post) {
            require(me.admin(),"관리자만 사격장을 설정할 수 있습니다.");
            List<ShootingRange> next=parseRanges(c,body);
            c.ranges=next; c.report=""; save(); generateReport(c);
        } else if(path.equals("/api/settings") && post) {
            require(me.admin(),"관리자만 공지와 마감을 설정할 수 있습니다.");
            String deadline=field(body,"deadline",32);
            if(!deadline.isEmpty()) LocalDateTime.parse(deadline);
            if(body.containsKey("calendarName")) c.name=needed(body,"calendarName",80);
            if(body.containsKey("notice")) { String content=field(body,"notice",2000); if(!content.equals(c.notice)) publishNotice(c,me,content,false); } c.deadline=deadline; c.report=""; save(); generateReport(c);
        } else if(path.equals("/api/event") && post) {
            CreationReceipt receipt=creationReceipt(c,me,body);if(receipt!=null){reply(x,200,receipt.result());return;}
            require(!closed(c),"입력이 마감되었습니다. 관리자에게 문의해 주세요.");
            String eventId=field(body,"id",64); Event old=c.events.get(eventId);
            require(eventId.isEmpty() || old!=null,"일정을 찾을 수 없습니다.");
            require(old==null || old.owner().equals(me.id()),"본인의 일정만 수정할 수 있습니다.");
            String category=body.containsKey("category") ? needed(body,"category",16) : old==null ? "SHOOTING" : eventCategory(old);
            require(Set.of("SHOOTING","OTHER").contains(category),"일정 종류를 확인해 주세요.");
            String unitName=body.containsKey("unitName")?field(body,"unitName",80):old==null?(c.unitName==null?"":c.unitName):eventUnit(old);
            if(category.equals("OTHER"))unitName="";
            if(category.equals("SHOOTING")&&old==null&&(body.containsKey("startDate")||body.containsKey("endDate")))require(!unitName.isBlank(),"부대명을 입력해 주세요.");
            String start,end;boolean allDay=false;
            if(body.containsKey("startDate")||body.containsKey("endDate")) {
                LocalDate first=LocalDate.parse(needed(body,"startDate",10)),last=LocalDate.parse(needed(body,"endDate",10));
                require(!last.isBefore(first),"종료 날짜는 시작 날짜와 같거나 이후여야 합니다.");
                boolean useTimes=flag(body,"useTimes",false);
                require(!useTimes||category.equals("OTHER"),"시간 설정은 회의·기타 일정에서만 가능합니다.");
                if(useTimes){
                    start=first.atTime(LocalTime.parse(needed(body,"startTime",5))).toString();
                    end=last.atTime(LocalTime.parse(needed(body,"endTime",5))).toString();
                } else if(old!=null&&!old.allDay()&&eventCategory(old).equals("SHOOTING")&&category.equals("SHOOTING")) {
                    start=first.atTime(LocalDateTime.parse(old.start()).toLocalTime()).toString();
                    end=last.atTime(LocalDateTime.parse(old.end()).toLocalTime()).toString();
                } else {
                    allDay=true;start=first.atStartOfDay().toString();end=last.plusDays(1).atStartOfDay().toString();
                }
            } else {
                start=LocalDateTime.parse(needed(body,"start",32)).toString();end=LocalDateTime.parse(needed(body,"end",32)).toString();
            }
            require(LocalDateTime.parse(end).isAfter(LocalDateTime.parse(start)),"종료 시간은 시작 시간 이후여야 합니다.");
            String rangeId=body.containsKey("rangeId") ? field(body,"rangeId",64) : old==null || old.rangeId()==null ? "" : old.rangeId();
            if(category.equals("OTHER")) rangeId="";
            else {
                require(!rangeId.isEmpty(),"사격장을 선택해 주세요. 등록된 사격장이 없다면 관리자에게 문의해 주세요.");
                if(!rangeId.isEmpty()) { String selected=rangeId; require(c.ranges.stream().anyMatch(r->r.id().equals(selected)),"선택한 사격장을 찾을 수 없습니다. 다시 선택해 주세요."); }
            }
            if(eventId.isEmpty())eventId=id();
            if(old!=null)Features.checkVersion(old,needed(body,"version",64));
            String phase=body.containsKey("phase")?needed(body,"phase",20):old==null?"COORDINATING":Operations.phase(old);require(Operations.PHASES.contains(phase),"일정 상태를 확인해 주세요.");
            Event candidate=new Event(eventId,me.id(),needed(body,"title",100),start,end,category.equals("SHOOTING")?"":field(body,"location",100),field(body,"memo",2000),category,rangeId,allDay,unitName,phase);
            Map<String,Object> result=persistEvent(c,me,old,candidate,body);reply(x,200,result);return;
        } else if(path.equals("/api/delete") && post) {
            require(!closed(c),"입력이 마감되었습니다."); Event old=c.events.get(needed(body,"id",64));
            require(canDeleteEvent(me,old),"관리자 또는 일정 작성자만 삭제할 수 있습니다.");Features.checkVersion(old,needed(body,"version",64));
            Map<String,Object> result=Features.mutate(c,me,"DELETE",old,null,flag(body,"requestChange",false),field(body,"reason",1000));save();reply(x,200,result);return;
        } else if(path.equals("/api/report") && !post) {
            require(me.admin(),"보고서는 관리자만 내려받을 수 있습니다.");
            x.getResponseHeaders().set("Content-Disposition","attachment; filename=calendar-report.csv");
            send(x,200,"text/csv; charset=utf-8",csv(c,me).getBytes(StandardCharsets.UTF_8)); return;
        } else { reply(x,404,Map.of("error","요청을 찾을 수 없습니다.")); return; }
        reply(x,200,Map.of("ok",true));
    }
    static List<ShootingRange> parseRanges(Calendar c,Map<String,Object> body) {
            require(body.get("ranges") instanceof List<?>,"사격장 목록을 확인해 주세요.");
            List<?> input=(List<?>)body.get("ranges"); require(input.size()<=20,"사격장은 최대 20곳까지 등록할 수 있습니다.");
            List<ShootingRange> next=new ArrayList<>(); Set<String> codes=new HashSet<>(), ids=new HashSet<>();
            for(Object value:input) {
                require(value instanceof Map<?,?>,"사격장 항목을 확인해 주세요.");
                @SuppressWarnings("unchecked") Map<String,Object> row=(Map<String,Object>)value;
                String rangeId=field(row,"id",64), code=needed(row,"code",8).toUpperCase(Locale.ROOT), name=needed(row,"name",60);
                require(codes.add(code),"사격장 코드는 중복될 수 없습니다: "+code);
                if(rangeId.isEmpty()) rangeId=id();
                else { String existingId=rangeId; require(c.ranges.stream().anyMatch(r->r.id().equals(existingId)),"사격장 목록이 변경되었습니다. 새로고침해 주세요."); }
                require(ids.add(rangeId),"사격장 항목이 중복되었습니다."); next.add(new ShootingRange(rangeId,code,name));
            }
            for(Event e:c.events.values()) require(e.rangeId()==null || e.rangeId().isEmpty() || ids.contains(e.rangeId()),"일정에 사용 중인 사격장은 삭제할 수 없습니다. 해당 일정을 먼저 변경해 주세요.");
        return next;
    }
    static String cell(String s) { if(s.matches("(?s)^[\\s]*[=+@-].*"))s="'"+s; return "\""+s.replace("\"","\"\"")+"\""; }
    static String csv(Calendar c) { return csv(c,null); }
    static String csv(Calendar c,Member viewer) {
        StringBuilder b=new StringBuilder("\uFEFF캘린더,작성자,일정,시작(한국시간),종료(한국시간),장소,메모,일정 종류,사격장 코드,사격장 이름,부대,일정 상태\r\n");
        c.events.values().stream().sorted(Comparator.comparing(Event::start)).forEach(e->{
            ShootingRange range=rangeFor(c,e);
            b.append(String.join(",",List.of(c.name,displayName(c,viewer,e.owner(),c.members.get(e.owner()).name()),e.title(),e.allDay()?e.start().substring(0,10):e.start(),e.allDay()?eventEndDate(e):e.end(),eventCategory(e).equals("SHOOTING")&&range!=null?range.name():e.location(),e.memo(),eventCategory(e).equals("OTHER")?"회의·기타":"사격",range==null?"":range.code(),range==null?"":range.name(),eventUnit(e),Operations.phaseLabel(e)).stream().map(Main::cell).toList())).append("\r\n");
        }); return b.toString();
    }
    static void generateReport(Calendar c) throws Exception {
        if(closed(c) && c.report.isEmpty()) { String file=c.id+"-"+c.deadline.replace(":","-")+".csv"; Files.writeString(DATA.resolve("reports").resolve(file),csv(c),StandardCharsets.UTF_8); c.report=file; save(); }
    }
    public static void main(String[] args) throws Exception {
        Files.createDirectories(DATA.resolve("reports"));Backups.privatePath(DATA,true);Hosting.DataLock dataLock=new Hosting.DataLock(DATA); Path db=DATA.resolve("store.bin");
        if(Files.exists(db))try(var in=new ObjectInputStream(Files.newInputStream(db))){store=(Store)in.readObject();} else store=new Store();
        boolean migrated=false;if((Hosting.SETTINGS.production()||System.getenv().containsKey("CALENDAR_BOOTSTRAP_NAME"))&&store.calendars.isEmpty()){Hosting.bootstrap(store,System.getenv());migrated=true;}
        for(Calendar c:store.calendars.values()) {
            migrated=Features.initialize(c)||migrated;
            if(c.autoPdfNextSourceMonth==null){c.autoPdfNextSourceMonth=YearMonth.now(ZONE).toString();migrated=true;}
            if(c.autoPdfStartedSourceMonth==null){c.autoPdfStartedSourceMonth=c.autoPdfNextSourceMonth;migrated=true;}
            if(c.autoPdfDownloads==null){c.autoPdfDownloads=new HashMap<>();migrated=true;}
            if(c.selectedEndDate==null){c.selectedEndDate=c.selectedDate==null?"":c.selectedDate;migrated=true;}
            if(c.contacts==null){c.contacts=new HashMap<>();migrated=true;}
            if(c.chatMessages==null){c.chatMessages=new ArrayList<>();migrated=true;}
            if(c.ranges==null) { c.ranges=defaultRanges(); migrated=true; }
            if(c.notices==null) {
                c.notices=new ArrayList<>();
                if(!c.notice.isBlank()) c.notices.add(new Notice(id(),"","기존 공지",c.notice,"","","",new ArrayList<>(),false,""));
                migrated=true;
            }
        }
        if(migrated)save();
        rotateInviteCodes();
        var server=HttpServer.create(new InetSocketAddress(Hosting.SETTINGS.bind(),Hosting.SETTINGS.port()),0);
        server.createContext("/healthz",x->{if(!x.getRequestMethod().equals("GET")||!x.getRequestURI().getPath().equals("/healthz")){send(x,404,"text/plain",new byte[0]);return;}reply(x,Files.isWritable(DATA)?200:503,Map.of("status",Files.isWritable(DATA)?"ok":"unavailable"));});
        server.createContext("/",x->{try{
            if(x.getRequestURI().getPath().startsWith("/api/")){api(x);return;}
            String file=switch(x.getRequestURI().getPath()){case "/", "/notices", "/chat"->"index.html";case "/i18n.js"->"i18n.js";case "/app.js"->"app.js";case "/dates.js"->"dates.js";case "/chat.js"->"chat.js";case "/features.js"->"features.js";case "/clock.js"->"clock.js";case "/operations.js"->"operations.js";case "/planning.js"->"planning.js";case "/style.css"->"style.css";case "/theme.css"->"theme.css";case "/fonts/PretendardVariable.woff2"->"fonts/PretendardVariable.woff2";default->null;};
            if(file==null){send(x,404,"text/plain",new byte[0]);return;}
            send(x,200,file.endsWith(".woff2")?"font/woff2":file.endsWith(".js")?"text/javascript; charset=utf-8":file.endsWith(".css")?"text/css; charset=utf-8":"text/html; charset=utf-8",Files.readAllBytes(Path.of("public",file)));
        }catch(java.time.DateTimeException e){reply(x,400,Map.of("error","날짜와 시간을 확인해 주세요."));}catch(IllegalArgumentException e){reply(x,400,Map.of("error",e.getMessage()==null?"입력값을 확인해 주세요.":e.getMessage()));}catch(Exception e){e.printStackTrace();reply(x,500,Map.of("error","처리에 실패했습니다. 서버 로그를 확인해 주세요."));}});
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());Runtime.getRuntime().addShutdownHook(new Thread(()->{server.stop(3);try{dataLock.close();}catch(IOException ignored){}}));server.start();
        Executors.newSingleThreadScheduledExecutor().scheduleAtFixedRate(()->{synchronized(Main.class){try{rotateInviteCodes();for(Calendar c:store.calendars.values())generateReport(c);}catch(Exception e){e.printStackTrace();}}},0,5,TimeUnit.SECONDS);
        Executors.newSingleThreadScheduledExecutor().scheduleWithFixedDelay(()->{synchronized(Main.class){
            for(Calendar c:store.calendars.values())try{Backups.daily(c,DATA,Instant.now());}catch(Exception e){System.err.println("일별 백업 실패: "+c.id);e.printStackTrace();}
            for(Calendar c:store.calendars.values())try{if(runAutoPdfReports(c,LocalDateTime.now(ZONE),DATA))save();}catch(Exception e){System.err.println("월간 PDF 자동 저장 실패: "+c.id);e.printStackTrace();}
        }},0,60,TimeUnit.SECONDS);
        System.out.println("공유 캘린더: "+(Hosting.SETTINGS.production()?String.join(", ",Hosting.SETTINGS.origins()):"http://localhost:"+server.getAddress().getPort()));
    }
}
