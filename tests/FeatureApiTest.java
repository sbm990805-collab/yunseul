import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/** HTTP handlers exercised in memory, with an isolated CALENDAR_DATA directory and no sockets. */
public class FeatureApiTest {
    static class Exchange extends HttpExchange {
        Headers request=new Headers(),response=new Headers();ByteArrayOutputStream output=new ByteArrayOutputStream();ByteArrayInputStream input;URI uri;String method;int status;
        Exchange(String path,String cookie,Map<String,Object> body){uri=URI.create("http://localhost"+path);method=body==null?"GET":"POST";input=new ByteArrayInputStream(body==null?new byte[0]:Json.write(body).getBytes(StandardCharsets.UTF_8));request.set("Host","localhost");request.set("Origin","http://localhost");if(cookie!=null)request.set("Cookie",cookie);}
        public Headers getRequestHeaders(){return request;}public Headers getResponseHeaders(){return response;}public URI getRequestURI(){return uri;}public String getRequestMethod(){return method;}public HttpContext getHttpContext(){return null;}public void close(){}public InputStream getRequestBody(){return input;}public OutputStream getResponseBody(){return output;}public void sendResponseHeaders(int code,long length){status=code;}public InetSocketAddress getRemoteAddress(){return new InetSocketAddress("127.0.0.1",0);}public InetSocketAddress getLocalAddress(){return new InetSocketAddress("127.0.0.1",0);}public String getProtocol(){return "HTTP/1.1";}public Object getAttribute(String name){return null;}public void setAttribute(String name,Object value){}public void setStreams(InputStream a,OutputStream b){}public HttpPrincipal getPrincipal(){return null;}public int getResponseCode(){return status;}
        String text(){return output.toString(StandardCharsets.UTF_8);}String cookie(){return response.getFirst("Set-Cookie").split(";",2)[0];}
    }
    static Exchange call(String path,String cookie,Map<String,Object> body)throws Exception{Exchange x=new Exchange(path,cookie,body);try{Main.api(x);}catch(IllegalArgumentException e){Main.reply(x,400,Map.of("error",e.getMessage()));}return x;}
    static void check(boolean value){if(!value)throw new AssertionError();}
    static Map<String,Object> event(String id,String version,boolean request){Map<String,Object> b=new HashMap<>(Map.of("id",id,"version",version,"category","SHOOTING","unitName","검증부대","title","API 일정","startDate","2026-11-03","endDate","2026-11-05","requestChange",request,"reason",request?"조율 필요":""));return b;}
    public static void main(String[] args)throws Exception{
        Main.require(!Main.DATA.equals(Path.of("data")),"테스트 데이터 경로를 지정해야 합니다.");Files.createDirectories(Main.DATA.resolve("reports"));Main.store=new Main.Store();
        Exchange created=call("/api/create",null,Map.of("name","API 관리자","calendarName","API 검증","password","fixture-admin-secret"));check(created.status==200);String admin=created.cookie();Main.Calendar c=Main.store.calendars.values().iterator().next();
        Exchange joined=call("/api/join",null,Map.of("code",c.inviteCode,"name","API 참여자","pin","123789"));check(joined.status==200&&joined.text().contains("pending"));Main.Member user=c.members.values().stream().filter(m->!m.admin()).findFirst().orElseThrow();
        check(call("/api/join",null,Map.of("code",c.inviteCode,"name",user.name(),"pin","000000")).status==400);
        check(call("/api/member-approval",admin,Map.of("id",user.id(),"action","approve")).status==200);
        Exchange login=call("/api/join",null,Map.of("code",c.inviteCode,"name",user.name(),"pin","123789"));check(login.status==200);String peer=login.cookie();
        check(call("/api/backups",peer,null).status==400);check(call("/api/units",peer,Map.of("units",List.of("부대"))).status==400);
        Map<String,Object> payload=event("","",false);payload.put("rangeId",c.ranges.get(0).id());check(call("/api/event",peer,payload).status==200);Main.Event first=c.events.values().iterator().next();
        check(call("/api/units",admin,Map.of("units",List.of("검증부대","미등록부대"))).status==200);check(call("/api/units/status",admin,Map.of("month","2026-11")).text().contains("미등록부대"));
        check(call("/api/report/confirm",peer,Map.of("month","2026-11","reported",true)).status==400);check(call("/api/report/confirm",admin,Map.of("month","2026-11","reported",true)).status==200);
        Exchange pdf=call("/api/report/final?month=2026-11",admin,null);check(pdf.status==200&&pdf.text().startsWith("%PDF-"));check(call("/api/report/final?month=2026-11",peer,null).status==400);
        payload=event(first.id(),Features.version(first),true);payload.put("rangeId",first.rangeId());payload.put("title","승인 후 일정");check(call("/api/event",peer,payload).text().contains("\"pendingChange\":true"));check(c.events.get(first.id()).title().equals("API 일정"));String request=c.changeRequests.keySet().iterator().next();
        check(call("/api/change-requests/decide",admin,Map.of("id",request,"action","approve")).status==200);Main.Event approved=c.events.get(first.id());check(approved.title().equals("승인 후 일정"));
        check(call("/api/delete",peer,Map.of("id",first.id(),"version",Features.version(first))).status==400);
        check(call("/api/delete",admin,Map.of("id",first.id(),"version",Features.version(approved),"requestChange",true,"reason","취소")).status==200);String deletion=c.changeRequests.values().stream().filter(r->r.status().equals("PENDING")).findFirst().orElseThrow().id();check(call("/api/change-requests/decide",admin,Map.of("id",deletion,"action","approve")).status==200);check(c.events.isEmpty());
        String history=c.history.stream().filter(h->h.action().equals("DELETE")).findFirst().orElseThrow().id();check(call("/api/event/restore",peer,Map.of("historyId",history,"requestChange",true,"reason","취소 철회")).status==200);String restoration=c.changeRequests.values().stream().filter(r->r.status().equals("PENDING")).findFirst().orElseThrow().id();check(call("/api/change-requests/decide",admin,Map.of("id",restoration,"action","approve")).status==200);check(c.events.size()==1);
        check(call("/api/event/history",peer,Map.of("eventId",first.id())).text().contains("일정"));
        check(call("/api/backups/create",admin,Map.of()).status==200);String backup=(String)((Map<?,?>)Backups.list(c,Main.DATA).get(0)).get("id");
        check(call("/api/backups/restore",admin,Map.of("id",backup,"confirmation","복원","password","wrong")).status==400);
        check(call("/api/backups/restore",admin,Map.of("id",backup,"confirmation","복원","password","fixture-admin-secret")).status==200);check(call("/api/state",peer,null).status==401);
        c=Main.store.calendars.values().iterator().next();Exchange again=call("/api/join",null,Map.of("code",c.inviteCode,"name",user.name(),"pin","123789"));check(again.status==200);peer=again.cookie();
        check(call("/api/pin/change",peer,Map.of("currentPin","123789","pin","987321")).status==200);
        check(call("/api/join",null,Map.of("code",c.inviteCode,"name",user.name(),"pin","123789")).status==400);check(call("/api/join",null,Map.of("code",c.inviteCode,"name",user.name(),"pin","987321")).status==200);
        Main.Member legacy=new Main.Member("legacy","PIN 없는 기존 참여자",Main.id(),"",false,"APPROVED",false);c.members.put(legacy.id(),legacy);
        check(call("/api/join",null,Map.of("code",c.inviteCode,"name",legacy.name(),"pin","987654")).status==400);
        Exchange issued=call("/api/pin/enrollment",admin,Map.of("id",legacy.id()));check(issued.status==200);String enrollment=(String)Json.parse(issued.text()).get("code");
        check(call("/api/pin/enroll",null,Map.of("code",c.inviteCode,"name",legacy.name(),"pin","987654","enrollmentCode",enrollment)).status==200);
        check(call("/api/join",null,Map.of("code",c.inviteCode,"name",legacy.name(),"pin","987654")).status==200);
        System.out.println("PASS: isolated API flow for PIN signup/login, role denial, unit status, audited CRUD, confirmation/PDF, lock approval/delete/restore, backup reauthentication, session revocation and PIN change");
    }
}
