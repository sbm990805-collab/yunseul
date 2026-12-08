import com.sun.net.httpserver.HttpExchange;
import java.io.Serializable;
import java.time.*;
import java.util.*;

/** 중복 조율, 개인 알림, 부대 작성 완료 및 승인된 담당자 인계. */
final class Operations {
    record Alert(String id,String recipient,String actor,String kind,String eventId,String title,String at,boolean read) implements Serializable {}
    record Submission(String month,String unit,String by,String at,String fingerprint,boolean noSchedule) implements Serializable {}
    record Handover(String id,String creator,String source,String target,String unit,String month,Map<String,String> versions,String reason,String status,String at,String updatedAt) implements Serializable {}
    static final Set<String> PHASES=Set.of("COORDINATING","CONFIRMED","CANCELLED");
    static boolean initialize(Main.Calendar c){boolean changed=false;if(c.alerts==null){c.alerts=new ArrayList<>();changed=true;}if(c.submissions==null){c.submissions=new LinkedHashMap<>();changed=true;}if(c.handovers==null){c.handovers=new LinkedHashMap<>();changed=true;}return changed;}
    static String phase(Main.Event e){return e.phase()==null?"COORDINATING":e.phase();}
    static boolean active(Main.Event e){return !phase(e).equals("CANCELLED");}
    static String phaseLabel(Main.Event e){return switch(phase(e)){case "CONFIRMED"->"확정";case "CANCELLED"->"취소";default->"조율 중";};}
    static Main.Event owner(Main.Event e,String owner){return new Main.Event(e.id(),owner,e.title(),e.start(),e.end(),e.location(),e.memo(),e.category(),e.rangeId(),e.allDay(),e.unitName(),phase(e));}
    static String name(Main.Calendar c,Main.Member viewer,String id){return Main.displayName(c,viewer,id,"이전 담당자");}
    static YearMonth month(Map<String,Object> body){YearMonth month=YearMonth.parse(Main.needed(body,"month",7));Main.require(month.getYear()>=1900&&month.getYear()<=2200,"조회할 연도를 확인해 주세요.");return month;}
    static void notify(Main.Calendar c,String recipient,String actor,String kind,String eventId,String title){
        if(recipient.equals(actor)||!Main.approved(c.members.get(recipient))||Planning.away(c,recipient,LocalDate.now(Main.ZONE)))return;
        c.alerts.add(0,new Alert(Main.id(),recipient,actor,kind,eventId,title,Instant.now().toString(),false));
        // 이미 읽은 오래된 알림만 정리한다. 읽지 않은 알림은 삭제하지 않는다.
        int read=0;for(var it=c.alerts.listIterator();it.hasNext();){Alert alert=it.next();if(alert.recipient().equals(recipient)&&alert.read()&&++read>500)it.remove();}
    }
    static String submissionKey(String month,String unit){return month+":"+Features.eventUnitKey(unit);}
    static List<Main.Event> unitEvents(Main.Calendar c,String unit,YearMonth month){return c.events.values().stream().filter(e->Main.eventCategory(e).equals("SHOOTING")&&Features.eventUnitKey(Main.eventUnit(e)).equals(Features.eventUnitKey(unit))&&Features.overlaps(e,month)).sorted(Comparator.comparing(Main.Event::id)).toList();}
    static String fingerprint(Main.Calendar c,String unit,YearMonth month){return Features.digest(unitEvents(c,unit,month).stream().map(Features::version).collect(java.util.stream.Collectors.joining("\n")).getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    static void invalidateSubmissions(Main.Calendar c,Main.Member actor,Main.Event before,Main.Event after){
        for(Submission entry:new ArrayList<>(c.submissions.values())){
            YearMonth month=YearMonth.parse(entry.month());boolean relevant=(before!=null&&Features.overlaps(before,month)&&Features.eventUnitKey(Main.eventUnit(before)).equals(Features.eventUnitKey(entry.unit())))||(after!=null&&Features.overlaps(after,month)&&Features.eventUnitKey(Main.eventUnit(after)).equals(Features.eventUnitKey(entry.unit())));
            if(relevant&&!entry.fingerprint().equals(fingerprint(c,entry.unit(),month))){c.submissions.remove(submissionKey(entry.month(),entry.unit()));notify(c,entry.by(),actor.id(),"SUBMISSION_INVALIDATED","",entry.month()+" "+entry.unit()+" 일정 변경으로 작성 완료가 해제되었습니다.");}
        }
    }
    static void onAudit(Main.Calendar c,Main.Member actor,String action,Main.Event before,Main.Event after,String reason){
        initialize(c);
        if(Set.of("CREATE","UPDATE","DELETE","RESTORE","HANDOVER").contains(action)){
            Main.Event event=after!=null?after:before;invalidateSubmissions(c,actor,before,after);
            String verb=switch(action){case "CREATE"->"일정 등록";case "DELETE"->"일정 삭제";case "RESTORE"->"일정 복구";case "HANDOVER"->"담당자 인계";default->"일정 변경";};
            for(Main.Member member:c.members.values())if(Main.approved(member))notify(c,member.id(),actor.id(),action,event.id(),verb+": "+event.title());
        }else if(action.equals("BACKUP_RESTORED")){
            for(Main.Member member:c.members.values())if(Main.approved(member))notify(c,member.id(),actor.id(),action,"","백업 복원으로 일정이 변경되었습니다. 일정표를 확인해 주세요.");
        }else if(action.equals("ROSTER_UPDATED")){
            c.submissions.entrySet().removeIf(entry->c.unitRoster.stream().noneMatch(unit->Features.eventUnitKey(unit).equals(Features.eventUnitKey(entry.getValue().unit()))));
        }else if(action.startsWith("REQUEST_")&&!Set.of("REQUEST_APPROVED","REQUEST_REJECTED").contains(action)){
            for(Main.Member member:c.members.values())if(member.admin())notify(c,member.id(),actor.id(),"CHANGE_REQUEST",before!=null?before.id():after==null?"":after.id(),"일정 변경 승인 요청이 도착했습니다.");
        }else if(Set.of("REQUEST_APPROVED","REQUEST_REJECTED").contains(action)){
            String requestId=reason.split(" · ",2)[0];Features.Request request=c.changeRequests.get(requestId);
            if(request!=null)notify(c,request.requester(),actor.id(),action,request.before()!=null?request.before().id():request.after()==null?"":request.after().id(),action.equals("REQUEST_APPROVED")?"일정 변경 요청이 승인되었습니다.":"일정 변경 요청이 거절되었습니다.");
        }
    }
    static Map<String,Object> summary(Main.Calendar c,Main.Member me){return Map.of("unread",c.alerts.stream().filter(a->a.recipient().equals(me.id())&&!a.read()).count(),"handoverPending",c.handovers.values().stream().filter(h->!Set.of("APPROVED","REJECTED","CANCELLED").contains(h.status())&&(me.admin()||h.source().equals(me.id())||h.target().equals(me.id()))).count());}
    static Map<String,Object> alerts(Main.Calendar c,Main.Member me,String before){
        List<Alert> items=c.alerts.stream().filter(a->a.recipient().equals(me.id())).toList();int start=0;if(!before.isBlank()){start=-1;for(int i=0;i<items.size();i++)if(items.get(i).id().equals(before)){start=i+1;break;}Main.require(start>=0,"알림 목록이 변경되었습니다. 다시 열어 주세요.");}
        int end=Math.min(items.size(),start+50);List<Object> rows=new ArrayList<>();for(Alert item:items.subList(start,end))rows.add(Map.of("id",item.id(),"actor",name(c,me,item.actor()),"kind",item.kind(),"eventId",item.eventId(),"title",item.title(),"at",item.at(),"read",item.read()));
        return Map.of("items",rows,"hasMore",end<items.size(),"cursor",end>start?items.get(end-1).id():"","anchor",items.isEmpty()?"":items.get(0).id(),"summary",summary(c,me));
    }
    static void readAlerts(Main.Calendar c,Main.Member me,Map<String,Object> body){
        String anchor=Main.field(body,"anchor",64);Set<String> ids=new HashSet<>();int cutoff=Integer.MAX_VALUE;
        if(!anchor.isBlank()){for(int i=0;i<c.alerts.size();i++)if(c.alerts.get(i).id().equals(anchor)&&c.alerts.get(i).recipient().equals(me.id())){cutoff=i;break;}Main.require(cutoff!=Integer.MAX_VALUE,"알림 목록을 다시 열어 주세요.");}
        else{Main.require(body.get("ids") instanceof List<?>,"읽을 알림을 선택해 주세요.");List<?> input=(List<?>)body.get("ids");Main.require(input.size()<=100,"한 번에 100개까지 선택할 수 있습니다.");for(Object value:input){Main.require(value instanceof String,"알림 항목을 확인해 주세요.");ids.add((String)value);}}
        for(int i=0;i<c.alerts.size();i++){Alert a=c.alerts.get(i);if(a.recipient().equals(me.id())&&!a.read()&&(i>=cutoff||ids.contains(a.id())))c.alerts.set(i,new Alert(a.id(),a.recipient(),a.actor(),a.kind(),a.eventId(),a.title(),a.at(),true));}
    }
    static boolean conflict(Main.Event a,Main.Event b){return !a.id().equals(b.id())&&!a.owner().equals(b.owner())&&active(a)&&active(b)&&Main.eventCategory(a).equals("SHOOTING")&&Main.eventCategory(b).equals("SHOOTING")&&a.start().substring(0,10).compareTo(Main.eventEndDate(b))<=0&&b.start().substring(0,10).compareTo(Main.eventEndDate(a))<=0;}
    static Map<String,Object> conflicts(Main.Calendar c,Main.Member me,YearMonth month){return conflicts(c,me,month,"","","");}
    static Map<String,Object> conflicts(Main.Calendar c,Main.Member me,YearMonth month,String unit,String range,String cursor){
        List<Main.Event> events=c.events.values().stream().filter(e->active(e)&&Main.eventCategory(e).equals("SHOOTING")&&Features.overlaps(e,month)).sorted(Comparator.comparing(Main.Event::start).thenComparing(Main.Event::id)).toList();List<Object> rows=new ArrayList<>();
        boolean found=cursor.isBlank();int total=0,remaining=0;String next="";
        for(int i=0;i<events.size();i++)for(int j=i+1;j<events.size();j++){
            Main.Event a=events.get(i),b=events.get(j);if(b.start().substring(0,10).compareTo(Main.eventEndDate(a))>0)break;if(!conflict(a,b))continue;
            if(!unit.isBlank()&&!Features.eventUnitKey(Main.eventUnit(a)).equals(Features.eventUnitKey(unit))&&!Features.eventUnitKey(Main.eventUnit(b)).equals(Features.eventUnitKey(unit)))continue;
            if(!range.isBlank()&&!Objects.equals(a.rangeId(),range)&&!Objects.equals(b.rangeId(),range))continue;
            String from=Collections.max(List.of(a.start().substring(0,10),b.start().substring(0,10),month.atDay(1).toString())),to=Collections.min(List.of(Main.eventEndDate(a),Main.eventEndDate(b),month.atEndOfMonth().toString()));if(from.compareTo(to)>0)continue;
            total++;String id=a.id()+":"+b.id();if(!found){if(id.equals(cursor))found=true;continue;}remaining++;
            if(rows.size()<100){rows.add(Map.of("id",id,"startDate",from,"endDate",to,"sameRange",Objects.equals(a.rangeId(),b.rangeId()),"first",Main.eventData(c,me,a),"second",Main.eventData(c,me,b)));next=id;}
        }
        Main.require(found,"중복 일정이 변경되었습니다. 조회 버튼으로 다시 확인해 주세요.");return Map.of("items",rows,"month",month.toString(),"total",total,"hasMore",remaining>rows.size(),"cursor",next);
    }
    static Map<String,Object> units(Main.Calendar c,Main.Member me,YearMonth month){
        List<Object> rows=new ArrayList<>();long registered=0,submitted=0;for(String unit:c.unitRoster){List<Main.Event> all=unitEvents(c,unit,month),events=all.stream().filter(Operations::active).toList();if(!events.isEmpty())registered++;
            Submission submission=c.submissions.get(submissionKey(month.toString(),unit));boolean done=submission!=null&&submission.fingerprint().equals(fingerprint(c,unit,month));if(done)submitted++;
            boolean can=me.admin()||all.stream().anyMatch(e->e.owner().equals(me.id()));Map<String,Object> row=new LinkedHashMap<>(Map.of("unit",unit,"count",events.size(),"cancelled",all.size()-events.size(),"events",events.stream().map(e->Main.eventData(c,me,e)).toList(),"submitted",done,"canSubmit",can,"submittedBy",done?name(c,me,submission.by()):"","submittedAt",done?submission.at():"","noSchedule",done&&submission.noSchedule()));rows.add(row);
        }
        long unmapped=c.events.values().stream().filter(e->active(e)&&Main.eventCategory(e).equals("SHOOTING")&&Features.overlaps(e,month)&&c.unitRoster.stream().noneMatch(u->Features.eventUnitKey(u).equals(Features.eventUnitKey(Main.eventUnit(e))))).count();
        return Map.of("month",month.toString(),"units",rows,"total",c.unitRoster.size(),"complete",registered,"submitted",submitted,"missing",c.unitRoster.size()-registered,"unmapped",unmapped);
    }
    static void submitUnit(Main.Calendar c,Main.Member me,Map<String,Object> body){
        YearMonth month=month(body);String unit=Main.needed(body,"unit",80);Main.require(c.unitRoster.stream().anyMatch(u->Features.eventUnitKey(u).equals(Features.eventUnitKey(unit))),"참여 부대 목록에서 부대를 선택해 주세요.");
        List<Main.Event> events=unitEvents(c,unit,month);Main.require(me.admin()||events.stream().anyMatch(e->e.owner().equals(me.id())),"해당 부대의 일정 담당자 또는 관리자만 작성 완료를 표시할 수 있습니다.");
        String key=submissionKey(month.toString(),unit);boolean done=Main.flag(body,"done",true),noSchedule=Main.flag(body,"noSchedule",false);
        Main.require(Main.needed(body,"fingerprint",64).equals(fingerprint(c,unit,month)),"일정이 변경되었습니다. 목록을 다시 확인해 주세요.");
        if(done){Main.require(!events.stream().filter(Operations::active).toList().isEmpty()||noSchedule,"사격 일정이 없다면 ‘사격 없음’을 확인해 주세요.");Main.require(!noSchedule||events.stream().noneMatch(Operations::active),"진행 중인 사격 일정이 있어 ‘사격 없음’으로 제출할 수 없습니다.");c.submissions.put(key,new Submission(month.toString(),unit,me.id(),Instant.now().toString(),fingerprint(c,unit,month),noSchedule));}
        else c.submissions.remove(key);
        Features.audit(c,me,done?"UNIT_SUBMITTED":"UNIT_REOPENED",null,null,month+" "+unit);
        for(Main.Member member:c.members.values())if(member.admin())notify(c,member.id(),me.id(),done?"UNIT_SUBMITTED":"UNIT_REOPENED","",month+" "+unit+(done?" 작성 완료":" 작성 완료 해제"));
    }
    static boolean pending(Handover h){return Set.of("WAITING_TARGET","WAITING_ADMIN").contains(h.status());}
    static List<Main.Event> validateHandover(Main.Calendar c,Handover h){
        Main.require(Main.approved(c.members.get(h.source()))&&Main.approved(c.members.get(h.target())),"인계 대상의 참여 상태를 확인해 주세요.");List<Main.Event> events=new ArrayList<>();
        Set<String> currentIds=new LinkedHashSet<>();for(Main.Event event:handoverEvents(c,h.unit(),YearMonth.parse(h.month())))if(event.owner().equals(h.source()))currentIds.add(event.id());Main.require(currentIds.equals(h.versions().keySet()),"인계 대상 일정이 추가되거나 변경되었습니다. 요청을 취소한 뒤 다시 확인해 주세요.");
        for(var entry:h.versions().entrySet()){Main.Event event=c.events.get(entry.getKey());Features.checkVersion(event,entry.getValue());Main.require(event.owner().equals(h.source()),"현재 담당자가 변경되었습니다.");Main.require(c.changeRequests.values().stream().noneMatch(r->r.status().equals("PENDING")&&(r.before()!=null?r.before().id():r.after().id()).equals(event.id())),"변경 승인 대기 중인 일정을 먼저 처리해 주세요.");events.add(event);}return events;
    }
    static List<Main.Event> handoverEvents(Main.Calendar c,String unit,YearMonth month){return c.events.values().stream().filter(e->Features.eventUnitKey(Main.eventUnit(e)).equals(Features.eventUnitKey(unit))&&Features.overlaps(e,month)).sorted(Comparator.comparing(Main.Event::id)).toList();}
    static Handover createHandover(Main.Calendar c,Main.Member me,Map<String,Object> body){
        Main.require(!Main.closed(c),"일정 입력이 마감되어 인계할 수 없습니다.");YearMonth month=month(body);String source=Main.needed(body,"source",64),target=Main.needed(body,"target",64),unit=Main.needed(body,"unit",80),reason=Main.needed(body,"reason",1000);
        Main.require(me.admin()||source.equals(me.id()),"본인의 담당 일정만 인계 요청할 수 있습니다.");Main.require(!source.equals(target),"후임 담당자를 다른 사람으로 선택해 주세요.");Main.Member from=c.members.get(source),to=c.members.get(target);Main.require(Main.approved(from)&&Main.approved(to),"같은 캘린더의 승인된 담당자를 선택해 주세요.");Main.require(to.admin()||!to.hash().isBlank(),"후임 담당자는 먼저 개인 PIN을 등록해야 합니다.");
        Map<String,String> versions=new LinkedHashMap<>();for(Main.Event event:handoverEvents(c,unit,month))if(event.owner().equals(source))versions.put(event.id(),Features.version(event));Main.require(!versions.isEmpty(),"해당 월·부대에 인계할 일정이 없습니다.");
        Main.require(c.handovers.values().stream().noneMatch(h->pending(h)&&h.versions().keySet().stream().anyMatch(versions::containsKey)),"이미 인계 대기 중인 일정이 있습니다.");String now=Instant.now().toString();Handover h=new Handover(Main.id(),me.id(),source,target,unit,month.toString(),versions,reason,"WAITING_TARGET",now,now);validateHandover(c,h);c.handovers.put(h.id(),h);Features.audit(c,me,"HANDOVER_REQUESTED",null,null,h.id());notify(c,target,me.id(),"HANDOVER_REQUESTED","",month+" "+unit+" 담당자 인계 요청이 도착했습니다.");return h;
    }
    static void decideHandover(Main.Calendar c,Main.Member me,Map<String,Object> body){
        Handover h=c.handovers.get(Main.needed(body,"id",64));Main.require(h!=null&&pending(h),"이미 처리되었거나 없는 인계 요청입니다.");String action=Main.needed(body,"action",16),status;
        if(action.equals("accept")){Main.require(h.target().equals(me.id())&&h.status().equals("WAITING_TARGET"),"후임 담당자만 인계를 수락할 수 있습니다.");validateHandover(c,h);status="WAITING_ADMIN";for(Main.Member member:c.members.values())if(member.admin())notify(c,member.id(),me.id(),"HANDOVER_ACCEPTED","",h.month()+" "+h.unit()+" 담당자 인계를 승인해 주세요.");}
        else if(action.equals("approve")){
            Main.require(me.admin()&&h.status().equals("WAITING_ADMIN"),"후임 수락 후 관리자만 최종 승인할 수 있습니다.");Main.require(!Main.closed(c),"입력 마감을 해제한 뒤 인계해 주세요.");List<Main.Event> events=validateHandover(c,h);
            // 전체 검증을 마친 뒤 일괄 반영한다. 기존 이력과 일정 ID는 보존한다.
            Set<String> months=new LinkedHashSet<>();for(Main.Event event:events)months.addAll(Features.lockedMonths(c,event));
            for(String month:months){Features.Report r=c.monthReports.get(month);c.monthReports.put(month,new Features.Report(r.month(),r.includeOther(),r.actor(),r.at(),r.file(),"CHANGED"));}
            for(Main.Event before:events){Main.Event after=owner(before,h.target());c.events.put(after.id(),after);Features.audit(c,me,"HANDOVER",before,after,h.reason());}c.report="";status="APPROVED";
        }else if(action.equals("reject")){Main.require((h.target().equals(me.id())&&h.status().equals("WAITING_TARGET"))||me.admin(),"후임 담당자 또는 관리자만 거절할 수 있습니다.");status="REJECTED";}
        else{Main.require(action.equals("cancel")&&(me.admin()||h.creator().equals(me.id())||h.source().equals(me.id())),"인계 요청을 취소할 권한이 없습니다.");status="CANCELLED";}
        c.handovers.put(h.id(),new Handover(h.id(),h.creator(),h.source(),h.target(),h.unit(),h.month(),h.versions(),h.reason(),status,h.at(),Instant.now().toString()));Features.audit(c,me,"HANDOVER_"+status,null,null,h.id());for(String recipient:Set.of(h.source(),h.target()))notify(c,recipient,me.id(),"HANDOVER_"+status,"",h.month()+" "+h.unit()+" 인계: "+switch(status){case "APPROVED"->"승인 완료";case "WAITING_ADMIN"->"후임 수락·관리자 승인 대기";case "REJECTED"->"거절";default->"취소";});
    }
    static Map<String,Object> handovers(Main.Calendar c,Main.Member me){
        List<Object> rows=new ArrayList<>();for(Handover h:c.handovers.values().stream().filter(h->me.admin()||h.source().equals(me.id())||h.target().equals(me.id())||h.creator().equals(me.id())).sorted(Comparator.comparing(Handover::at).reversed()).toList()){
            Map<String,Object> row=new LinkedHashMap<>();row.put("id",h.id());row.put("source",name(c,me,h.source()));row.put("target",name(c,me,h.target()));row.put("unit",h.unit());row.put("month",h.month());row.put("count",h.versions().size());row.put("reason",h.reason());row.put("status",h.status());row.put("at",h.at());row.put("canAccept",h.target().equals(me.id())&&h.status().equals("WAITING_TARGET"));row.put("canApprove",me.admin()&&h.status().equals("WAITING_ADMIN"));row.put("canReject",pending(h)&&(me.admin()||h.target().equals(me.id())&&h.status().equals("WAITING_TARGET")));row.put("canCancel",pending(h)&&(me.admin()||h.source().equals(me.id())||h.creator().equals(me.id())));rows.add(row);
        }
        List<Object> members=c.members.values().stream().filter(Main::approved).map(m->(Object)Map.of("id",m.id(),"name",name(c,me,m.id()),"ready",m.admin()||!m.hash().isBlank())).toList();return Map.of("items",rows,"members",members);
    }
    static void afterRestore(Main.Calendar c){initialize(c);c.submissions.clear();c.handovers.replaceAll((id,h)->pending(h)?new Handover(h.id(),h.creator(),h.source(),h.target(),h.unit(),h.month(),h.versions(),h.reason(),"CANCELLED",h.at(),Instant.now().toString()):h);}
    static boolean handle(HttpExchange x,Main.Calendar c,Main.Member me,String path,boolean post,Map<String,Object> body)throws Exception{
        if(path.equals("/api/operations/summary")&&!post){Main.reply(x,200,summary(c,me));return true;}
        if(path.equals("/api/notifications")&&post){Main.reply(x,200,alerts(c,me,Main.field(body,"before",64)));return true;}
        if(path.equals("/api/notifications/read")&&post){readAlerts(c,me,body);Main.save();Main.reply(x,200,summary(c,me));return true;}
        if(path.equals("/api/conflicts")&&post){Main.reply(x,200,conflicts(c,me,month(body),Main.field(body,"unit",80),Main.field(body,"range",64),Main.field(body,"cursor",130)));return true;}
        if(path.equals("/api/unit-completions")&&post){Map<String,Object> result=new LinkedHashMap<>(units(c,me,month(body)));List<Object> rows=new ArrayList<>();for(Object value:(List<?>)result.get("units")){@SuppressWarnings("unchecked") Map<String,Object> row=new LinkedHashMap<>((Map<String,Object>)value);row.put("fingerprint",fingerprint(c,(String)row.get("unit"),month(body)));rows.add(row);}result.put("units",rows);Main.reply(x,200,result);return true;}
        if(path.equals("/api/unit-completions/set")&&post){submitUnit(c,me,body);Main.save();Main.reply(x,200,Map.of("ok",true));return true;}
        if(path.equals("/api/handovers")&&!post){Main.reply(x,200,handovers(c,me));return true;}
        if(path.equals("/api/handovers/create")&&post){Handover h=createHandover(c,me,body);Main.save();Main.reply(x,200,Map.of("ok",true,"id",h.id()));return true;}
        if(path.equals("/api/handovers/decide")&&post){decideHandover(c,me,body);Main.save();Main.reply(x,200,Map.of("ok",true));return true;}
        return false;
    }
}
