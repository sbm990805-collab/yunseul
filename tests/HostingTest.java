import java.nio.file.*;
import java.time.*;
import java.util.*;

/** Hosting checks without sockets, external accounts, or real calendar mutations. */
public class HostingTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    static void denied(Runnable action){try{action.run();throw new AssertionError("Expected rejection");}catch(IllegalArgumentException expected){}}
    public static void main(String[] args)throws Exception{
        var local=Hosting.Settings.from(Map.of());check(!local.production()&&local.bind().equals("127.0.0.1")&&local.port()==8080);
        var production=Hosting.Settings.from(Map.of("CALENDAR_ENV","production","RENDER_EXTERNAL_URL","https://calendar.example.com","PORT","10000"));check(production.production()&&production.bind().equals("0.0.0.0")&&production.port()==10000);
        check(Hosting.cookieSecurity(production).equals("; Secure"));check(Hosting.cookieSecurity(local).isEmpty());
        denied(()->Hosting.Settings.from(Map.of("CALENDAR_ENV","production")));
        denied(()->Hosting.Settings.from(Map.of("CALENDAR_ENV","production","CALENDAR_PUBLIC_ORIGIN","http://calendar.example.com")));
        denied(()->Hosting.Settings.from(Map.of("PORT","0")));
        for(String bad:List.of("//example.com","file:///tmp/site","https://x.example/path","https://x.example?x=1","https://user:secret@x.example","https://x.example#hash","https://x.example:0"))denied(()->Hosting.origin(bad,false));
        check(Hosting.origin("https://EXAMPLE.com:443/",true).equals("https://example.com"));check(Hosting.origin("http://[::1]:8080",false).equals("http://[::1]:8080"));
        var exchange=new FeatureApiTest.Exchange("/api/login",null,Map.of());check(Hosting.allowedOrigin(exchange,local));check(!Hosting.allowedOrigin(exchange,production));exchange.request.set("Origin","https://calendar.example.com");check(Hosting.allowedOrigin(exchange,production));exchange.request.set("Origin","https://attacker.example");exchange.request.set("X-Forwarded-Host","calendar.example.com");check(!Hosting.allowedOrigin(exchange,production));exchange.request.remove("Origin");check(!Hosting.allowedOrigin(exchange,production));
        Hosting.attempts.clear();Instant now=Instant.parse("2026-10-19T00:00:00Z");for(int i=0;i<20;i++)check(Hosting.takeAttempt("fixture",now,20,Duration.ofMinutes(15)));check(!Hosting.takeAttempt("fixture",now,20,Duration.ofMinutes(15)));check(Hosting.takeAttempt("other",now,20,Duration.ofMinutes(15)));check(Hosting.takeAttempt("fixture",now.plusSeconds(900),20,Duration.ofMinutes(15)));
        var store=new Main.Store();denied(()->{try{Hosting.bootstrap(store,Map.of());}catch(RuntimeException e){throw e;}catch(Exception e){throw new RuntimeException(e);}});
        Hosting.bootstrap(store,Map.of("CALENDAR_BOOTSTRAP_NAME","배포 검증 관리자","CALENDAR_BOOTSTRAP_PASSWORD","isolated-hosting-fixture"));check(store.calendars.size()==1);var c=store.calendars.values().iterator().next();check(c.events.isEmpty()&&c.members.size()==1);var admin=c.members.values().iterator().next();check(admin.admin()&&Main.hash("isolated-hosting-fixture",admin.salt()).equals(admin.hash()));String id=c.id;
        Hosting.bootstrap(store,Map.of());check(store.calendars.containsKey(id));
        Path temp=Files.createTempDirectory("yunseul-hosting-lock-");try{try(var one=new Hosting.DataLock(temp)){boolean blocked=false;try(var two=new Hosting.DataLock(temp)){}catch(java.io.IOException expected){blocked=true;}check(blocked);}try(var reopened=new Hosting.DataLock(temp)){} }finally{Files.deleteIfExists(temp.resolve(".instance.lock"));Files.delete(temp);}
        System.out.println("PASS: production configuration, HTTPS origins/cookies, authentication limit, empty bootstrap, data lock and release");
    }
}
